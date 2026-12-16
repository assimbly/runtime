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

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SettingsTest {

    @AfterEach
    void forgetEnvironment() {
        Settings.setEnvironment(null);
    }

    @Test
    void namesMapToTheEnvironmentVariablesInUse() {
        assertThat(Settings.environmentVariable(Settings.QUARTZ_THREAD_COUNT)).isEqualTo("QUARTZ_THREAD_COUNT");
        assertThat(Settings.environmentVariable(Settings.ENCRYPTION_SECRET)).isEqualTo("ASSIMBLY_ENCRYPTION_SECRET");
        assertThat(Settings.environmentVariable(Settings.MSG_COLLECTOR_LIMIT_BODY_LENGTH)).isEqualTo("MSG_COLLECTOR_LIMIT_BODY_LENGTH");
        assertThat(Settings.environmentVariable(Settings.JSCH_PUBKEY_ACCEPTED_ALGORITHMS)).isEqualTo("JSCH_PUBKEY_ACCEPTED_ALGORITHMS");
        assertThat(Settings.environmentVariable("ELASTIC_PASSWORD")).isEqualTo("ELASTIC_PASSWORD");
    }

    @Test
    void readsTheEnvironmentVariableWithoutSpring() {
        assertThat(Settings.get("path")).isNotNull().isEqualTo(System.getenv("PATH"));
        assertThat(Settings.get("assimbly.not-set-anywhere")).isNull();
    }

    @Test
    void readsTheEnvironmentVariableThroughSpringUnderItsSettingName() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        Map.of("QUARTZ_THREAD_COUNT", "20", "ELASTIC_PASSWORD", "elastic")));
        ConfigurationPropertySources.attach(environment);
        Settings.setEnvironment(environment);

        assertThat(Settings.get(Settings.QUARTZ_THREAD_COUNT)).isEqualTo("20");
        assertThat(Settings.get("ELASTIC_PASSWORD")).isEqualTo("elastic");
    }

    @Test
    void usesTheDefaultWhenUnsetOrBlank() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of(Settings.QUARTZ_THREAD_COUNT, " ")));
        Settings.setEnvironment(environment);

        assertThat(Settings.get(Settings.QUARTZ_THREAD_COUNT, "10")).isEqualTo("10");
        assertThat(Settings.get(Settings.QUARTZ_MISFIRE_THRESHOLD, "60000")).isEqualTo("60000");
    }

    @Test
    void aSpringApplicationHandsOverItsConfiguration() {
        SpringApplication application = new SpringApplication(EmptyConfiguration.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);

        try (ConfigurableApplicationContext _ = application.run("--quartz.thread-count=30")) {
            assertThat(Settings.get(Settings.QUARTZ_THREAD_COUNT, "10")).isEqualTo("30");
        }
    }

    @Test
    void usesAValueAsWrittenWithoutResolvingPlaceholders() {
        SpringApplication application = new SpringApplication(EmptyConfiguration.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);

        try (ConfigurableApplicationContext _ = application.run("--keystore.pwd=ab${x}cd", "--gemini.api-key=a${user.home}b")) {
            assertThat(Settings.get(Settings.KEYSTORE_PWD)).isEqualTo("ab${x}cd");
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

    @Configuration(proxyBeanMethods = false)
    static class EmptyConfiguration {
    }
}
