package org.assimbly.dil.blocks.connections.auth;

import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.jsse.SSLContextParameters;
import org.assimbly.dil.transpiler.ssl.SSLConfiguration;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.jasypt.encryption.pbe.StandardPBEStringEncryptor;
import org.jasypt.properties.EncryptableProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.math.BigInteger;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An HTTPS source with Mutual SSL, called directly (certificate in the TLS handshake) and as nginx passes it on
 * (nginx's own certificate in the TLS handshake, the caller's in the X-Client-Cert header).
 */
class MutualTlsHandlerTest {

    private static final String HEADER = "X-Client-Cert";
    private static final long DAY = 86_400_000L;

    private static Identity partnerCa;
    private static Identity issuedByPartnerCa;
    private static Identity pinned;
    private static Identity untrusted;
    private static Identity sameNameAsIssued;
    private static Identity expiredPinned;
    private static Identity proxy;
    private static Identity otherProxy;
    private static Identity partnerRoot;
    private static Identity intermediate;
    private static Identity issuedByIntermediate;

    @TempDir
    static Path folder;

    private DefaultCamelContext context;
    private String connectionId;
    private int port;

    record Identity(KeyPair keys, X509Certificate certificate) {
    }

    @BeforeAll
    static void createCertificates() throws Exception {
        Date now = new Date();
        partnerCa = certificate("CN=Partner CA", null, true, now, new Date(now.getTime() + DAY));
        issuedByPartnerCa = certificate("CN=Partner client", partnerCa, false, now, new Date(now.getTime() + DAY));
        pinned = certificate("CN=Pinned client", null, false, now, new Date(now.getTime() + DAY));
        untrusted = certificate("CN=Unknown client", null, false, now, new Date(now.getTime() + DAY));
        // claims the partner CA as issuer, but signs itself
        sameNameAsIssued = certificate("CN=Partner client", null, false, now, new Date(now.getTime() + DAY), new X500Name("CN=Partner CA"));
        expiredPinned = certificate("CN=Expired client", null, false, new Date(now.getTime() - 3 * DAY), new Date(now.getTime() - DAY));
        // nginx's own client certificate towards the runtime, self-signed
        proxy = certificate("CN=nginx", null, false, now, new Date(now.getTime() + DAY));
        otherProxy = certificate("CN=nginx (next)", null, false, now, new Date(now.getTime() + DAY));
        partnerRoot = certificate("CN=Partner Root CA", null, true, now, new Date(now.getTime() + DAY));
        intermediate = certificate("CN=Partner Intermediate CA", partnerRoot, true, now, new Date(now.getTime() + DAY));
        issuedByIntermediate = certificate("CN=Partner client of the intermediate", intermediate, false, now, new Date(now.getTime() + DAY));
    }

    @BeforeEach
    void startFlow() throws Exception {
        context = new DefaultCamelContext();
        connectionId = "connection-" + UUID.randomUUID();
        port = freePort();

        // The runtime's global SSL context: asks for (but doesn't require) a client certificate
        SSLContextParameters ssl = new SSLConfiguration().createSSLContextParameters(
                folder.resolve(connectionId + "-keystore.p12").toString(), "supersecret",
                folder.resolve(connectionId + "-truststore.p12").toString(), "supersecret");
        context.getRegistry().bind("ssl", ssl);

        // The connection's uploaded certificates: the partner's CA, a pinned client certificate and an expired one
        StandardPBEStringEncryptor encryptor = new StandardPBEStringEncryptor();
        encryptor.setPassword("test-secret");
        EncryptableProperties properties = new EncryptableProperties(encryptor);
        String pem = pem(partnerCa.certificate()) + pem(pinned.certificate()) + pem(expiredPinned.certificate());
        properties.setProperty("connection." + connectionId + ".certificate",
                "data:application/x-pem-file;base64," + Base64.getEncoder().encodeToString(pem.getBytes(StandardCharsets.US_ASCII)));
        properties.setProperty("source.1.uri", "https://0.0.0.0:" + port + "/partner");
        new MutualSSL(context, properties, connectionId, "source", "1").start();

        context.addRoutes(new RouteBuilder() {
            @Override
            public void configure() {
                from("jetty:https://0.0.0.0:" + port + "/partner?sslContextParameters=#ssl&handlers=#" + connectionId + "&continuationTimeout=0")
                        .setBody(constant("accepted"));
                from("jetty:https://0.0.0.0:" + port + "/open?sslContextParameters=#ssl&continuationTimeout=0")
                        .setBody(constant("open"));
            }
        });
        context.start();
    }

    @AfterEach
    void stopFlow() {
        context.stop();
    }

    // --- the runtime's own TLS handshake (no proxy in front)

    @Test
    void withoutCertificateIsRejected() throws Exception {
        assertRejected(call(null));
    }

    @Test
    void trustedCertificateInTheHandshakeIsAccepted() throws Exception {
        assertAccepted(call(issuedByPartnerCa));
        assertAccepted(call(pinned));
    }

    @Test
    void untrustedCertificateInTheHandshakeIsRejected() throws Exception {
        assertRejected(call(untrusted));
        assertRejected(call(sameNameAsIssued));
        assertRejected(call(expiredPinned));
    }

    @Test
    void theHeaderIsIgnoredWithoutTheSettings() throws Exception {
        assertRejected(call(proxy, escaped(issuedByPartnerCa.certificate())));
    }

    @Test
    void otherPathsOnTheSamePortAreNotProtected() throws Exception {
        HttpResponse<String> response = send(null, "/open");
        assertEquals(200, response.statusCode());
    }

    // --- behind nginx: nginx presents its own client certificate and passes the caller's on in the header

    @Test
    void certificateIssuedByTheTrustedCaInTheHeaderIsAccepted() throws Exception {
        trustHeaderFromProxy();
        assertAccepted(call(proxy, escaped(issuedByPartnerCa.certificate())));
    }

    @Test
    void pinnedCertificateInTheHeaderIsAccepted() throws Exception {
        trustHeaderFromProxy();
        assertAccepted(call(proxy, escaped(pinned.certificate())));
    }

    @Test
    void untrustedCertificateInTheHeaderIsRejected() throws Exception {
        trustHeaderFromProxy();
        assertRejected(call(proxy, escaped(untrusted.certificate())));
    }

    @Test
    void selfSignedCertificateWithTheNameOfATrustedOneIsRejected() throws Exception {
        trustHeaderFromProxy();
        assertRejected(call(proxy, escaped(sameNameAsIssued.certificate())));
    }

    @Test
    void expiredPinnedCertificateIsRejected() throws Exception {
        trustHeaderFromProxy();
        assertRejected(call(proxy, escaped(expiredPinned.certificate())));
    }

    @Test
    void proxyWithoutHeaderIsRejected() throws Exception {
        trustHeaderFromProxy();
        // what nginx sends when the caller has no certificate: the header is left out
        assertRejected(call(proxy));
        assertRejected(call(proxy, ""));
    }

    @Test
    void unreadableHeaderIsRejected() throws Exception {
        trustHeaderFromProxy();
        assertRejected(call(proxy, "not-a-certificate"));
        assertRejected(call(proxy, "-----BEGIN%20CERTIFICATE-----%0AAAAA%0A-----END%20CERTIFICATE-----%0A"));
        assertRejected(call(proxy, "%zz"));
    }

    @Test
    void headerSentTwiceIsRejected() throws Exception {
        trustHeaderFromProxy();
        assertRejected(call(proxy, escaped(issuedByPartnerCa.certificate()), escaped(pinned.certificate())));
    }

    // --- a caller past nginx, such as a flow in the runtime calling localhost:9001

    @Test
    void forgedHeaderWithoutCertificateIsRejected() throws Exception {
        trustHeaderFromProxy();
        assertRejected(call(null, escaped(issuedByPartnerCa.certificate())));
    }

    @Test
    void forgedHeaderWithAnotherCertificateIsRejected() throws Exception {
        trustHeaderFromProxy();
        // the connection's own certificate is the caller's, the header is ignored
        assertRejected(call(untrusted, escaped(issuedByPartnerCa.certificate())));
    }

    @Test
    void trustedCertificateInTheHandshakeIsStillAcceptedNextToTheProxy() throws Exception {
        trustHeaderFromProxy();
        // a flow that calls another flow's Mutual SSL source directly, with its own certificate
        assertAccepted(call(pinned));
        assertAccepted(call(pinned, escaped(untrusted.certificate())));
    }

    @Test
    void headerSettingWithoutTrustedProxyIsNeverRead() throws Exception {
        configure(HEADER, null);
        assertRejected(call(proxy, escaped(issuedByPartnerCa.certificate())));
    }

    @Test
    void anyOfTheTrustedProxyCertificatesIsAccepted() throws Exception {
        // during a rotation both the old and the new proxy certificate are listed, written with colons or not
        String colons = MutualTlsHandler.fingerprint(proxy.certificate()).toUpperCase().replaceAll("(..)(?!$)", "$1:");
        configure(HEADER, MutualTlsHandler.fingerprint(otherProxy.certificate()) + " , " + colons);
        assertAccepted(call(proxy, escaped(pinned.certificate())));
        assertAccepted(call(otherProxy, escaped(pinned.certificate())));
    }

    @Test
    void anUnlistedProxyCertificateIsJustACallerCertificate() throws Exception {
        configure(HEADER, MutualTlsHandler.fingerprint(otherProxy.certificate()));
        assertRejected(call(proxy, escaped(pinned.certificate())));
    }

    // --- a partner's chain: root CA, intermediate CA, client

    @Test
    void clientOfAnIntermediateNeedsTheIntermediateUploadedBehindNginx() throws Exception {
        // nginx passes on only the client's own certificate, not the intermediate the caller sent
        configure(HEADER, MutualTlsHandler.fingerprint(proxy.certificate()), partnerRoot.certificate());
        assertRejected(call(proxy, escaped(issuedByIntermediate.certificate())));

        configure(HEADER, MutualTlsHandler.fingerprint(proxy.certificate()), partnerRoot.certificate(), intermediate.certificate());
        assertAccepted(call(proxy, escaped(issuedByIntermediate.certificate())));
    }

    @Test
    void clientWithItsIntermediateInTheHeaderIsAccepted() throws Exception {
        configure(HEADER, MutualTlsHandler.fingerprint(proxy.certificate()), partnerRoot.certificate());
        assertAccepted(call(proxy, escaped(issuedByIntermediate.certificate()) + escaped(intermediate.certificate())));
    }

    @Test
    void parsesTheCertificateAsNginxEscapesIt() throws Exception {
        X509Certificate[] chain = MutualTlsHandler.parseCertificates(escaped(issuedByPartnerCa.certificate()));
        assertArrayEquals(new X509Certificate[] {issuedByPartnerCa.certificate()}, chain);

        assertThrows(CertificateException.class, () -> MutualTlsHandler.parseCertificates(""));
    }

    @Test
    void parsesTheTrustedProxyFingerprints() {
        String a = "ab".repeat(32);
        String b = "0F".repeat(32);
        assertEquals(java.util.Set.of(a, b.toLowerCase()),
                MutualTlsHandler.parseFingerprints(" " + a + ",, " + b.replaceAll("(..)(?!$)", "$1:") + ", not-a-fingerprint, " + "ab".repeat(20)));
        assertEquals(java.util.Set.of(), MutualTlsHandler.parseFingerprints(null));
        assertEquals(java.util.Set.of(), MutualTlsHandler.parseFingerprints(" "));
    }

    // --- helpers

    private void trustHeaderFromProxy() throws Exception {
        // what MutualSSL does with assimbly.mutual-tls.client-certificate-header=X-Client-Cert
        // and assimbly.mutual-tls.trusted-proxy-certificates=<nginx's fingerprint>
        configure(HEADER, MutualTlsHandler.fingerprint(proxy.certificate()));
    }

    private void configure(String header, String trustedProxies) throws Exception {
        configure(header, trustedProxies, partnerCa.certificate(), pinned.certificate(), expiredPinned.certificate());
    }

    private void configure(String header, String trustedProxies, X509Certificate... uploaded) throws Exception {
        X509TrustManager trustManager = new SSLConfiguration().createTrustManager(java.util.List.of(uploaded));
        MutualTlsHandler.getInstance(connectionId).configure("/partner", false, trustManager, header, trustedProxies);
    }

    private static void assertAccepted(HttpResponse<String> response) {
        assertEquals(200, response.statusCode());
        assertEquals("accepted", response.body());
    }

    private static void assertRejected(HttpResponse<String> response) {
        assertEquals(403, response.statusCode());
        assertTrue(response.body().contains("Client certificate not accepted"), response.body());
    }

    private HttpResponse<String> call(Identity client, String... headerValues) throws Exception {
        return send(client, "/partner", headerValues);
    }

    private HttpResponse<String> send(Identity client, String path, String... headerValues) throws Exception {
        KeyManager[] keyManagers = null;
        if (client != null) {
            KeyStore keystore = KeyStore.getInstance("PKCS12");
            keystore.load(null, null);
            keystore.setKeyEntry("client", client.keys().getPrivate(), "pw".toCharArray(), new Certificate[] {client.certificate()});
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(keystore, "pw".toCharArray());
            keyManagers = kmf.getKeyManagers();
        }
        TrustManager[] trustAll = {new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        }};
        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(keyManagers, trustAll, new SecureRandom());
        SSLParameters parameters = new SSLParameters();
        parameters.setEndpointIdentificationAlgorithm(null);

        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("https://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20)).GET();
        for (String value : headerValues) {
            request.header(HEADER, value);
        }

        try (HttpClient client2 = HttpClient.newBuilder().sslContext(sslContext).sslParameters(parameters).build()) {
            return client2.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    // As nginx's $ssl_client_escaped_cert: the PEM, URL-encoded
    private static String escaped(X509Certificate certificate) throws Exception {
        return URLEncoder.encode(pem(certificate), StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String pem(X509Certificate certificate) throws Exception {
        return "-----BEGIN CERTIFICATE-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(certificate.getEncoded())
                + "\n-----END CERTIFICATE-----\n";
    }

    private static Identity certificate(String name, Identity issuer, boolean ca, Date from, Date until) throws Exception {
        return certificate(name, issuer, ca, from, until, null);
    }

    private static Identity certificate(String name, Identity issuer, boolean ca, Date from, Date until, X500Name claimedIssuer) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keys = generator.generateKeyPair();

        X500Name issuerName = claimedIssuer != null ? claimedIssuer
                : issuer != null ? new X500Name(issuer.certificate().getSubjectX500Principal().getName()) : new X500Name(name);
        PrivateKey signingKey = issuer != null ? issuer.keys().getPrivate() : keys.getPrivate();

        JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(issuerName, BigInteger.valueOf(System.nanoTime()),
                from, until, new X500Name(name), keys.getPublic());
        if (ca) {
            builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(true));
        }
        X509Certificate certificate = new JcaX509CertificateConverter()
                .getCertificate(builder.build(new JcaContentSignerBuilder("SHA256withRSA").build(signingKey)));
        return new Identity(keys, certificate);
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

}
