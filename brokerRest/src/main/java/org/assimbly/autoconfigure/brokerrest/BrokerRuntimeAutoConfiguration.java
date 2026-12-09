package org.assimbly.autoconfigure.brokerrest;

import org.assimbly.broker.BrokerManager;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Registers the shared {@link BrokerManager} singleton so {@code brokerRest} and {@code brokerMcp}
 * (or any custom Spring caller) coordinate the exact same ActiveMQ and Artemis broker instances.
 * <p>
 * Lives outside {@code org.assimbly.brokerrest} so component scanning of controllers does not
 * evaluate {@link ConditionalOnMissingBean} before application-level {@code @Bean} definitions.
 */
@AutoConfiguration
public class BrokerRuntimeAutoConfiguration {

    @Bean("assimblyDefaultBrokerManager")
    @ConditionalOnMissingBean(BrokerManager.class)
    public BrokerManager assimblyDefaultBrokerManager() {
        return new BrokerManager();
    }
}
