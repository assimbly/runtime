package org.assimbly.util;

import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.PropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;

import java.util.Locale;

/**
 * The runtime's settings, read through Spring's configuration, so each can come from application.yml, a profile,
 * a -D argument or an environment variable. Spring finds a name such as {@code quartz.thread-count} also as the
 * environment variable {@code QUARTZ_THREAD_COUNT}, so the variables that configure the runtime today keep working.
 * Without Spring, as in plain unit tests, a setting is read from that environment variable.
 * A value is used as written: ${...} in it is not resolved, as with the environment variables before, so a password
 * that contains ${ stays as it is.
 */
public final class Settings {

    public static final String ENCRYPTION_SECRET = "assimbly.encryption-secret";
    public static final String CACHE = "assimbly.cache";
    public static final String KEYSTORE_PWD = "keystore.pwd";
    public static final String MSG_COLLECTOR_LIMIT_BODY_LENGTH = "msg-collector.limit-body-length";
    public static final String BLACKLISTED_ROUTES_PARTS = "blacklisted-routes-parts";
    public static final String JSCH_SERVER_HOST_KEY = "jsch.server-host-key";
    public static final String JSCH_PUBKEY_ACCEPTED_ALGORITHMS = "jsch.pubkey-accepted-algorithms";
    public static final String JSCH_KEX = "jsch.kex";
    public static final String DEPENDENCY_HEALTH_URLS = "dependency-health-urls";
    public static final String QUARTZ_THREAD_COUNT = "quartz.thread-count";
    public static final String QUARTZ_MISFIRE_THRESHOLD = "quartz.misfire-threshold";
    public static final String QUARTZ_MISFIRE_WATCHDOG_INTERVAL = "quartz.misfire-watchdog-interval";
    public static final String GEMINI_API_KEY = "gemini.api-key";
    public static final String GEMINI_MODEL_NAME = "gemini.model-name";

    private static volatile RawValues values;

    private Settings() {
    }

    /** Called by {@link SettingsEnvironmentPostProcessor} when a Spring application starts. */
    static void setEnvironment(ConfigurableEnvironment environment) {
        values = environment == null ? null : new RawValues(environment.getPropertySources());
    }

    /** The setting's value, or null when it isn't set. */
    public static String get(String name) {
        RawValues current = values;
        if (current != null) {
            return current.get(name);
        }
        return System.getenv(environmentVariable(name));
    }

    /** The setting's value, or the default when it isn't set or is blank. */
    public static String get(String name, String defaultValue) {
        String value = get(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }

    /** The environment variable Spring also reads for a setting: quartz.thread-count is QUARTZ_THREAD_COUNT. */
    static String environmentVariable(String name) {
        return name.replace('.', '_').replace('-', '_').toUpperCase(Locale.ROOT);
    }

    /** Spring's property sources, read without resolving ${...}; Spring Boot's first source maps names to variables. */
    private static final class RawValues extends PropertySourcesPropertyResolver {

        RawValues(PropertySources propertySources) {
            super(propertySources);
        }

        String get(String name) {
            return getPropertyAsRawString(name);
        }
    }
}
