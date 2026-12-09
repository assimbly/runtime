package org.assimbly.brokermcp;

import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.McpSyncServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = BrokerMcpDisabledByDefaultTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
class BrokerMcpDisabledByDefaultTest {

    @Autowired
    private ApplicationContext context;

    @SpringBootApplication
    static class TestApp {
    }

    @Test
    void brokerMcpIsOptInByDefault() {
        assertThat(context.getBeansOfType(McpSyncServer.class)).isEmpty();
        assertThat(context.getBeansOfType(McpStatelessSyncServer.class)).isEmpty();
        assertThat(context.containsBean("brokerMcpRouterFunction")).isFalse();
    }
}
