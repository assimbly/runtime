package org.assimbly.brokermcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.GetPromptRequest;
import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.InitializeResult;
import io.modelcontextprotocol.spec.McpSchema.ListPromptsResult;
import io.modelcontextprotocol.spec.McpSchema.ListResourceTemplatesResult;
import io.modelcontextprotocol.spec.McpSchema.ListResourcesResult;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceRequest;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = BrokerMcpStreamableTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "assimbly.mcp.broker.enabled=true",
                "assimbly.mcp.broker.endpoint=/mcp/broker",
                "assimbly.mcp.broker.max-browse-messages=50"
        }
)
class BrokerMcpStreamableTest {

    static final AtomicInteger LAST_BROWSE_LIMIT = new AtomicInteger();

    @LocalServerPort
    private int port;

    @SpringBootApplication
    static class TestApp {

        @Bean
        @Primary
        BrokerManager testBrokerManager() {
            Broker activemq = stubBroker("activemq");
            Broker artemis = stubBroker("artemis");
            return new BrokerManager(activemq, artemis);
        }

        private static Broker stubBroker(String name) {
            return (Broker) Proxy.newProxyInstance(
                    Broker.class.getClassLoader(),
                    new Class<?>[]{Broker.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "status" -> "started-" + name;
                        case "info" -> "broker=" + name;
                        case "stats" -> Map.of("broker", name, "connections", 3);
                        case "getQueues" -> "{\"queues\":[{\"name\":\"" + name + ".orders\",\"messages\":4}]}";
                        case "getTopics" -> "{\"topics\":[{\"name\":\"" + name + ".events\"}]}";
                        case "createQueue" -> "created:" + name + ":" + args[0];
                        case "sendMessage" -> "sent:" + name + ":" + args[0] + ":" + args[2];
                        case "browseMessages" -> {
                            LAST_BROWSE_LIMIT.set((Integer) args[2]);
                            yield "{\"messages\":[{\"id\":\"1\",\"endpoint\":\"" + args[0] + "\"}]}";
                        }
                        case "toString" -> "StubBroker(" + name + ")";
                        default -> "ok:" + name + ":" + method.getName();
                    }
            );
        }
    }

    @Test
    void streamableEndpointSupportsToolsResourcesAndPrompts() {
        var transport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                .endpoint("/mcp/broker")
                .build();

        try (McpSyncClient client = McpClient.sync(transport).build()) {
            InitializeResult init = client.initialize();
            assertThat(init.serverInfo().name()).isEqualTo("assimbly-broker-mcp");

            ListToolsResult toolsResult = client.listTools();
            List<String> toolNames = toolsResult.tools().stream().map(Tool::name).toList();
            assertThat(toolNames).contains(
                    "get_broker_status", "get_broker_stats", "start_broker", "stop_broker",
                    "list_queues", "create_queue", "delete_queue", "clear_all_queues",
                    "list_topics", "create_topic",
                    "browse_messages", "send_broker_message", "move_message", "remove_message"
            );

            Tool clearAll = toolsResult.tools().stream()
                    .filter(t -> t.name().equals("clear_all_queues"))
                    .findFirst().orElseThrow();
            assertThat(clearAll.annotations().destructiveHint()).isTrue();
            assertThat(clearAll.annotations().readOnlyHint()).isFalse();

            // Verify javac -parameters preserved real parameter names in generated JSON schema
            Tool statusTool = toolsResult.tools().stream()
                    .filter(t -> t.name().equals("get_broker_status"))
                    .findFirst().orElseThrow();
            assertThat(statusTool.inputSchema().toString()).contains("brokerType").doesNotContain("arg0");

            // Default brokerType (activemq)
            CallToolResult statusDefault = client.callTool(new CallToolRequest("get_broker_status", Map.of()));
            assertThat(statusDefault.isError()).isFalse();
            assertThat(firstText(statusDefault)).isEqualTo("started-activemq");

            // Explicit brokerType (artemis)
            CallToolResult statusArtemis = client.callTool(new CallToolRequest("get_broker_status", Map.of("brokerType", "artemis")));
            assertThat(statusArtemis.isError()).isFalse();
            assertThat(firstText(statusArtemis)).isEqualTo("started-artemis");

            // JSON map formatting
            CallToolResult stats = client.callTool(new CallToolRequest("get_broker_stats", Map.of("brokerType", "activemq")));
            assertThat(stats.isError()).isFalse();
            assertThat(firstText(stats)).contains("\"broker\":\"activemq\"").contains("\"connections\":3");

            // Mutation + headers parsing
            CallToolResult sent = client.callTool(new CallToolRequest("send_broker_message", Map.of(
                    "endpointName", "orders",
                    "messageBody", "hello",
                    "messageHeadersJson", "{\"priority\":\"5\"}"
            )));
            assertThat(sent.isError()).isFalse();
            assertThat(firstText(sent)).isEqualTo("sent:activemq:orders:hello");

            // Browse messages page size clamping (configured max=50)
            CallToolResult browsed = client.callTool(new CallToolRequest("browse_messages", Map.of(
                    "endpointName", "orders",
                    "page", 1,
                    "numberOfMessages", 500
            )));
            assertThat(browsed.isError()).isFalse();
            assertThat(LAST_BROWSE_LIMIT.get()).isEqualTo(50);

            // Structured error on invalid brokerType
            CallToolResult invalid = client.callTool(new CallToolRequest("get_broker_status", Map.of("brokerType", "invalid")));
            assertThat(invalid.isError()).isTrue();
            assertThat(firstText(invalid)).contains("Unknown brokerType");

            // Static resources & templates
            ListResourcesResult resources = client.listResources();
            assertThat(resources.resources()).extracting(r -> r.uri())
                    .contains("broker://default/status", "broker://default/queues", "broker://default/topics");

            ReadResourceResult defaultStatus = client.readResource(new ReadResourceRequest("broker://default/status"));
            assertThat(((TextResourceContents) defaultStatus.contents().getFirst()).text()).isEqualTo("started-activemq");

            ListResourceTemplatesResult templates = client.listResourceTemplates();
            assertThat(templates.resourceTemplates()).extracting(t -> t.uriTemplate())
                    .contains("broker://{brokerType}/status", "broker://{brokerType}/queues", "broker://{brokerType}/topics");

            ReadResourceResult artemisQueues = client.readResource(new ReadResourceRequest("broker://artemis/queues"));
            assertThat(((TextResourceContents) artemisQueues.contents().getFirst()).text()).contains("artemis.orders");

            // Prompts
            ListPromptsResult prompts = client.listPrompts();
            assertThat(prompts.prompts()).extracting(p -> p.name()).contains("diagnose_broker_backlog");

            GetPromptResult prompt = client.getPrompt(new GetPromptRequest("diagnose_broker_backlog", Map.of("brokerType", "artemis")));
            assertThat(((TextContent) prompt.messages().getFirst().content()).text()).contains("artemis");
        }
    }

    private static String firstText(CallToolResult result) {
        return ((TextContent) result.content().getFirst()).text();
    }
}
