package org.assimbly.integrationmcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.assimbly.broker.Broker;
import org.assimbly.broker.BrokerManager;
import org.assimbly.brokerrest.ManagedBrokerRuntime;
import org.assimbly.integration.Integration;
import org.assimbly.integrationrest.IntegrationRuntime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the full Gateway embedding topology: {@code integrationRest}, {@code integrationMcp},
 * {@code brokerRest}, and {@code brokerMcp} all running together in one Spring Boot WebMVC JVM
 * with {@code allow-bean-definition-overriding=false}.
 */
@SpringBootTest(
        classes = DualMcpAndRestCoexistenceTest.GatewayLikeApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.main.allow-bean-definition-overriding=false",
                "assimbly.mcp.integration.enabled=true",
                "assimbly.mcp.integration.endpoint=/mcp/integration",
                "assimbly.mcp.broker.enabled=true",
                "assimbly.mcp.broker.endpoint=/mcp/broker"
        }
)
class DualMcpAndRestCoexistenceTest {

    @LocalServerPort
    private int port;

    @Autowired
    private IntegrationRuntime integrationRuntime;

    @Autowired
    private ManagedBrokerRuntime managedBrokerRuntime;

    @Autowired
    private Integration sharedIntegration;

    @Autowired
    private BrokerManager sharedBrokerManager;

    @SpringBootApplication
    @ComponentScan(basePackages = {"org.assimbly.integrationrest", "org.assimbly.brokerrest"})
    static class GatewayLikeApp {

        @Bean
        Integration integration() {
            AtomicBoolean started = new AtomicBoolean(false);
            return (Integration) Proxy.newProxyInstance(
                    Integration.class.getClassLoader(),
                    new Class<?>[]{Integration.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "isStarted" -> started.get();
                        case "start" -> {
                            started.set(true);
                            yield null;
                        }
                        case "stop" -> {
                            started.set(false);
                            yield null;
                        }
                        case "toString" -> "SharedTestIntegration";
                        default -> "ok:" + method.getName();
                    }
            );
        }

        @Bean
        BrokerManager brokerManager() {
            Set<String> queues = ConcurrentHashMap.newKeySet();
            Broker activemq = (Broker) Proxy.newProxyInstance(
                    Broker.class.getClassLoader(),
                    new Class<?>[]{Broker.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "createQueue" -> {
                            queues.add((String) args[0]);
                            yield "success";
                        }
                        case "getQueues" -> "{\"queues\":" + queues + "}";
                        case "status" -> "started";
                        case "toString" -> "SharedTestActiveMQ";
                        default -> "ok:" + method.getName();
                    }
            );
            Broker artemis = (Broker) Proxy.newProxyInstance(
                    Broker.class.getClassLoader(),
                    new Class<?>[]{Broker.class},
                    (proxy, method, args) -> "status".equals(method.getName()) ? "stopped" : "ok"
            );
            return new BrokerManager(activemq, artemis);
        }
    }

    @Test
    void bothMcpEndpointsCoexistWithRestAndShareExactSameRuntimeInstances() throws Exception {
        // 1. Verify singleton identity between REST controllers and shared runtime beans
        assertThat(integrationRuntime.getIntegration()).isSameAs(sharedIntegration);
        assertThat(managedBrokerRuntime.getStatus("activemq")).isEqualTo(sharedBrokerManager.getStatus("activemq"));

        var integrationTransport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                .endpoint("/mcp/integration")
                .build();
        var brokerTransport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                .endpoint("/mcp/broker")
                .build();

        try (McpSyncClient integrationClient = McpClient.sync(integrationTransport).build();
             McpSyncClient brokerClient = McpClient.sync(brokerTransport).build()) {

            assertThat(integrationClient.initialize().serverInfo().name()).isEqualTo("assimbly-integration-mcp");
            assertThat(brokerClient.initialize().serverInfo().name()).isEqualTo("assimbly-broker-mcp");

            // 2. Verify strict tool partitioning between the two endpoints
            List<String> integrationTools = integrationClient.listTools().tools().stream().map(Tool::name).toList();
            List<String> brokerTools = brokerClient.listTools().tools().stream().map(Tool::name).toList();

            assertThat(integrationTools)
                    .contains("start_integration", "list_flows", "validate_uri")
                    .doesNotContain("get_broker_status", "list_queues", "browse_messages");
            assertThat(brokerTools)
                    .contains("get_broker_status", "list_queues", "browse_messages")
                    .doesNotContain("start_integration", "list_flows", "validate_uri");

            // 3. Shared Integration state: REST start -> visible via MCP; MCP stop -> visible via REST
            assertThat(firstText(integrationClient.callTool(new CallToolRequest("is_integration_started", Map.of()))))
                    .contains("\"started\":false");

            integrationRuntime.start("application/json");
            assertThat(firstText(integrationClient.callTool(new CallToolRequest("is_integration_started", Map.of()))))
                    .contains("\"started\":true");

            integrationClient.callTool(new CallToolRequest("stop_integration", Map.of()));
            assertThat(integrationRuntime.getIntegration().isStarted()).isFalse();

            // 4. Shared Broker state: REST createQueue -> visible via MCP; MCP create_queue -> visible via REST
            managedBrokerRuntime.createQueue("activemq", "from-rest");
            assertThat(firstText(brokerClient.callTool(new CallToolRequest("list_queues", Map.of("brokerType", "activemq")))))
                    .contains("from-rest");

            brokerClient.callTool(new CallToolRequest("create_queue", Map.of(
                    "queueName", "from-mcp",
                    "brokerType", "activemq"
            )));
            assertThat(managedBrokerRuntime.getQueues("activemq", "application/json")).contains("from-mcp");
        }
    }

    private static String firstText(CallToolResult result) {
        return ((TextContent) result.content().getFirst()).text();
    }
}
