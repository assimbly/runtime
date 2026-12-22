package org.assimbly.dil.validation;

import com.sun.net.httpserver.HttpServer;
import org.assimbly.util.error.ValidationErrorMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** A stylesheet in the request stands on its own; one at a URL is read from there, with what it imports from there. */
class XsltValidatorTest {

    private static final String OTHER = stylesheet("<xsl:variable name='v' select='1'/>", "");

    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer server;
    private String url;

    @TempDir
    Path dir;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            String text = exchange.getRequestURI().getPath().equals("/main.xsl") ? stylesheet("<xsl:import href='other.xsl'/>", "<xsl:value-of select='$v'/>") : OTHER;
            byte[] body = text.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        url = "http://localhost:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void aBodyIsValidated() {
        assertEquals(List.of(), errors(null, OTHER));
        assertEquals(List.of(), errors(null, "<!DOCTYPE x [<!ENTITY own 'mine'>]>" + stylesheet("", "&own;")));
        assertFalse(errors(null, "blabla").isEmpty());
    }

    @Test
    void aStylesheetAtAUrlIsValidatedWithItsImports() {
        assertEquals(List.of(), errors(url + "main.xsl", null));
        assertEquals(2, requests.get());
    }

    @Test
    void aBodyReadsNoOtherLocations() throws Exception {
        String file = Files.writeString(dir.resolve("other.xsl"), OTHER).toUri().toString();
        for (String location : new String[] {file, url + "other.xsl"}) {
            assertFalse(errors(null, stylesheet("<xsl:import href='" + location + "'/>", "")).isEmpty(), location);
            assertFalse(errors(null, stylesheet("<xsl:include href='" + location + "'/>", "")).isEmpty(), location);
            assertFalse(errors(null, "<!DOCTYPE x [<!ENTITY e SYSTEM '" + location + "'>]>" + stylesheet("", "&e;")).isEmpty(), location);
        }
        assertEquals(0, requests.get());
    }

    @Test
    void aUrlIsAnHttpUrl() throws Exception {
        String file = Files.writeString(dir.resolve("other.xsl"), OTHER).toUri().toString();
        for (String location : new String[] {file, file.replace("file:", "FILE:"), "jar:" + url + "x.jar!/x.xsl", "other.xsl", ""}) {
            assertEquals(List.of("The URL of a stylesheet starts with http:// or https://"), errors(location, null), location);
        }
        assertEquals(0, requests.get());
    }

    private static List<String> errors(String url, String body) {
        return new XsltValidator().validate(url, body).stream().map(ValidationErrorMessage::getError).toList();
    }

    private static String stylesheet(String declarations, String template) {
        return "<xsl:stylesheet version='3.0' xmlns:xsl='http://www.w3.org/1999/XSL/Transform'>" + declarations
                + "<xsl:template match='/'>" + template + "</xsl:template></xsl:stylesheet>";
    }
}
