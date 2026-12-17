package org.assimbly.util;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Hands Spring's environment to {@link Settings} when the application starts, before any bean is created, and takes
 * it back when the application's context closes, so a closed test application doesn't stay in Settings for later
 * tests. The environment is read when a setting is asked for, so the configuration files Spring loads after this
 * still count.
 */
public class SettingsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Settings.setEnvironment(environment);
        application.addListeners((ApplicationListener<ApplicationEvent>) event -> {
            // a child context's events reach this listener too; only this application's own context counts
            if (event instanceof ContextClosedEvent closed && closed.getApplicationContext().getEnvironment() == environment) {
                Settings.forgetEnvironment(environment);
            }
        });
    }
}
