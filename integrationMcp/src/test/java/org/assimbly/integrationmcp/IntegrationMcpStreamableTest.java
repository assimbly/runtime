package org.assimbly.integrationmcp;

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
import org.assimbly.integration.Integration;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = IntegrationMcpStreamableTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "assimbly.mcp.integration.enabled=true",
                "assimbly.mcp.integration.endpoint=/mcp/integration",
                "assimbly.mcp.integration.max-entries-limit=250"
        }
)
class IntegrationMcpStreamableTest {

    static final AtomicReference<String> LAST_INSTALL_MEDIA_TYPE = new AtomicReference<>();
    static final AtomicInteger LAST_ERROR_LIMIT = new AtomicInteger();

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
                    (proxy, method, args) -> switch (method.getName()) {
                        case "isStarted" -> true;
                        case "info" -> "{\"state\":\"started\",\"flows\":2}";
                        case "getListOfFlowsDetails" -> "[{\"id\":\"flow-1\",\"status\":\"started\"}]";
                        case "getListOfFlows" -> "[{\"id\":\"flow-1\"}]";
                        case "countFlows" -> 2;
                        case "countSteps" -> "6";
                        case "getFlowInfo" -> "{\"id\":\"" + args[0] + "\",\"status\":\"started\"}";
                        case "getFlowStatus" -> "started";
                        case "isFlowStarted" -> true;
                        case "getCamelRouteConfiguration" -> "{\"route\":{\"id\":\"" + args[0] + "\"}}";
                        case "getCatalogSummary" -> "{\"components\":42}";
                        case "getErrors" -> {
                            LAST_ERROR_LIMIT.set((Integer) args[0]);
                            yield "[]";
                        }
                        case "installFlow" -> {
                            LAST_INSTALL_MEDIA_TYPE.set((String) args[2]);
                            yield "{\"flow\":{\"id\":\"" + args[0] + "\",\"status\":\"success\"}}";
                        }
                        case "validateFlow" -> "{\"valid\":true,\"uri\":\"" + args[0] + "\"}";
                        case "validateCron" -> null;
                        case "sendRequest" -> "reply:" + args[0] + ":" + args[1];
                        case "getFlowHealth" -> {
                            if ("missing".equals(args[0])) {
                                throw new IllegalArgumentException("Flow missing not found");
                            }
                            yield "{\"flowId\":\"" + args[0] + "\",\"health\":\"UP\"}";
                        }
                        case "toString" -> "StubIntegration";
                        default -> "ok:" + method.getName();
                    }
            );
        }
    }

    @Test
    void streamableEndpointSupportsToolsResourcesAndPrompts() {
        var transport = HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                .endpoint("/mcp/integration")
                .build();

        try (McpSyncClient client = McpClient.sync(transport).build()) {
            InitializeResult init = client.initialize();
            assertThat(init.serverInfo().name()).isEqualTo("assimbly-integration-mcp");

            ListToolsResult toolsResult = client.listTools();
            List<String> toolNames = toolsResult.tools().stream().map(Tool::name).toList();
            assertThat(toolNames).contains(
                    "get_integration_info", "is_integration_started", "list_flows", "start_integration", "stop_integration",
                    "install_flow", "uninstall_flow", "start_flow", "stop_flow", "get_flow_info", "get_flow_route",
                    "get_health", "get_flow_health", "get_flow_stats", "get_flow_exchanges", "get_flow_transactions",
                    "get_catalog_summary", "list_components", "validate_uri", "validate_cron",
                    "send_message", "send_request", "invalidate_all_cache"
            );

            // Verify javac -parameters preserved real parameter names
            Tool installTool = toolsResult.tools().stream()
                    .filter(t -> t.name().equals("install_flow"))
                    .findFirst().orElseThrow();
            assertThat(installTool.inputSchema().toString()).contains("flowId").contains("configuration").doesNotContain("arg0");

            Tool stopIntegration = toolsResult.tools().stream()
                    .filter(t -> t.name().equals("stop_integration"))
                    .findFirst().orElseThrow();
            assertThat(stopIntegration.annotations().destructiveHint()).isTrue();
            assertThat(stopIntegration.annotations().readOnlyHint()).isFalse();

            // Read-only calls
            CallToolResult info = client.callTool(new CallToolRequest("get_integration_info", Map.of()));
            assertThat(info.isError()).isFalse();
            assertThat(firstText(info)).contains("\"state\":\"started\"");

            CallToolResult cronValid = client.callTool(new CallToolRequest("validate_cron", Map.of("expression", "0 * * * * ?")));
            assertThat(cronValid.isError()).isFalse();
            assertThat(firstText(cronValid)).contains("\"valid\":true");

            // Clamped max entries
            CallToolResult errors = client.callTool(new CallToolRequest("get_integration_errors", Map.of("maxNumberOfEntries", 9999)));
            assertThat(errors.isError()).isFalse();
            assertThat(LAST_ERROR_LIMIT.get()).isEqualTo(250);

            // Auto-detected XML mediaType on install_flow
            CallToolResult installed = client.callTool(new CallToolRequest("install_flow", Map.of(
                    "flowId", "flow-1",
                    "configuration", "<flow><name>demo</name></flow>"
            )));
            assertThat(installed.isError()).isFalse();
            assertThat(LAST_INSTALL_MEDIA_TYPE.get()).isEqualTo("application/xml");

            // Request-reply message tool
            CallToolResult reply = client.callTool(new CallToolRequest("send_request", Map.of(
                    "uri", "direct:demo",
                    "body", "ping"
            )));
            assertThat(reply.isError()).isFalse();
            assertThat(firstText(reply)).isEqualTo("reply:direct:demo:ping");

            // Structured error response
            CallToolResult missing = client.callTool(new CallToolRequest("get_flow_health", Map.of("flowId", "missing")));
            assertThat(missing.isError()).isTrue();
            assertThat(firstText(missing)).contains("Flow missing not found");

            // Resources & URI templates
            ListResourcesResult resources = client.listResources();
            assertThat(resources.resources()).extracting(r -> r.uri())
                    .contains("integration://info", "integration://flows", "integration://catalog/summary");

            ReadResourceResult infoRes = client.readResource(new ReadResourceRequest("integration://info"));
            assertThat(((TextResourceContents) infoRes.contents().getFirst()).text()).contains("\"state\":\"started\"");

            ListResourceTemplatesResult templates = client.listResourceTemplates();
            assertThat(templates.resourceTemplates()).extracting(t -> t.uriTemplate())
                    .contains("integration://flows/{flowId}/info", "integration://flows/{flowId}/route");

            ReadResourceResult routeRes = client.readResource(new ReadResourceRequest("integration://flows/flow-1/route"));
            assertThat(((TextResourceContents) routeRes.contents().getFirst()).text()).contains("\"id\":\"flow-1\"");

            // Prompts
            ListPromptsResult prompts = client.listPrompts();
            assertThat(prompts.prompts()).extracting(p -> p.name())
                    .contains("diagnose_flow", "design_and_validate_flow");

            GetPromptResult prompt = client.getPrompt(new GetPromptRequest("diagnose_flow", Map.of("flowId", "flow-1")));
            assertThat(((TextContent) prompt.messages().getFirst().content()).text()).contains("flow-1");
        }
    }

    private static String firstText(CallToolResult result) {
        return ((TextContent) result.content().getFirst()).text();
    }
}
