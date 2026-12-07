package org.assimbly.dil.blocks.processors;

import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.component.as2.api.AS2CompressionAlgorithm;
import org.apache.camel.component.as2.api.AS2SignatureAlgorithm;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.DefaultExchange;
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

import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AS2KeyProcessorTest {

    private static final String PASSWORD = "test-password";
    private static final String ALIAS = "own";

    @TempDir
    static Path folder;

    private static KeyPair ownKeys;
    private static X509Certificate ownCertificate;
    private static X509Certificate partnerCertificate;
    private static String keystoreUri;
    private static String partnerCertificateUri;

    private CamelContext context;
    private final AS2KeyProcessor processor = new AS2KeyProcessor();

    @BeforeAll
    static void createKeys() throws Exception {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
        ownKeys = newKeyPair();
        ownCertificate = selfSigned(ownKeys, "CN=Own");
        partnerCertificate = selfSigned(newKeyPair(), "CN=Partner");

        KeyStore keystore = KeyStore.getInstance("PKCS12");
        keystore.load(null, null);
        keystore.setKeyEntry(ALIAS, ownKeys.getPrivate(), PASSWORD.toCharArray(), new Certificate[] {ownCertificate});
        Path keystoreFile = folder.resolve("own.p12");
        try (OutputStream out = Files.newOutputStream(keystoreFile)) {
            keystore.store(out, PASSWORD.toCharArray());
        }
        keystoreUri = keystoreFile.toUri().toString();

        Path partnerFile = folder.resolve("partner.cer");
        Files.write(partnerFile, partnerCertificate.getEncoded());
        partnerCertificateUri = partnerFile.toUri().toString();
    }

    @BeforeEach
    void startContext() {
        context = new DefaultCamelContext();
        context.start();
    }

    @AfterEach
    void stopContext() {
        context.stop();
    }

    @Test
    void setsSigningKeyAndCertificate() throws Exception {
        Exchange exchange = exchange("SIGNED", keystoreUri, null);

        processor.process(exchange);

        assertArrayEquals(new Certificate[] {ownCertificate},
                exchange.getMessage().getHeader("CamelAs2.signingCertificateChain", Certificate[].class));
        assertEquals(ownKeys.getPrivate(), exchange.getMessage().getHeader("CamelAs2.signingPrivateKey", PrivateKey.class));
    }

    @Test
    void doesNotSignWithoutPasswordAndAlias() throws Exception {
        Exchange exchange = exchange("SIGNED", keystoreUri, null);
        exchange.removeProperty("keyPassword");
        exchange.setProperty("keyAlias", " ");

        processor.process(exchange);

        assertNoAs2Headers(exchange);
    }

    @Test
    void setsPartnerCertificateForEncryptionFromRawValue() throws Exception {
        Exchange exchange = exchange("ENCRYPTED", null, "RAW(" + partnerCertificateUri + ")");

        processor.process(exchange);

        assertArrayEquals(new Certificate[] {partnerCertificate},
                exchange.getMessage().getHeader("CamelAs2.encryptingCertificateChain", Certificate[].class));
        assertFalse(exchange.getMessage().getHeaders().containsKey("CamelAs2.signingPrivateKey"));
    }

    @Test
    void setsCompressionForCompressedStructures() throws Exception {
        Exchange exchange = exchange("SIGNED_ENCRYPTED_COMPRESSED", keystoreUri, partnerCertificateUri);

        processor.process(exchange);

        assertEquals(AS2CompressionAlgorithm.ZLIB, exchange.getMessage().getHeader("CamelAs2.compressionAlgorithm"));
        assertEquals(ownKeys.getPrivate(), exchange.getMessage().getHeader("CamelAs2.signingPrivateKey"));
        assertArrayEquals(new Certificate[] {partnerCertificate},
                exchange.getMessage().getHeader("CamelAs2.encryptingCertificateChain", Certificate[].class));
    }

    @Test
    void setsNothingForPlainMessages() throws Exception {
        Exchange exchange = exchange("PLAIN", "", "");

        processor.process(exchange);

        assertNoAs2Headers(exchange);
    }

    @Test
    void failsForUnknownAlias() {
        Exchange exchange = exchange("SIGNED", keystoreUri, null);
        exchange.setProperty("keyAlias", "unknown");

        assertThrows(IllegalStateException.class, () -> processor.process(exchange));
    }

    @Test
    void signingAlgorithmIsAnAs2SignatureAlgorithm() throws Exception {
        // The inbound step passes this name as the signingAlgorithm option of the as2 server
        Certificate[] chain = AS2KeyProcessor.getSigningCertificateChain(folder.resolve("own.p12").toUri(), PASSWORD, ALIAS);

        String algorithm = AS2KeyProcessor.getSigningAlgorithm(chain);

        assertEquals(AS2SignatureAlgorithm.SHA256WITHRSA, AS2SignatureAlgorithm.valueOf(algorithm));
    }

    /** The properties the as2-action Kamelet sets before calling the processor. */
    private Exchange exchange(String messageStructure, String certificateForSigning, String certificateForEncrypt) {
        Exchange exchange = new DefaultExchange(context);
        exchange.setProperty("messageStructure", messageStructure);
        exchange.setProperty("keyPassword", PASSWORD);
        exchange.setProperty("keyAlias", ALIAS);
        exchange.setProperty("certificateForSigning", certificateForSigning);
        exchange.setProperty("certificateForEncrypt", certificateForEncrypt);
        return exchange;
    }

    private static void assertNoAs2Headers(Exchange exchange) {
        assertFalse(exchange.getMessage().getHeaders().keySet().stream().anyMatch(name -> name.startsWith("CamelAs2.")),
                exchange.getMessage().getHeaders().toString());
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

}
