package org.assimbly.util;

import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySourcesPropertyResolver;

import java.util.Locale;
import java.util.Map;

/**
 * The runtime's settings, all under {@code assimbly.*} and read through Spring's configuration, so each can come from
 * application.yml, a profile, a -D argument or an environment variable ({@code assimbly.quartz.thread-count} is also
 * {@code ASSIMBLY_QUARTZ_THREAD_COUNT}). A setting that isn't set under its name is read from the environment variable
 * that configured it before, such as {@code QUARTZ_THREAD_COUNT}, so existing deployments keep working.
 * Without Spring, as in plain unit tests, a setting is read from those environment variables.
 * A blank value counts as unset.
 * A value is used as written: ${...} in it is not resolved, as with the environment variables before, so a password
 * that contains ${ stays as it is. This holds for application.yml too: give these settings a value there, not ${...}.
 */
public final class Settings {

    public static final String ENCRYPTION_SECRET = "assimbly.encryption-secret";
    public static final String CACHE = "assimbly.cache";
    public static final String KEYSTORE_PASSWORD = "assimbly.keystore.password";
    public static final String MSG_COLLECTOR_LIMIT_BODY_LENGTH = "assimbly.msg-collector.limit-body-length";
    public static final String BLACKLISTED_ROUTES_PARTS = "assimbly.blacklisted-routes-parts";
    public static final String JSCH_SERVER_HOST_KEY = "assimbly.jsch.server-host-key";
    public static final String JSCH_PUBKEY_ACCEPTED_ALGORITHMS = "assimbly.jsch.pubkey-accepted-algorithms";
    public static final String JSCH_KEX = "assimbly.jsch.kex";
    public static final String DEPENDENCY_HEALTH_URLS = "assimbly.dependency-health-urls";
    public static final String QUARTZ_THREAD_COUNT = "assimbly.quartz.thread-count";
    public static final String QUARTZ_MISFIRE_THRESHOLD = "assimbly.quartz.misfire-threshold";
    public static final String QUARTZ_MISFIRE_WATCHDOG_INTERVAL = "assimbly.quartz.misfire-watchdog-interval";
    public static final String GEMINI_API_KEY = "assimbly.gemini.api-key";
    public static final String GEMINI_MODEL_NAME = "assimbly.gemini.model-name";
    /**
     * The request header in which a TLS-terminating proxy in front of the runtime, such as nginx, passes on the
     * client certificate of a Mutual SSL caller (URL-encoded PEM, like nginx's $ssl_client_escaped_cert).
     * The header is only read on a connection on which the proxy presents one of the client certificates of
     * {@link #MUTUAL_TLS_TRUSTED_PROXY_CERTIFICATES}, so a caller that reaches the runtime's HTTPS port past the proxy,
     * such as a flow in the runtime itself, can't forge it. Unset, the runtime only accepts a client certificate from
     * its own TLS handshake.
     */
    public static final String MUTUAL_TLS_CLIENT_CERTIFICATE_HEADER = "assimbly.mutual-tls.client-certificate-header";
    /**
     * Comma-separated SHA-256 fingerprints (hex, colons optional) of the client certificates that the proxy presents
     * to the runtime. More than one allows rotating the proxy certificate without downtime. Unset, the header of
     * {@link #MUTUAL_TLS_CLIENT_CERTIFICATE_HEADER} is never read.
     */
    public static final String MUTUAL_TLS_TRUSTED_PROXY_CERTIFICATES = "assimbly.mutual-tls.trusted-proxy-certificates";

    /** The environment variable each setting was read from before it had its assimbly.* name. */
    static final Map<String, String> LEGACY_VARIABLES = Map.ofEntries(
            Map.entry(KEYSTORE_PASSWORD, "KEYSTORE_PWD"),
            Map.entry(MSG_COLLECTOR_LIMIT_BODY_LENGTH, "MSG_COLLECTOR_LIMIT_BODY_LENGTH"),
            Map.entry(BLACKLISTED_ROUTES_PARTS, "BLACKLISTED_ROUTES_PARTS"),
            Map.entry(JSCH_SERVER_HOST_KEY, "JSCH_SERVER_HOST_KEY"),
            Map.entry(JSCH_PUBKEY_ACCEPTED_ALGORITHMS, "JSCH_PUBKEY_ACCEPTED_ALGORITHMS"),
            Map.entry(JSCH_KEX, "JSCH_KEX"),
            Map.entry(DEPENDENCY_HEALTH_URLS, "DEPENDENCY_HEALTH_URLS"),
            Map.entry(QUARTZ_THREAD_COUNT, "QUARTZ_THREAD_COUNT"),
            Map.entry(QUARTZ_MISFIRE_THRESHOLD, "QUARTZ_MISFIRE_THRESHOLD"),
            Map.entry(QUARTZ_MISFIRE_WATCHDOG_INTERVAL, "QUARTZ_MISFIRE_WATCHDOG_INTERVAL"),
            Map.entry(GEMINI_API_KEY, "GEMINI_API_KEY"),
            Map.entry(GEMINI_MODEL_NAME, "GEMINI_MODEL_NAME"));

    private static volatile RawValues values;

    private Settings() {
    }

    /** Called by {@link SettingsEnvironmentPostProcessor} when a Spring application starts. */
    static synchronized void setEnvironment(ConfigurableEnvironment environment) {
        values = environment == null ? null : new RawValues(environment);
    }

    /** Called when that application's context closes, so later code without Spring reads the environment again. */
    static synchronized void forgetEnvironment(ConfigurableEnvironment environment) {
        if (values != null && values.environment == environment) {
            values = null;
        }
    }

    /**
     * The setting's value, or null when it isn't set or is blank. Takes a setting's name or, as for the
     * Elasticsearch store's credentials, any other name, which is looked up exactly as written.
     */
    public static String get(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String value = read(name);
        if (value == null && LEGACY_VARIABLES.containsKey(name)) {
            value = read(LEGACY_VARIABLES.get(name));
        }
        return value;
    }

    /** The setting's value, or the default when it isn't set or is blank. */
    public static String get(String name, String defaultValue) {
        String value = get(name);
        return value == null ? defaultValue : value;
    }

    private static String read(String name) {
        RawValues current = values;
        String value = current != null ? current.get(name) : System.getenv(environmentVariable(name));
        return value == null || value.isBlank() ? null : value;
    }

    /** The environment variable Spring also reads for a setting: assimbly.cache is ASSIMBLY_CACHE. */
    static String environmentVariable(String name) {
        return name.replace('.', '_').replace('-', '_').toUpperCase(Locale.ROOT);
    }

    /** Spring's property sources, read without resolving ${...}; Spring Boot's first source maps names to variables. */
    private static final class RawValues extends PropertySourcesPropertyResolver {

        private final ConfigurableEnvironment environment;

        RawValues(ConfigurableEnvironment environment) {
            super(environment.getPropertySources());
            this.environment = environment;
            // set now, so concurrent first reads don't each create one
            setConversionService(environment.getConversionService());
        }

        String get(String name) {
            return getPropertyAsRawString(name);
        }
    }
}
