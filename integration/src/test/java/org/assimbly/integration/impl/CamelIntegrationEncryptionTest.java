package org.assimbly.integration.impl;

import org.assimbly.util.EncryptionUtil;
import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Connections decrypt their keys with ASSIMBLY_ENCRYPTION_SECRET, like the rest of a Flow, not with the Jasypt password. */
class CamelIntegrationEncryptionTest {

    // As set for the tests in this module's pom.xml
    private static final String ASSIMBLY_ENCRYPTION_SECRET = "integration-test-secret";

    @Test
    void connectionsDecryptWithTheEncryptionSecret() throws Exception {
        CamelIntegration integration = new CamelIntegration(false);
        try {
            Properties jasypt = new Properties();
            jasypt.setProperty("password", "another-jasypt-password");
            jasypt.setProperty("algorithm", EncryptionUtil.PBE_ALGORITHM);
            integration.setEncryptionProperties(jasypt);

            String password = new EncryptionUtil(ASSIMBLY_ENCRYPTION_SECRET).encrypt("db-password");
            EncryptionUtil connections = (EncryptionUtil) integration.getContext().getRegistry().lookupByName("encryptionUtil");

            assertEquals("db-password", connections.decrypt(password));
        } finally {
            integration.stop();
        }
    }
}
