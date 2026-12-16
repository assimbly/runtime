package org.assimbly.util;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Hands Spring's environment to {@link Settings} when the application starts, before any bean is created, so classes
 * that read a setting into a static field get it from Spring too. The environment is read when a setting is asked
 * for, so the configuration files Spring loads after this still count.
 */
public class SettingsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Settings.setEnvironment(environment);
    }
}
