package org.assimbly.autoconfigure.integrationrest;

import org.assimbly.integration.Integration;
import org.assimbly.integration.impl.CamelIntegration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Registers the shared {@link Integration} singleton so {@code integrationRest} and {@code integrationMcp}
 * (or any custom Spring caller) control the exact same live {@link CamelIntegration} instance.
 * <p>
 * Lives outside {@code org.assimbly.integrationrest} so component scanning of controllers does not
 * evaluate {@link ConditionalOnMissingBean} before application-level {@code @Bean} definitions.
 */
@AutoConfiguration
public class IntegrationRuntimeAutoConfiguration {

    @Bean("assimblyDefaultIntegration")
    @ConditionalOnMissingBean(Integration.class)
    public Integration assimblyDefaultIntegration() throws Exception {
        return new CamelIntegration(true);
    }
}
