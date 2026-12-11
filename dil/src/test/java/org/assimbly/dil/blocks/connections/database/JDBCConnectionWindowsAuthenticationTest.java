package org.assimbly.dil.blocks.connections.database;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JDBCConnectionWindowsAuthenticationTest {

    private static Map<String, String> connection(String dbtype, String authentication) {
        Map<String, String> properties = new HashMap<>();
        properties.put("connection.c1.dbtype", dbtype);
        properties.put("connection.c1.host", "sql.example.com");
        properties.put("connection.c1.port", "1433");
        if (authentication != null) {
            properties.put("connection.c1.authentication", authentication);
        }
        return properties;
    }

    @Test
    void aSqlLoginConnectionNeedsNoKerberosKeys() {
        assertDoesNotThrow(() -> JDBCConnection.checkComplete(connection("sqlserver", null), "c1", "SQL Server"));
        assertDoesNotThrow(() -> JDBCConnection.checkComplete(connection("sqlserver", "sql"), "c1", "SQL Server"));
    }

    @Test
    void aWindowsConnectionNeedsAPrincipalAndAKeytab() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> JDBCConnection.checkComplete(connection("sqlserver", "windows"), "c1", "SQL Server"));

        assertEquals("Database connection 'SQL Server' is incomplete: principal is missing, keytab is missing.",
                e.getMessage());
    }

    @Test
    void aCompleteWindowsConnectionPasses() {
        Map<String, String> properties = connection("sqlserver", "windows");
        properties.put("connection.c1.principal", "svc_flux@CORP.EXAMPLE.COM");
        properties.put("connection.c1.keytab", "ENC(GCM|...)");

        assertDoesNotThrow(() -> JDBCConnection.checkComplete(properties, "c1", "SQL Server"));
    }

    @Test
    void windowsAuthenticationIsOnlyForSqlServer() {
        Map<String, String> properties = connection("postgres", "windows");
        properties.put("connection.c1.principal", "svc_flux@CORP.EXAMPLE.COM");
        properties.put("connection.c1.keytab", "ENC(GCM|...)");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> JDBCConnection.checkComplete(properties, "c1", "PostgreSQL"));

        assertEquals("Database connection 'PostgreSQL' is incomplete: Windows authentication is only for SQL Server.",
                e.getMessage());
    }

    @Test
    void aConnectionTestReportsAnUnreadableKeytab() {
        Properties properties = new Properties();
        properties.setProperty("connection.v.dbtype", "sqlserver");
        properties.setProperty("connection.v.host", "sql.example.com");
        properties.setProperty("connection.v.port", "1433");
        properties.setProperty("connection.v.authentication", "windows");
        properties.setProperty("connection.v.principal", "svc_flux@CORP.EXAMPLE.COM");
        properties.setProperty("connection.v.keytab", "bm90IGEga2V5dGFi");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new JDBCConnection(properties, "v").connect());

        assertEquals("The keytab file can't be read: it is not a keytab or it is damaged.", e.getMessage());
    }
}
