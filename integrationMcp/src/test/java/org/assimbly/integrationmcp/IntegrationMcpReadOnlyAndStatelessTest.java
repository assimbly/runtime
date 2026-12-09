package org.assimbly.integrationmcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.assimbly.integration.Integration;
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
        classes = IntegrationMcpReadOnlyAndStatelessTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "assimbly.mcp.integration.enabled=true",
                "assimbly.mcp.integration.protocol=stateless",
                "assimbly.mcp.integration.read-only=true",
                "assimbly.mcp.integration.endpoint=/mcp/integration"
        }
)
class IntegrationMcpReadOnlyAndStatelessTest {

    @LocalServerPort
    private int port;

    @SpringBootApplication
    static class TestApp {

        @Bean
        @Primary
        Integration testIntegration() {
            return (Integration) Proxy.newProxyInstance(
                    Integration.class.getClassLoader(),
                    new Class<?>[]{Integration.class},
                    (proxy, method, args) -> "isStarted".equals(method.getName()) ? true : "ok"
            );
        }
    }

    @Test
    void statelessReadOnlyModeExposesOnlyReadOnlyAndValidationTools() {
        var transport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                .endpoint("/mcp/integration")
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
                    .contains("get_integration_info", "list_flows", "get_flow_health", "validate_uri", "validate_cron")
                    .doesNotContain("start_integration", "stop_integration", "install_flow", "uninstall_flow", "send_message", "reset_stats", "invalidate_all_cache");

            CallToolResult started = client.callTool(new CallToolRequest("is_integration_started", Map.of()));
            assertThat(started.isError()).isFalse();
            assertThat(((TextContent) started.content().getFirst()).text()).contains("\"started\":true");
        }
    }
}
