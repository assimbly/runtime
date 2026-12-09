package org.assimbly.integration.impl.manager;

import org.apache.camel.CamelContext;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.SimpleRegistry;
import org.apache.camel.support.jsse.SSLContextParameters;
import org.assimbly.util.BaseDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SSLManagerTest {

    @TempDir
    Path dir;

    @Test
    void sslContextsAreRegisteredByTheStoreTheyTrust() throws Exception {
        String baseDirectory = BaseDirectory.getInstance().getBaseDirectory();
        SimpleRegistry registry = new SimpleRegistry();

        try (CamelContext context = new DefaultCamelContext(registry)) {
            BaseDirectory.getInstance().setBaseDirectory(dir.toString());

            new SSLManager().setSSLContext(context, registry);

            SSLContextParameters sslContext = assertInstanceOf(SSLContextParameters.class, registry.lookupByName("sslContext"));
            SSLContextParameters cacerts = assertInstanceOf(SSLContextParameters.class, registry.lookupByName("cacerts"));

            assertSame(registry.lookupByName("strictOutbound"), registry.lookupByName("truststore"));
            assertNotSame(sslContext, cacerts);
            // No trust managers: the JDK's default CAs are used
            assertNull(cacerts.getTrustManagers());
        } finally {
            BaseDirectory.getInstance().setBaseDirectory(baseDirectory);
        }
    }

}
