package org.assimbly.dil.validation;

import org.assimbly.dil.validation.beans.JdbcConnectionSettings;
import org.assimbly.util.error.ValidationErrorMessage;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class JdbcConnectionValidatorTest {

    private final JdbcConnectionValidator validator = new JdbcConnectionValidator();

    private static JdbcConnectionSettings settings(String dbtype, String host, String port) {
        JdbcConnectionSettings settings = new JdbcConnectionSettings();
        settings.setDbtype(dbtype);
        settings.setHost(host);
        settings.setPort(port);
        settings.setDbname("app");
        settings.setUsername("user");
        settings.setPassword("secret");
        return settings;
    }

    @Test
    void reportsMissingFieldsWithoutConnecting() {
        ValidationErrorMessage result = validator.validate(settings(" ", null, ""));

        assertEquals("Missing database type, host, port.", result.getError());
    }

    @Test
    void reportsNoSettings() {
        assertEquals("No database connection to test.", validator.validate(null).getError());
    }

    @Test
    void reportsUnsupportedDatabaseType() {
        ValidationErrorMessage result = validator.validate(settings("cobol", "localhost", "1234"));

        assertEquals("Unsupported database=cobol", result.getError());
    }

    @Test
    void reportsAFailedConnection() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }

        ValidationErrorMessage result = validator.validate(settings("postgres", "localhost", String.valueOf(closedPort)));

        assertNotNull(result);
        assertFalse(result.getError().isBlank());
    }
}
