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
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.net.ssl.HostnameVerifier;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Date;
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
    private static final String PASSWORD = "test-password";
    private static final String ALIAS = "sender";

    @TempDir
    static Path folder;

    private static KeyPair receiverKeys;
    private static KeyPair secondReceiverKeys;
    private static Certificate[] secondReceiverChain;
    private static String secondReceiverCertificateUri;
    private static Certificate[] senderChain;
    private static Certificate[] receiverChain;
    private static Certificate[] strangerChain;
    private static String senderKeystoreUri;
    private static String receiverCertificateUri;

    private DefaultCamelContext context;

    @BeforeAll
    static void createKeys() throws Exception {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
        KeyPair senderKeys = newKeyPair();
        receiverKeys = newKeyPair();
        senderChain = new Certificate[] {selfSigned(senderKeys, "CN=Sender")};
        receiverChain = new Certificate[] {selfSigned(receiverKeys, "CN=Receiver")};
        strangerChain = new Certificate[] {selfSigned(newKeyPair(), "CN=Stranger")};
        secondReceiverKeys = newKeyPair();
        secondReceiverChain = new Certificate[] {selfSigned(secondReceiverKeys, "CN=Second receiver")};

        // The sender's keys as the as2-action step loads them, the receiver's certificate as the sender has it
        KeyStore keystore = KeyStore.getInstance("PKCS12");
        keystore.load(null, null);
        keystore.setKeyEntry(ALIAS, senderKeys.getPrivate(), PASSWORD.toCharArray(), senderChain);
        Path keystoreFile = folder.resolve("sender.p12");
        try (OutputStream out = Files.newOutputStream(keystoreFile)) {
            keystore.store(out, PASSWORD.toCharArray());
        }
        senderKeystoreUri = keystoreFile.toUri().toString();
        Path receiverCertificate = folder.resolve("receiver.cer");
        Files.write(receiverCertificate, receiverChain[0].getEncoded());
        receiverCertificateUri = receiverCertificate.toUri().toString();
        Path secondReceiverCertificate = folder.resolve("second-receiver.cer");
        Files.write(secondReceiverCertificate, secondReceiverChain[0].getEncoded());
        secondReceiverCertificateUri = secondReceiverCertificate.toUri().toString();
    }

    @BeforeEach
    void createContext() throws Exception {
        context = new DefaultCamelContext();
        context.getRegistry().bind("AS2KeyProcessor", new AS2KeyProcessor());
        context.getRegistry().bind("AS2MDNProcessor", new AS2MDNProcessor());
        context.getRegistry().bind("permissiveHostnameVerifier", (HostnameVerifier) (host, session) -> true);
        // The receiver's keys as FlowManager binds them for the as2-source step
        context.getRegistry().bind("receiverKey", receiverKeys.getPrivate());
        context.getRegistry().bind("receiverChain", receiverChain);
        context.getRegistry().bind("senderChain", senderChain);
        context.getRegistry().bind("strangerChain", strangerChain);
        context.getRegistry().bind("secondReceiverKey", secondReceiverKeys.getPrivate());
        context.getRegistry().bind("secondReceiverChain", secondReceiverChain);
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
        // The step's response is the MDN as text, which the transaction log shows
        String mdn = result.getMessage().getBody(String.class);
        assertTrue(mdn.contains("Original-Message-ID:") && mdn.contains("Disposition:"), mdn);
        assertEquals(200, result.getMessage().getHeader("AS2HTTP-Status"));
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

    @ParameterizedTest
    @ValueSource(strings = {"SIGNED", "SIGNED_ENCRYPTED", "ENCRYPTED_COMPRESSED_SIGNED"})
    void sendsLargeSecuredMessageAndChecksTheSignedMdn(String structure) throws Exception {
        // Many short lines: CRLFs fall on the buffer boundaries of the reader
        String message = "UNB+UNOA:1+SENDER+RECEIVER+261203:1200+1'\r\n" + "X'\r\n".repeat(10_000) + "UNZ+0+1'";
        int port = freePort();
        addSource("receiver", port, "mock:received", securedSourceOptions(structure, "#senderChain"));
        addAction("sender", "direct:send", port, securedActionOptions(structure));
        context.start();
        MockEndpoint received = context.getEndpoint("mock:received", MockEndpoint.class);
        received.expectedMessageCount(1);

        Exchange result = context.createProducerTemplate().request("direct:send", e -> e.getIn().setBody(message));

        received.assertIsSatisfied();
        assertEquals(message, received.getExchanges().getFirst().getIn().getBody(String.class).strip());
        assertNull(result.getException());
        assertTrue(result.getMessage().getHeader("AS2Disposition", String.class).endsWith("processed"),
                result.getMessage().getHeaders().toString());
        assertEquals(true, result.getMessage().getHeader("AS2MDN-Signed"));
        assertEquals(true, result.getMessage().getHeader("AS2MDN-Signature-Valid"));
    }

    @Test
    void receiverRejectsMessageSignedWithAnotherKey() throws Exception {
        int port = freePort();
        addSource("receiver", port, "mock:received", securedSourceOptions("SIGNED_ENCRYPTED", "#strangerChain"));
        addAction("sender", "direct:send", port, securedActionOptions("SIGNED_ENCRYPTED"));
        context.start();

        Exchange result = context.createProducerTemplate().request("direct:send", e -> e.getIn().setBody(EDI_MESSAGE));

        assertEquals(0, context.getEndpoint("mock:received", MockEndpoint.class).getReceivedCounter());
        // The sender's step fails with the partner's disposition
        AS2BusinessException error = assertInstanceOf(AS2BusinessException.class, result.getException());
        assertTrue(error.getMessage().endsWith("error: authentication-failed"), error.getMessage());
        String mdn = result.getMessage().getBody(String.class);
        assertTrue(mdn.contains("error: authentication-failed"), mdn);
        assertTrue(result.getMessage().getHeader("AS2Disposition", String.class).endsWith("error: authentication-failed"),
                result.getMessage().getHeaders().toString());
    }

    @Test
    void sendsBytes() throws Exception {
        int port = freePort();
        addSource("receiver", port, "mock:received", Map.of());
        addAction("sender", "direct:send", port, Map.of());
        context.start();
        MockEndpoint received = context.getEndpoint("mock:received", MockEndpoint.class);
        received.expectedMessageCount(1);

        Exchange result = context.createProducerTemplate().request("direct:send",
                e -> e.getIn().setBody(EDI_MESSAGE.getBytes(StandardCharsets.US_ASCII)));

        received.assertIsSatisfied();
        assertNull(result.getException());
        assertEquals(EDI_MESSAGE, received.getExchanges().getFirst().getIn().getBody(String.class).strip());
    }

    /** The receiver's options as FlowManager sets them: it signs its MDNs and decrypts what is encrypted. */
    @Test
    void sendsAgainAfterThePartnerClosedTheConnection() throws Exception {
        try (ClosingAS2Partner partner = new ClosingAS2Partner()) {
            addAction("sender", "direct:send", partner.port(), Map.of());
            context.start();

            for (int send = 1; send <= 2; send++) {
                Exchange result = context.createProducerTemplate()
                        .request("direct:send", e -> e.getIn().setBody(EDI_MESSAGE));

                // Camel 4.23 reused the closed connection, so the second send failed
                assertNull(result.getException(), "send " + send);
                assertTrue(result.getMessage().getHeader("AS2Disposition", String.class).endsWith("processed"));
            }
        }
    }

    @Test
    void sourcesSharingAPortUseTheirOwnKeys() throws Exception {
        int port = freePort();
        addSecuredReceiver("receiver", port, "/first", "mock:first");
        addSecuredReceiver("secondReceiver", port, "/second", "mock:second");
        addSecuredSender("firstSender", "direct:first", port, "/first", receiverCertificateUri);
        addSecuredSender("secondSender", "direct:second", port, "/second", secondReceiverCertificateUri);
        context.start();

        for (String receiver : new String[] {"first", "second"}) {
            Exchange result = context.createProducerTemplate()
                    .request("direct:" + receiver, e -> e.getIn().setBody(EDI_MESSAGE));

            // Each receiver decrypts with its own key and signs its MDN with it
            assertNull(result.getException(), receiver);
            assertEquals(true, result.getMessage().getHeader("AS2MDN-Signature-Valid"), receiver);
            assertEquals(1, context.getEndpoint("mock:" + receiver, MockEndpoint.class).getReceivedCounter(), receiver);
        }
    }

    private void addSecuredReceiver(String receiver, int port, String path, String out) {
        Map<String, String> options = new HashMap<>(securedSourceOptions("SIGNED_ENCRYPTED", "#senderChain", receiver));
        options.put("requestUriPattern", path);
        addSource(receiver, port, out, options);
    }

    private void addSecuredSender(String routeId, String in, int port, String path, String receiverCertificate) {
        Map<String, String> options = new HashMap<>(securedActionOptions("SIGNED_ENCRYPTED", receiverCertificate));
        options.put("requestUri", path);
        addAction(routeId, in, port, options);
    }

    private static Map<String, String> securedSourceOptions(String structure, String validateSigningCertificateChain) {
        return securedSourceOptions(structure, validateSigningCertificateChain, "receiver");
    }

    /** With the keys bound as {@code <receiver>Key} and {@code <receiver>Chain}. */
    private static Map<String, String> securedSourceOptions(
            String structure, String validateSigningCertificateChain, String receiver) {
        Map<String, String> options = new HashMap<>(Map.of(
                "as2MessageStructure", structure,
                "signingPrivateKey", "#" + receiver + "Key",
                "signingCertificateChain", "#" + receiver + "Chain",
                "signingAlgorithm", "SHA256WITHRSA",
                "validateSigningCertificateChain", validateSigningCertificateChain));
        if (structure.contains("ENCRYPTED")) {
            // A receiver with a decrypting key accepts only encrypted messages
            options.put("decryptingPrivateKey", "#" + receiver + "Key");
        }
        return options;
    }

    private static Map<String, String> securedActionOptions(String structure) {
        return securedActionOptions(structure, receiverCertificateUri);
    }

    private static Map<String, String> securedActionOptions(String structure, String receiverCertificate) {
        return Map.of(
                "as2MessageStructure", structure,
                "password", PASSWORD,
                "keyAlias", ALIAS,
                "certificateForSigning", senderKeystoreUri,
                "certificateForEncrypt", receiverCertificate);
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

    private static KeyPair newKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static X509Certificate selfSigned(KeyPair keys, String name) throws Exception {
        X500Name subject = new X500Name(name);
        Date now = new Date();
        JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(subject,
                BigInteger.valueOf(System.nanoTime()), now, new Date(now.getTime() + 86_400_000L), subject,
                keys.getPublic());
        return new JcaX509CertificateConverter().setProvider(BouncyCastleProvider.PROVIDER_NAME)
                .getCertificate(builder.build(new JcaContentSignerBuilder("SHA256withRSA").build(keys.getPrivate())));
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

}
