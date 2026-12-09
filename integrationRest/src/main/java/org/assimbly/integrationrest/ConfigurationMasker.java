package org.assimbly.integrationrest;

/**
 * Delegates to {@link org.assimbly.util.helper.ConfigurationMasker} so REST and MCP share one secret-masking implementation.
 */
final class ConfigurationMasker {

    static final String MASK = org.assimbly.util.helper.ConfigurationMasker.MASK;

    private ConfigurationMasker() {
    }

    static String mask(String configuration) {
        return org.assimbly.util.helper.ConfigurationMasker.mask(configuration);
    }

    static boolean isSecretName(String name) {
        return org.assimbly.util.helper.ConfigurationMasker.isSecretName(name);
    }

    static String maskUriQuery(String uri) {
        return org.assimbly.util.helper.ConfigurationMasker.maskUriQuery(uri);
    }
}
