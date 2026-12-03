package org.assimbly.dil.kamelets;

import org.apache.camel.CamelExecutionException;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.builder.RouteConfigurationBuilder;
import org.apache.camel.builder.TemplatedRouteBuilder;
import org.apache.camel.component.as2.AS2Endpoint;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.PluginHelper;
import org.apache.camel.support.ResourceHelper;
import org.assimbly.dil.blocks.exceptions.AS2BusinessException;
import org.assimbly.dil.blocks.processors.AS2KeyProcessor;
import org.assimbly.dil.blocks.processors.AS2MDNProcessor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.net.ssl.HostnameVerifier;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Sends with the as2-action Kamelet to the as2-source Kamelet on a local port. */
class AS2KameletsTest {

    private static final String EDI_MESSAGE = "UNB+UNOA:1+SENDER+RECEIVER+261203:1200+1'UNZ+0+1'";
    private static final String ERROR_TEXT = "the receiving flow failed";

    private DefaultCamelContext context;

    @BeforeEach
    void createContext() throws Exception {
        context = new DefaultCamelContext();
        context.getRegistry().bind("AS2KeyProcessor", new AS2KeyProcessor());
        context.getRegistry().bind("AS2MDNProcessor", new AS2MDNProcessor());
        context.getRegistry().bind("permissiveHostnameVerifier", (HostnameVerifier) (host, session) -> true);
        context.addRoutes(new RouteConfigurationBuilder() {
            @Override
            public void configuration() {
                routeConfiguration("0");
            }
        });
        context.addRoutes(new RouteBuilder() {
            @Override
            public void configure() {
                from("direct:failingFlow").throwException(new IllegalStateException(ERROR_TEXT));
            }
        });
        for (String kamelet : new String[] {"as2-source", "as2-action"}) {
            PluginHelper.getRoutesLoader(context).loadRoutes(
                    ResourceHelper.resolveMandatoryResource(context, "classpath:kamelets/" + kamelet + ".kamelet.yaml"));
        }
    }

    @AfterEach
    void stopContext() {
        context.stop();
    }

    @Test
    void sendsMessageAndReadsTheMdn() throws Exception {
        int port = freePort();
        addSource("receiver", port, "mock:received", Map.of());
        addAction("sender", "direct:send", port, Map.of());
        context.start();
        MockEndpoint received = context.getEndpoint("mock:received", MockEndpoint.class);
        received.expectedMessageCount(1);

        Exchange result = context.createProducerTemplate().request("direct:send", e -> e.getIn().setBody(EDI_MESSAGE));

        received.assertIsSatisfied();
        assertEquals(EDI_MESSAGE, received.getExchanges().getFirst().getIn().getBody(String.class).strip());
        assertNull(result.getException());
        assertTrue(result.getMessage().getHeader("AS2Disposition", String.class).endsWith("processed"),
                result.getMessage().getHeaders().toString());
        assertEquals(false, result.getMessage().getHeader("AS2MDN-Signed"));
    }

    @Test
    void partnerErrorIsReportedWithoutItsTextByDefault() throws Exception {
        int port = freePort();
        addSource("receiver", port, "direct:failingFlow", Map.of());
        addAction("sender", "direct:send", port, Map.of());
        context.start();

        AS2BusinessException error = sendAndExpectError();

        assertTrue(error.getMessage().contains("HTTP status: 500"), error.getMessage());
        assertFalse(error.getMessage().contains(ERROR_TEXT), error.getMessage());
    }

    @Test
    void partnerErrorTextIsReportedWhenNotMuted() throws Exception {
        int port = freePort();
        addSource("receiver", port, "direct:failingFlow", Map.of("muteException", "false"));
        addAction("sender", "direct:send", port, Map.of());
        context.start();

        AS2BusinessException error = sendAndExpectError();

        assertTrue(error.getMessage().contains("HTTP status: 500"), error.getMessage());
        assertTrue(error.getMessage().contains(ERROR_TEXT), error.getMessage());
    }

    @Test
    void passesOptionsToTheEndpoints() throws Exception {
        int port = freePort();
        // The client connects when its endpoint is created, here to the proxy
        try (ServerSocket proxy = new ServerSocket(0)) {
            addSource("receiver", port, "mock:received", Map.of(
                    "muteException", "false", "asyncMdnRequireHttps", "true", "signatureVerificationRequired", "true"));
            addAction("sender", "direct:send", port, Map.of(
                    "proxyHost", "127.0.0.1", "proxyPort", String.valueOf(proxy.getLocalPort()),
                    "proxyAuthUsername", "user", "proxyAuthPassword", "p&ss"));
            context.start();

            AS2Endpoint server = as2Endpoint("server");
            assertFalse(server.getConfiguration().isMuteException());
            assertTrue(server.getConfiguration().isAsyncMdnRequireHttps());
            assertTrue(server.getConfiguration().isSignatureVerificationRequired());

            AS2Endpoint client = as2Endpoint("client");
            assertEquals("127.0.0.1", client.getConfiguration().getProxyHost());
            assertEquals(proxy.getLocalPort(), client.getConfiguration().getProxyPort());
            assertEquals("user", client.getConfiguration().getProxyAuthUsername());
            assertEquals("p&ss", client.getConfiguration().getProxyAuthPassword());
        }
    }

    @Test
    void usesDefaultsWhenOptionsAreNotSet() throws Exception {
        int port = freePort();
        addSource("receiver", port, "mock:received", Map.of());
        addAction("sender", "direct:send", port, Map.of());
        context.start();

        AS2Endpoint server = as2Endpoint("server");
        assertTrue(server.getConfiguration().isMuteException());
        assertFalse(server.getConfiguration().isAsyncMdnRequireHttps());
        assertFalse(server.getConfiguration().isSignatureVerificationRequired());

        AS2Endpoint client = as2Endpoint("client");
        assertNull(client.getConfiguration().getProxyHost());
        assertNull(client.getConfiguration().getProxyAuthUsername());
        assertNull(client.getConfiguration().getProxyAuthPassword());
    }

    private AS2BusinessException sendAndExpectError() {
        CamelExecutionException error = assertThrows(CamelExecutionException.class,
                () -> context.createProducerTemplate().requestBody("direct:send", EDI_MESSAGE));
        return assertInstanceOf(AS2BusinessException.class, error.getCause());
    }

    private AS2Endpoint as2Endpoint(String uriPart) {
        return context.getEndpoints().stream()
                .filter(AS2Endpoint.class::isInstance)
                .filter(endpoint -> endpoint.getEndpointUri().contains(uriPart))
                .map(AS2Endpoint.class::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("No as2 endpoint with " + uriPart + " in " + context.getEndpoints()));
    }

    private void addSource(String routeId, int port, String out, Map<String, String> options) {
        Map<String, Object> parameters = new HashMap<>(Map.of(
                "serverPortNumber", String.valueOf(port),
                "requestUriPattern", "/receive",
                "as2From", "sender",
                "as2To", "receiver",
                "serverFqdn", "localhost",
                "as2MessageStructure", "PLAIN",
                "out", out,
                "routeId", routeId,
                "stepId", routeId));
        parameters.putAll(options);
        addTemplatedRoute("as2-source", routeId, parameters);
    }

    private void addAction(String routeId, String in, int port, Map<String, String> options) {
        Map<String, Object> parameters = new HashMap<>(Map.ofEntries(
                Map.entry("hostName", "localhost"),
                Map.entry("targetPortNumber", String.valueOf(port)),
                Map.entry("requestUri", "/receive"),
                Map.entry("as2From", "sender"),
                Map.entry("as2To", "receiver"),
                Map.entry("subject", "test"),
                Map.entry("as2MessageStructure", "PLAIN"),
                Map.entry("ediMessageContentType", "application/edifact"),
                Map.entry("encryptingAlgorithm", "AES128_CBC"),
                Map.entry("signingAlgorithm", "SHA256WITHRSA"),
                Map.entry("password", ""),
                Map.entry("keyAlias", ""),
                Map.entry("certificateForSigning", ""),
                Map.entry("certificateForEncrypt", ""),
                Map.entry("in", in),
                Map.entry("routeId", routeId),
                Map.entry("stepId", routeId)));
        parameters.putAll(options);
        addTemplatedRoute("as2-action", routeId, parameters);
    }

    private void addTemplatedRoute(String template, String routeId, Map<String, Object> parameters) {
        TemplatedRouteBuilder builder = TemplatedRouteBuilder.builder(context, template).routeId(routeId);
        parameters.forEach(builder::parameter);
        builder.add();
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

}
