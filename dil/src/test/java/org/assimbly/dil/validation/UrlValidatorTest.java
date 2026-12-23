package org.assimbly.dil.validation;

import com.sun.net.httpserver.HttpServer;
import org.assimbly.util.error.ValidationErrorMessage;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UrlValidatorTest {

    private static final String ING_FX_RATES_URL =
            "https://www.ingwb.com/en/service/financial-markets/foreign-exchange-rates-for-hungary";

    @Test
    void validateUrlAcceptsHttpAndHttps() {
        assertTrue(UrlValidator.validateURL("https://example.com/path"));
        assertTrue(UrlValidator.validateURL("http://example.com"));
        assertTrue(UrlValidator.validateURL(ING_FX_RATES_URL));
    }

    @Test
    void validateReturnsInvalidForMalformedUrl() {
        ValidationErrorMessage result = new UrlValidator().validate("not-a-url");
        assertNotNull(result);
        assertEquals("Url is not valid!", result.getError());
    }

    @Test
    void validateReachesIngFxRatesUrlWithUserAgentFallback() {
        // Java/ is blocked by this site; fallback UAs should still succeed
        UrlValidator validator = new UrlValidator(
                5000,
                List.of(
                        "Java/21.0.12",
                        "Apache-HttpClient/5.4 (Java/21)",
                        "curl/8.7.1"
                )
        );
        assertNull(validator.validate(ING_FX_RATES_URL));
    }

    @Test
    void redirectIsReachableButNotFollowed() throws Exception {
        AtomicBoolean followed = new AtomicBoolean();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/start", exchange -> {
            exchange.getResponseHeaders().add("Location", "/target");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/target", exchange -> {
            followed.set(true);
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            assertNull(new UrlValidator().validate("http://127.0.0.1:" + server.getAddress().getPort() + "/start"));
            assertFalse(followed.get());
        } finally {
            server.stop(0);
        }
    }
}
