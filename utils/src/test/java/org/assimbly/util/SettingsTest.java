package org.assimbly.util;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SettingsTest {

    @AfterEach
    void forgetEnvironment() {
        Settings.setEnvironment(null);
    }

    // every setting, with the environment variable that configured it before it had its assimbly.* name
    private static final Map<String, String> VARIABLES_IN_USE = Map.ofEntries(
            Map.entry(Settings.ENCRYPTION_SECRET, "ASSIMBLY_ENCRYPTION_SECRET"),
            Map.entry(Settings.CACHE, "ASSIMBLY_CACHE"),
            Map.entry(Settings.KEYSTORE_PASSWORD, "KEYSTORE_PWD"),
            Map.entry(Settings.MSG_COLLECTOR_LIMIT_BODY_LENGTH, "MSG_COLLECTOR_LIMIT_BODY_LENGTH"),
            Map.entry(Settings.BLACKLISTED_ROUTES_PARTS, "BLACKLISTED_ROUTES_PARTS"),
            Map.entry(Settings.JSCH_SERVER_HOST_KEY, "JSCH_SERVER_HOST_KEY"),
            Map.entry(Settings.JSCH_PUBKEY_ACCEPTED_ALGORITHMS, "JSCH_PUBKEY_ACCEPTED_ALGORITHMS"),
            Map.entry(Settings.JSCH_KEX, "JSCH_KEX"),
            Map.entry(Settings.DEPENDENCY_HEALTH_URLS, "DEPENDENCY_HEALTH_URLS"),
            Map.entry(Settings.QUARTZ_THREAD_COUNT, "QUARTZ_THREAD_COUNT"),
            Map.entry(Settings.QUARTZ_MISFIRE_THRESHOLD, "QUARTZ_MISFIRE_THRESHOLD"),
            Map.entry(Settings.QUARTZ_MISFIRE_WATCHDOG_INTERVAL, "QUARTZ_MISFIRE_WATCHDOG_INTERVAL"),
            Map.entry(Settings.GEMINI_API_KEY, "GEMINI_API_KEY"),
            Map.entry(Settings.GEMINI_MODEL_NAME, "GEMINI_MODEL_NAME"),
            Map.entry(Settings.MUTUAL_TLS_CLIENT_CERTIFICATE_HEADER, "ASSIMBLY_MUTUAL_TLS_CLIENT_CERTIFICATE_HEADER"),
            Map.entry(Settings.MUTUAL_TLS_TRUSTED_PROXY_CERTIFICATES, "ASSIMBLY_MUTUAL_TLS_TRUSTED_PROXY_CERTIFICATES"));

    @Test
    void everySettingIsUnderAssimblyAndFindsTheEnvironmentVariableInUse() throws IllegalAccessException {
        List<String> names = new ArrayList<>();
        for (Field field : Settings.class.getFields()) {
            names.add((String) field.get(null));
        }
        assertThat(names).containsExactlyInAnyOrderElementsOf(VARIABLES_IN_USE.keySet());

        VARIABLES_IN_USE.forEach((name, variable) -> {
            assertThat(name).startsWith("assimbly.");
            assertThat(Settings.LEGACY_VARIABLES.getOrDefault(name, Settings.environmentVariable(name))).isEqualTo(variable);
        });
    }

    @Test
    void readsTheEnvironmentVariableWithoutSpring() {
        assertThat(Settings.get("path")).isNotNull().isEqualTo(System.getenv("PATH"));
        assertThat(Settings.get("assimbly.not-set-anywhere")).isNull();
        assertThat(Settings.get(null)).isNull();
        assertThat(Settings.get(" ")).isNull();
    }

    @Test
    void readsTheEnvironmentVariablesThroughSpring() {
        Settings.setEnvironment(environmentWithVariables(Map.of(
                "ASSIMBLY_CACHE", "true", "QUARTZ_THREAD_COUNT", "20", "KEYSTORE_PWD", "secret", "ELASTIC_PASSWORD", "elastic")));

        assertThat(Settings.get(Settings.CACHE)).isEqualTo("true");
        assertThat(Settings.get(Settings.QUARTZ_THREAD_COUNT)).isEqualTo("20");
        assertThat(Settings.get(Settings.KEYSTORE_PASSWORD)).isEqualTo("secret");
        assertThat(Settings.get("ELASTIC_PASSWORD")).isEqualTo("elastic");
    }

    @Test
    void theSettingNameWinsOverTheEnvironmentVariableInUse() {
        StandardEnvironment environment = environmentWithVariables(Map.of(
                "QUARTZ_THREAD_COUNT", "20", "ASSIMBLY_KEYSTORE_PASSWORD", "new", "KEYSTORE_PWD", "old"));
        environment.getPropertySources().addLast(new MapPropertySource("application.yml", Map.of(Settings.QUARTZ_THREAD_COUNT, "30")));
        Settings.setEnvironment(environment);

        assertThat(Settings.get(Settings.QUARTZ_THREAD_COUNT)).isEqualTo("30");
        assertThat(Settings.get(Settings.KEYSTORE_PASSWORD)).isEqualTo("new");
    }

    @Test
    void aBlankValueCountsAsUnset() {
        StandardEnvironment environment = environmentWithVariables(Map.of("QUARTZ_MISFIRE_THRESHOLD", "30000"));
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                Settings.BLACKLISTED_ROUTES_PARTS, "", Settings.QUARTZ_THREAD_COUNT, " ", Settings.QUARTZ_MISFIRE_THRESHOLD, "")));
        Settings.setEnvironment(environment);

        assertThat(Settings.get(Settings.BLACKLISTED_ROUTES_PARTS)).isNull();
        assertThat(Settings.get(Settings.QUARTZ_THREAD_COUNT, "10")).isEqualTo("10");
        assertThat(Settings.get(Settings.QUARTZ_MISFIRE_THRESHOLD, "60000")).isEqualTo("30000");
    }

    @Test
    void aSpringApplicationHandsOverItsConfiguration() {
        SpringApplication application = new SpringApplication(EmptyConfiguration.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);

        try (ConfigurableApplicationContext _ = application.run("--assimbly.quartz.thread-count=30")) {
            assertThat(Settings.get(Settings.QUARTZ_THREAD_COUNT, "10")).isEqualTo("30");
        }
    }

    @Test
    void forgetsTheApplicationWhenItsContextCloses() {
        SpringApplication application = new SpringApplication(EmptyConfiguration.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);

        try (ConfigurableApplicationContext _ = application.run("--assimbly.not-set-anywhere=x")) {
            assertThat(Settings.get("assimbly.not-set-anywhere")).isEqualTo("x");
        }
        assertThat(Settings.get("assimbly.not-set-anywhere")).isNull();
    }

    @Test
    void usesAValueAsWrittenWithoutResolvingPlaceholders() {
        SpringApplication application = new SpringApplication(EmptyConfiguration.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);

        try (ConfigurableApplicationContext _ = application.run("--assimbly.keystore.password=ab${x}cd", "--assimbly.gemini.api-key=a${user.home}b")) {
            assertThat(Settings.get(Settings.KEYSTORE_PASSWORD)).isEqualTo("ab${x}cd");
            assertThat(Settings.get(Settings.GEMINI_API_KEY)).isEqualTo("a${user.home}b");
        }
    }

    @Test
    void readsANumberFromTheConfigurationAsText() {
        SpringApplication application = new SpringApplication(EmptyConfiguration.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);
        application.setDefaultProperties(Map.of(Settings.QUARTZ_THREAD_COUNT, 25));

        try (ConfigurableApplicationContext _ = application.run()) {
            assertThat(Settings.get(Settings.QUARTZ_THREAD_COUNT, "10")).isEqualTo("25");
        }
    }

    private static StandardEnvironment environmentWithVariables(Map<String, Object> variables) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        ConfigurationPropertySources.attach(environment);
        return environment;
    }

    @Configuration(proxyBeanMethods = false)
    static class EmptyConfiguration {
    }
}
