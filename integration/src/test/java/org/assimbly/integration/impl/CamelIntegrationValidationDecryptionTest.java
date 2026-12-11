package org.assimbly.integration.impl;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;
import com.sun.net.httpserver.HttpServer;
import org.assimbly.dil.validation.beans.FtpSettings;
import org.assimbly.dil.validation.beans.JdbcConnectionSettings;
import org.assimbly.util.EncryptionUtil;
import org.assimbly.util.error.ValidationErrorMessage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Validation endpoints decrypt ENC(...) values with the same key used for flow installs. */
class CamelIntegrationValidationDecryptionTest {

    // As set for the tests in this module's pom.xml
    private static final String ASSIMBLY_ENCRYPTION_SECRET = "integration-test-secret";

    private static CamelIntegration integration;
    private static EncryptionUtil validEncryptor;
    private static EncryptionUtil wrongEncryptor;

    @BeforeAll
    static void setUp() throws Exception {
        integration = new CamelIntegration(false);
        Properties jasypt = new Properties();
        jasypt.setProperty("password", "another-jasypt-password");
        jasypt.setProperty("algorithm", EncryptionUtil.PBE_ALGORITHM);
        integration.setEncryptionProperties(jasypt);

        validEncryptor = new EncryptionUtil(ASSIMBLY_ENCRYPTION_SECRET);
        wrongEncryptor = new EncryptionUtil("wrong-secret");
    }

    @AfterAll
    static void tearDown() throws Exception {
        if (integration != null) {
            integration.stop();
        }
    }

    @Test
    void validateUrlAcceptsPlainUrl() throws Exception {
        AtomicReference<String> receivedUri = new AtomicReference<>();
        HttpServer server = startEchoServer(receivedUri);
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/health?mode=plain";
            assertNull(integration.validateUrl(url));
            assertEquals("/health?mode=plain", receivedUri.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void validateUrlDecryptsEmbeddedEncryptedValues() throws Exception {
        AtomicReference<String> receivedUri = new AtomicReference<>();
        HttpServer server = startEchoServer(receivedUri);
        try {
            String encryptedSegment = validEncryptor.encrypt("v1$tenant");
            String encryptedToken = validEncryptor.encrypt("secret-token-42");
            String url = "http://127.0.0.1:" + server.getAddress().getPort()
                    + "/" + encryptedSegment + "/items?token=" + encryptedToken;

            assertNull(integration.validateUrl(url));
            assertEquals("/v1$tenant/items?token=secret-token-42", receivedUri.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void validateUrlReturnsValidationErrorNamingFieldWhenDecryptionFails() throws Exception {
        AtomicReference<String> receivedUri = new AtomicReference<>();
        HttpServer server = startEchoServer(receivedUri);
        try {
            String wrongKeyUrl = "http://127.0.0.1:" + server.getAddress().getPort()
                    + "/api?key=" + wrongEncryptor.encrypt("secret");
            ValidationErrorMessage wrongKeyResult = integration.validateUrl(wrongKeyUrl);
            assertNotNull(wrongKeyResult);
            assertTrue(wrongKeyResult.getError().contains("httpUrl"), wrongKeyResult.getError());
            assertNull(receivedUri.get());

            String malformedUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api?key=ENC(not-valid)";
            ValidationErrorMessage malformedResult = integration.validateUrl(malformedUrl);
            assertNotNull(malformedResult);
            assertTrue(malformedResult.getError().contains("httpUrl"), malformedResult.getError());
            assertNull(receivedUri.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void validateFtpReturnsValidationErrorNamingFieldWhenDecryptionFails() throws Exception {
        FtpSettings badPwd = sftpSettings(closedPort());
        badPwd.setPwd(wrongEncryptor.encrypt("secret"));
        ValidationErrorMessage pwdError = integration.validateFtp(badPwd);
        assertNotNull(pwdError);
        assertTrue(pwdError.getError().contains("pwd"), pwdError.getError());

        FtpSettings malformedPwd = sftpSettings(closedPort());
        malformedPwd.setPwd("ENC(malformed)");
        ValidationErrorMessage malformedPwdError = integration.validateFtp(malformedPwd);
        assertNotNull(malformedPwdError);
        assertTrue(malformedPwdError.getError().contains("pwd"), malformedPwdError.getError());

        FtpSettings badPkfd = sftpSettings(closedPort());
        badPkfd.setPkfd(wrongEncryptor.encrypt("private-key"));
        ValidationErrorMessage pkfdError = integration.validateFtp(badPkfd);
        assertNotNull(pkfdError);
        assertTrue(pkfdError.getError().contains("pkfd"), pkfdError.getError());
    }

    @Test
    void validateFtpDecryptsPwdAndPkfdWithoutMutatingCallerSettings() throws Exception {
        int port = closedPort();
        String encryptedPwd = validEncryptor.encrypt("sftp-password");
        String encryptedPem = validEncryptor.encrypt(generatePrivateKeyPem());

        FtpSettings settings = sftpSettings(port);
        settings.setPwd(encryptedPwd);
        settings.setPkfd(encryptedPem);

        // A valid PEM key passes JSch identity parsing and fails at TCP connect (whereas encrypted ENC(...) fails addIdentity)
        ValidationErrorMessage result = integration.validateFtp(settings);
        assertNotNull(result);
        assertEquals("Connection refused", result.getError());
        assertEquals(encryptedPwd, settings.getPwd());
        assertEquals(encryptedPem, settings.getPkfd());
    }

    @Test
    void validateFtpAcceptsPlainValuesAndHandlesNullSettings() throws Exception {
        FtpSettings plain = sftpSettings(closedPort());
        plain.setPwd("plain-password");

        ValidationErrorMessage result = integration.validateFtp(plain);
        assertNotNull(result);
        assertEquals("Connection refused", result.getError());

        ValidationErrorMessage nullResult = integration.validateFtp(null);
        assertNotNull(nullResult);
        assertFalse(nullResult.getError().isBlank());
    }

    @Test
    void validateJdbcConnectionReturnsValidationErrorNamingFieldWhenDecryptionFails() throws Exception {
        JdbcConnectionSettings badPassword = jdbcSettings(closedPort());
        badPassword.setPassword(wrongEncryptor.encrypt("db-secret"));
        ValidationErrorMessage passwordError = integration.validateJdbcConnection(badPassword);
        assertNotNull(passwordError);
        assertTrue(passwordError.getError().contains("password"), passwordError.getError());

        JdbcConnectionSettings malformedPassword = jdbcSettings(closedPort());
        malformedPassword.setPassword("ENC(broken)");
        ValidationErrorMessage malformedError = integration.validateJdbcConnection(malformedPassword);
        assertNotNull(malformedError);
        assertTrue(malformedError.getError().contains("password"), malformedError.getError());

        JdbcConnectionSettings badKeytab = jdbcSettings(closedPort());
        badKeytab.setKeytab(wrongEncryptor.encrypt("keytab-bytes"));
        ValidationErrorMessage keytabError = integration.validateJdbcConnection(badKeytab);
        assertNotNull(keytabError);
        assertTrue(keytabError.getError().contains("keytab"), keytabError.getError());
    }

    @Test
    void validateJdbcConnectionDecryptsPasswordWithoutMutatingCallerSettings() throws Exception {
        String encryptedPassword = validEncryptor.encrypt("db-secret");
        JdbcConnectionSettings settings = jdbcSettings(closedPort());
        settings.setPassword(encryptedPassword);

        ValidationErrorMessage result = integration.validateJdbcConnection(settings);
        assertNotNull(result);
        assertFalse(result.getError().contains("Could not decrypt"), result.getError());
        assertEquals(encryptedPassword, settings.getPassword());
    }

    @Test
    void validateJdbcConnectionAcceptsPlainPasswordAndNullSettings() throws Exception {
        JdbcConnectionSettings plain = jdbcSettings(closedPort());
        plain.setPassword("plain-secret");
        ValidationErrorMessage result = integration.validateJdbcConnection(plain);
        assertNotNull(result);
        assertFalse(result.getError().contains("Could not decrypt"), result.getError());

        ValidationErrorMessage nullResult = integration.validateJdbcConnection(null);
        assertNotNull(nullResult);
        assertEquals("No database connection to test.", nullResult.getError());
    }

    @Test
    void decryptHelpersReportMissingEncryptionKeyOnlyForEncryptedValues() {
        assertEquals("plain", CamelIntegration.decryptField("plain", "pwd", null));
        assertEquals("https://example.com", CamelIntegration.decryptEmbeddedValues("https://example.com", "httpUrl", null));

        String encrypted = validEncryptor.encrypt("secret");
        IllegalStateException fieldError = assertThrows(IllegalStateException.class,
                () -> CamelIntegration.decryptField(encrypted, "pwd", null));
        assertTrue(fieldError.getMessage().contains("pwd"), fieldError.getMessage());
        assertTrue(fieldError.getMessage().contains("no encryption key"), fieldError.getMessage());

        IllegalStateException urlError = assertThrows(IllegalStateException.class,
                () -> CamelIntegration.decryptEmbeddedValues("https://example.com?k=" + encrypted, "httpUrl", null));
        assertTrue(urlError.getMessage().contains("httpUrl"), urlError.getMessage());
        assertTrue(urlError.getMessage().contains("no encryption key"), urlError.getMessage());
    }

    private static HttpServer startEchoServer(AtomicReference<String> receivedUri) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            receivedUri.set(exchange.getRequestURI().toString());
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static FtpSettings sftpSettings(int port) {
        FtpSettings settings = new FtpSettings();
        settings.setProtocol("sftp");
        settings.setUser("user");
        settings.setHost("127.0.0.1");
        settings.setPort(port);
        return settings;
    }

    private static JdbcConnectionSettings jdbcSettings(int port) {
        JdbcConnectionSettings settings = new JdbcConnectionSettings();
        settings.setDbtype("postgres");
        settings.setDbname("app");
        settings.setHost("127.0.0.1");
        settings.setPort(String.valueOf(port));
        settings.setUsername("user");
        return settings;
    }

    private static String generatePrivateKeyPem() throws Exception {
        KeyPair keyPair = KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 2048);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            keyPair.writePrivateKey(out);
            return out.toString(StandardCharsets.UTF_8);
        } finally {
            keyPair.dispose();
        }
    }
}
