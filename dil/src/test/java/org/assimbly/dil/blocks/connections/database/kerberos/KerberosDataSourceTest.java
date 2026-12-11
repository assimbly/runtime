package org.assimbly.dil.blocks.connections.database.kerberos;

import org.apache.kerby.kerberos.kerb.server.SimpleKdcServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.File;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KerberosDataSourceTest {

    @Test
    void theDriverIsToldToUseKerberosWithTheGivenServicePrincipal() {
        Properties properties = KerberosDataSource.driverProperties("MSSQLSvc/sql.example.com:1433@CORP.EXAMPLE.COM");

        assertEquals("true", properties.getProperty("integratedSecurity"));
        assertEquals("JavaKerberos", properties.getProperty("authenticationScheme"));
        assertEquals("MSSQLSvc/sql.example.com:1433@CORP.EXAMPLE.COM", properties.getProperty("serverSpn"));
    }

    /**
     * Against a SQL Server that is not joined to a domain (set SQLSERVER_KERBEROS_TEST_PORT to its
     * port on localhost): the server can't verify the ticket, so the login fails, but only after the
     * driver built its Kerberos token from the subject's tickets, without a JAAS or Kerberos configuration.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "SQLSERVER_KERBEROS_TEST_PORT", matches = "\\d+")
    void theDriverSendsAKerberosTokenBuiltFromTheSubject() throws Exception {
        String port = System.getenv("SQLSERVER_KERBEROS_TEST_PORT");
        String realm = "CORP.EXAMPLE.TEST";
        String client = "svc_flux@" + realm;
        String service = "MSSQLSvc/localhost:" + port + "@" + realm;

        Path workDir = Files.createTempDirectory("kerberos-datasource-test");
        int kdcPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            kdcPort = socket.getLocalPort();
        }
        SimpleKdcServer kdc = new SimpleKdcServer();
        kdc.setWorkDir(workDir.toFile());
        kdc.setKdcRealm(realm);
        kdc.setKdcHost("localhost");
        kdc.setAllowUdp(false);
        kdc.setKdcTcpPort(kdcPort);
        kdc.init();
        kdc.start();
        try {
            kdc.createPrincipal(client);
            kdc.createPrincipal(service);
            File keytab = workDir.resolve("svc_flux.keytab").toFile();
            kdc.exportPrincipal(client, keytab);

            KerberosSettings settings = KerberosSettings.of(client,
                    Base64.getEncoder().encodeToString(Files.readAllBytes(keytab.toPath())), "localhost:" + kdcPort, null);
            KerberosDataSource dataSource = new KerberosDataSource("com.microsoft.sqlserver.jdbc.SQLServerDriver",
                    "jdbc:sqlserver://localhost:" + port + ";databaseName=master;encrypt=true;trustServerCertificate=true;",
                    settings, settings.servicePrincipal("localhost", port));

            SQLException e = assertThrows(SQLException.class, dataSource::getConnection);

            // A token the driver failed to build fails as "Integrated authentication failed"; this one reached the server
            assertTrue(e.getMessage().contains("Login failed"), e.getMessage());
        } finally {
            kdc.stop();
            KerberosLogin.clear();
        }
    }

    /**
     * Against a SQL Server in a real (test) domain, such as the Samba AD test environment: logs in with the
     * keytab and runs a query as the Windows login. Set KERBEROS_TEST_KEYTAB (path), KERBEROS_TEST_PRINCIPAL,
     * KERBEROS_TEST_KDC (host[:port]), KERBEROS_TEST_SQL (host:port) and optionally KERBEROS_TEST_SPN_HOST
     * and KERBEROS_TEST_DATABASE.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "KERBEROS_TEST_KEYTAB", matches = ".+")
    void logsInToADomainSqlServerWithAKeytab() throws Exception {
        try {
            assertLogsIn(TestDomain.of("KERBEROS_TEST"));
        } finally {
            KerberosLogin.clear();
        }
    }

    /**
     * Two domains in one runtime, as with two customers: set KERBEROS_TEST_* for the first and KERBEROS_TEST2_* for
     * the second. With the test environment's second instance both domains have the same realm, account and host
     * names, which a JVM-wide Kerberos configuration can't keep apart.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "KERBEROS_TEST2_KEYTAB", matches = ".+")
    void logsInToTwoDomainsSideBySide() throws Exception {
        TestDomain first = TestDomain.of("KERBEROS_TEST");
        TestDomain second = TestDomain.of("KERBEROS_TEST2");
        try {
            // Like flows restored at startup: both connections are set up before either logs in
            KerberosDataSource secondSource = second.dataSource();
            KerberosDataSource firstSource = first.dataSource();
            for (int round = 0; round < 2; round++) {
                assertLogsIn(first, firstSource);
                assertLogsIn(second, secondSource);
            }
            // The first domain's keytab is no key for the second domain, even under the same account name
            TestDomain crossed = new TestDomain(first.principal(), first.keytab(), second.kdc(), second.sql(),
                    second.spnHost(), second.database());
            SQLException e = assertThrows(SQLException.class, () -> crossed.dataSource().getConnection().close());
            assertTrue(e.getMessage().contains("keytab of " + first.principal() + " is not accepted"), e.getMessage());
        } finally {
            KerberosLogin.clear();
        }
    }

    /** Connects to the domain's SQL Server and checks the session runs as the Windows login, on that server. */
    private static void assertLogsIn(TestDomain domain) throws Exception {
        assertLogsIn(domain, domain.dataSource());
    }

    private static void assertLogsIn(TestDomain domain, KerberosDataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(
                     "SELECT SUSER_SNAME(), DB_NAME(), CONNECTIONPROPERTY('local_tcp_port')")) {
            // No username or password was sent, so a Windows login here means the Kerberos ticket was accepted
            assertTrue(result.next());
            String login = result.getString(1);
            String account = domain.principal().substring(0, domain.principal().indexOf('@'));
            assertTrue(login.endsWith("\\" + account), login);
            assertEquals(domain.database(), result.getString(2));
            assertEquals(domain.sql().split(":")[1], result.getString(3));
        }
    }

    /** A test domain from environment variables: PREFIX_KEYTAB (path), _PRINCIPAL, _KDC, _SQL (host:port), _SPN_HOST, _DATABASE. */
    private record TestDomain(String principal, byte[] keytab, String kdc, String sql, String spnHost, String database) {

        static TestDomain of(String prefix) throws Exception {
            return new TestDomain(System.getenv(prefix + "_PRINCIPAL"),
                    Files.readAllBytes(Path.of(System.getenv(prefix + "_KEYTAB"))),
                    System.getenv(prefix + "_KDC"), System.getenv(prefix + "_SQL"), System.getenv(prefix + "_SPN_HOST"),
                    System.getenv().getOrDefault(prefix + "_DATABASE", "master"));
        }

        KerberosDataSource dataSource() {
            String[] hostPort = sql.split(":");
            KerberosSettings settings = KerberosSettings.of(principal, Base64.getEncoder().encodeToString(keytab), kdc, spnHost);
            return new KerberosDataSource("com.microsoft.sqlserver.jdbc.SQLServerDriver",
                    "jdbc:sqlserver://" + hostPort[0] + ":" + hostPort[1] + ";databaseName=" + database
                            + ";encrypt=true;trustServerCertificate=true;",
                    settings, settings.servicePrincipal(hostPort[0], hostPort[1]));
        }
    }
}
