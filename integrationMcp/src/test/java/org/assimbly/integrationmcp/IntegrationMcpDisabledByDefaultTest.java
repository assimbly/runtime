package org.assimbly.integrationmcp;

import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.McpSyncServer;
import org.assimbly.integration.Integration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.lang.reflect.Proxy;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = IntegrationMcpDisabledByDefaultTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class IntegrationMcpDisabledByDefaultTest {

    @Autowired
    private ApplicationContext context;

    @SpringBootApplication
    static class TestApp {

        @Bean
        @Primary
        Integration testIntegration() {
            return (Integration) Proxy.newProxyInstance(
                    Integration.class.getClassLoader(),
                    new Class<?>[]{Integration.class},
                    (proxy, method, args) -> null
            );
        }
    }

    @Test
    void integrationMcpIsOptInByDefault() {
        assertThat(context.getBeansOfType(McpSyncServer.class)).isEmpty();
        assertThat(context.getBeansOfType(McpStatelessSyncServer.class)).isEmpty();
        assertThat(context.containsBean("integrationMcpRouterFunction")).isFalse();
    }
}
