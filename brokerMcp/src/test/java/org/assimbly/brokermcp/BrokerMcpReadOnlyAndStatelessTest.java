package org.assimbly.brokermcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.assimbly.broker.Broker;
import org.assimbly.broker.BrokerManager;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.lang.reflect.Proxy;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = BrokerMcpReadOnlyAndStatelessTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "assimbly.mcp.broker.enabled=true",
                "assimbly.mcp.broker.protocol=stateless",
                "assimbly.mcp.broker.read-only=true",
                "assimbly.mcp.broker.endpoint=/mcp/broker"
        }
)
class BrokerMcpReadOnlyAndStatelessTest {

    @LocalServerPort
    private int port;

    @SpringBootApplication
    static class TestApp {

        @Bean
        @Primary
        BrokerManager testBrokerManager() {
            Broker stub = (Broker) Proxy.newProxyInstance(
                    Broker.class.getClassLoader(),
                    new Class<?>[]{Broker.class},
                    (proxy, method, args) -> "status".equals(method.getName()) ? "started-stateless" : "ok"
            );
            return new BrokerManager(stub, stub);
        }
    }

    @Test
    void statelessReadOnlyModeExposesOnlyReadOnlyTools() {
        var transport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                .endpoint("/mcp/broker")
                .build();

        try (McpSyncClient client = McpClient.sync(transport).build()) {
            client.initialize();

            ListToolsResult tools = client.listTools();
            assertThat(tools.tools()).isNotEmpty();
            assertThat(tools.tools()).allSatisfy((Tool tool) -> {
                assertThat(tool.annotations()).isNotNull();
                assertThat(tool.annotations().readOnlyHint()).isTrue();
            });
            assertThat(tools.tools()).extracting(Tool::name)
                    .contains("get_broker_status", "list_queues", "browse_messages")
                    .doesNotContain("start_broker", "stop_broker", "delete_queue", "clear_all_queues", "send_broker_message", "remove_messages");

            CallToolResult status = client.callTool(new CallToolRequest("get_broker_status", Map.of()));
            assertThat(status.isError()).isFalse();
            assertThat(((TextContent) status.content().getFirst()).text()).isEqualTo("started-stateless");
        }
    }
}
