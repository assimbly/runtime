package org.assimbly.integration.impl.manager;

import org.apache.camel.CamelContext;
import org.apache.camel.impl.DefaultCamelContext;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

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
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/** The keys of an as2-source step are bound as beans and passed to the Kamelet. */
class As2InboundSecurityTest {

    private static final String PASSWORD = "test-password";
    private static final String ALIAS = "receiver";
    private static final String KEY = "flow.1.routetemplate";

    @TempDir
    Path directory;

    private CamelContext context;
    private FlowManager flowManager;

    @BeforeEach
    void startContext() {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
        context = new DefaultCamelContext();
        flowManager = new FlowManager(context);
        context.start();
    }

    @AfterEach
    void stopContext() {
        context.stop();
    }

    @Test
    void bindsSigningKeysAndSetsTheSigningAlgorithm() throws Exception {
        String keystore = keystore().toUri().toString();
        TreeMap<String, String> properties = new TreeMap<>(Map.of(KEY, templatedRoute(Map.of(
                "signingPrivateKey", keystore,
                "signingCertificateChain", keystore,
                "password", PASSWORD,
                "alias", ALIAS))));

        flowManager.initializeAs2InboundSecurity("flow", properties);

        Map<String, String> parameters = parameters(properties.get(KEY));
        assertEquals("SHA256WITHRSA", parameters.get("signingAlgorithm"));
        assertEquals("#signingPrivateKey-flow-" + KEY, parameters.get("signingPrivateKey"));
        assertEquals("#signingCertificateChain-flow-" + KEY, parameters.get("signingCertificateChain"));
        assertFalse(parameters.containsKey("password"));
        assertFalse(parameters.containsKey("alias"));
        assertInstanceOf(PrivateKey.class, context.getRegistry().lookupByName("signingPrivateKey-flow-" + KEY));
        assertInstanceOf(Certificate[].class, context.getRegistry().lookupByName("signingCertificateChain-flow-" + KEY));
    }

    @Test
    void setsNoSigningAlgorithmWithoutSigningCertificate() throws Exception {
        TreeMap<String, String> properties = new TreeMap<>(Map.of(KEY, templatedRoute(Map.of("as2From", "partner"))));

        flowManager.initializeAs2InboundSecurity("flow", properties);

        assertFalse(parameters(properties.get(KEY)).containsKey("signingAlgorithm"));
    }

    private static String templatedRoute(Map<String, String> parameters) {
        StringBuilder xml = new StringBuilder("<templatedRoutes xmlns=\"http://camel.apache.org/schema/spring\">"
                + "<templatedRoute routeTemplateRef=\"as2-source\" routeId=\"route\">");
        parameters.forEach((name, value) -> xml.append("<parameter name=\"").append(name)
                .append("\" value=\"").append(value).append("\"/>"));
        return xml.append("</templatedRoute></templatedRoutes>").toString();
    }

    private static Map<String, String> parameters(String xml) throws Exception {
        NodeList nodes = FlowManager.parseXml(xml).getElementsByTagNameNS("*", "parameter");
        Map<String, String> parameters = new HashMap<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Element parameter = (Element) nodes.item(i);
            parameters.put(parameter.getAttribute("name"), parameter.getAttribute("value"));
        }
        return parameters;
    }

    private Path keystore() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keys = generator.generateKeyPair();
        X500Name subject = new X500Name("CN=Receiver");
        Date now = new Date();
        X509Certificate certificate = new JcaX509CertificateConverter().setProvider(BouncyCastleProvider.PROVIDER_NAME)
                .getCertificate(new JcaX509v3CertificateBuilder(subject, BigInteger.ONE, now,
                        new Date(now.getTime() + 86_400_000L), subject, keys.getPublic())
                        .build(new JcaContentSignerBuilder("SHA256withRSA").build(keys.getPrivate())));

        KeyStore keystore = KeyStore.getInstance("PKCS12");
        keystore.load(null, null);
        keystore.setKeyEntry(ALIAS, keys.getPrivate(), PASSWORD.toCharArray(), new Certificate[] {certificate});
        Path file = directory.resolve("receiver.p12");
        try (OutputStream out = Files.newOutputStream(file)) {
            keystore.store(out, PASSWORD.toCharArray());
        }
        return file;
    }

}
