package org.assimbly.dil.validation;

import org.assimbly.dil.blocks.connections.database.JDBCConnection;
import org.assimbly.dil.validation.beans.JdbcConnectionSettings;
import org.assimbly.util.error.ValidationErrorMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Tests the jdbc connection of the SQL2 step by connecting through the same {@link JDBCConnection}
 * the step uses, so the test and the step build the same url.
 */
public class JdbcConnectionValidator {

    protected Logger log = LoggerFactory.getLogger(getClass());

    private static final String CONNECTION_ID = "validation";
    private static final int LOGIN_TIMEOUT_SECONDS = 5;

    public ValidationErrorMessage validate(JdbcConnectionSettings settings) {

        if (settings == null) {
            return new ValidationErrorMessage("No database connection to test.");
        }

        List<String> missing = new ArrayList<>();
        if (isBlank(settings.getDbtype())) missing.add("database type");
        if (isBlank(settings.getHost())) missing.add("host");
        if (isBlank(settings.getPort())) missing.add("port");
        if (!missing.isEmpty()) {
            return new ValidationErrorMessage("Missing " + String.join(", ", missing) + ".");
        }

        Properties properties = new Properties();
        put(properties, "dbtype", settings.getDbtype());
        put(properties, "dbname", settings.getDbname());
        put(properties, "host", settings.getHost());
        put(properties, "port", settings.getPort());
        put(properties, "username", settings.getUsername());
        put(properties, "password", settings.getPassword());
        put(properties, "authentication", settings.getAuthentication());
        put(properties, "principal", settings.getPrincipal());
        put(properties, "keytab", settings.getKeytab());
        put(properties, JDBCConnection.KDC_HOST, settings.getKdcHost());
        put(properties, JDBCConnection.SPN_HOST, settings.getSpnHost());

        // Why: the login timeout is JVM-wide; the custom SQL component's test already sets it to the same 5 seconds
        DriverManager.setLoginTimeout(LOGIN_TIMEOUT_SECONDS);

        try (Connection ignored = new JDBCConnection(properties, CONNECTION_ID).connect()) {
            return null;
        } catch (Exception e) {
            log.debug("Database connection test failed", e);
            String message = e.getMessage();
            return new ValidationErrorMessage(isBlank(message) ? e.getClass().getSimpleName() : message);
        }
    }

    private static void put(Properties properties, String key, String value) {
        if (value != null) {
            properties.setProperty("connection." + CONNECTION_ID + "." + key, value);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
