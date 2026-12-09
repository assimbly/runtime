package org.assimbly.integrationmcp.config;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.assimbly.integration.Integration;
import org.assimbly.integration.impl.CamelIntegration;
import org.assimbly.integrationmcp.prompts.IntegrationPrompts;
import org.assimbly.integrationmcp.resources.IntegrationResources;
import org.assimbly.integrationmcp.tools.CatalogAndValidationTools;
import org.assimbly.integrationmcp.tools.FlowTools;
import org.assimbly.integrationmcp.tools.HealthAndStatsTools;
import org.assimbly.integrationmcp.tools.IntegrationLifecycleTools;
import org.assimbly.integrationmcp.tools.MessageAndCacheTools;
import org.springframework.ai.mcp.annotation.spring.SyncMcpAnnotationProviders;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStreamableServerTransportProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.List;

/**
 * Spring Boot auto-configuration mounting an isolated Integration MCP endpoint (default {@code /mcp/integration})
 * over Spring MVC Streamable HTTP (or Stateless HTTP) on top of the shared {@link Integration} singleton.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({RouterFunction.class, WebMvcStreamableServerTransportProvider.class})
@ConditionalOnProperty(prefix = "assimbly.mcp.integration", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(IntegrationMcpProperties.class)
public class IntegrationMcpAutoConfiguration {

    private static final String SERVER_INSTRUCTIONS =
            "Assimbly Integration MCP server for controlling, inspecting, validating, and diagnosing Apache Camel / DIL integration flows.";

    @Bean("integrationMcpIntegration")
    @ConditionalOnMissingBean(Integration.class)
    public Integration integrationMcpIntegration() throws Exception {
        return new CamelIntegration(true);
    }

    // --- Streamable HTTP transport (default) ---

    @Bean("integrationMcpStreamableTransport")
    @ConditionalOnProperty(prefix = "assimbly.mcp.integration", name = "protocol", havingValue = "streamable", matchIfMissing = true)
    public WebMvcStreamableServerTransportProvider integrationMcpStreamableTransport(IntegrationMcpProperties properties) {
        return WebMvcStreamableServerTransportProvider.builder()
                .mcpEndpoint(properties.getEndpoint())
                .keepAliveInterval(properties.getKeepAliveInterval())
                .build();
    }

    @Bean(name = "integrationMcpSyncServer", destroyMethod = "closeGracefully")
    @ConditionalOnProperty(prefix = "assimbly.mcp.integration", name = "protocol", havingValue = "streamable", matchIfMissing = true)
    public McpSyncServer integrationMcpSyncServer(
            WebMvcStreamableServerTransportProvider integrationMcpStreamableTransport,
            Integration integration,
            IntegrationMcpProperties properties
    ) {
        List<McpServerFeatures.SyncToolSpecification> tools = SyncMcpAnnotationProviders
                .toolSpecifications(toolBeans(integration, properties))
                .stream()
                .filter(spec -> allowedTool(spec.tool(), properties.isReadOnly()))
                .toList();
        List<Object> resources = resourceBeans(integration);
        List<Object> prompts = promptBeans();

        return McpServer.sync(integrationMcpStreamableTransport)
                .serverInfo(properties.getServerName(), properties.getServerVersion())
                .instructions(SERVER_INSTRUCTIONS)
                .capabilities(capabilities())
                .tools(tools)
                .resources(SyncMcpAnnotationProviders.resourceSpecifications(resources))
                .resourceTemplates(SyncMcpAnnotationProviders.resourceTemplateSpecifications(resources))
                .prompts(SyncMcpAnnotationProviders.promptSpecifications(prompts))
                .build();
    }

    @Bean("integrationMcpRouterFunction")
    @ConditionalOnProperty(prefix = "assimbly.mcp.integration", name = "protocol", havingValue = "streamable", matchIfMissing = true)
    public RouterFunction<ServerResponse> integrationMcpRouterFunction(
            WebMvcStreamableServerTransportProvider integrationMcpStreamableTransport
    ) {
        return integrationMcpStreamableTransport.getRouterFunction();
    }

    // --- Stateless HTTP transport (optional, for multi-replica deployments without sticky sessions) ---

    @Bean("integrationMcpStatelessTransport")
    @ConditionalOnProperty(prefix = "assimbly.mcp.integration", name = "protocol", havingValue = "stateless")
    public WebMvcStatelessServerTransport integrationMcpStatelessTransport(IntegrationMcpProperties properties) {
        return WebMvcStatelessServerTransport.builder()
                .messageEndpoint(properties.getEndpoint())
                .build();
    }

    @Bean(name = "integrationMcpStatelessSyncServer", destroyMethod = "closeGracefully")
    @ConditionalOnProperty(prefix = "assimbly.mcp.integration", name = "protocol", havingValue = "stateless")
    public McpStatelessSyncServer integrationMcpStatelessSyncServer(
            WebMvcStatelessServerTransport integrationMcpStatelessTransport,
            Integration integration,
            IntegrationMcpProperties properties
    ) {
        List<McpStatelessServerFeatures.SyncToolSpecification> tools = SyncMcpAnnotationProviders
                .statelessToolSpecifications(toolBeans(integration, properties))
                .stream()
                .filter(spec -> allowedTool(spec.tool(), properties.isReadOnly()))
                .toList();
        List<Object> resources = resourceBeans(integration);
        List<Object> prompts = promptBeans();

        return McpServer.sync(integrationMcpStatelessTransport)
                .serverInfo(properties.getServerName(), properties.getServerVersion())
                .instructions(SERVER_INSTRUCTIONS)
                .capabilities(capabilities())
                .tools(tools)
                .resources(SyncMcpAnnotationProviders.statelessResourceSpecifications(resources))
                .resourceTemplates(SyncMcpAnnotationProviders.statelessResourceTemplateSpecifications(resources))
                .prompts(SyncMcpAnnotationProviders.statelessPromptSpecifications(prompts))
                .build();
    }

    @Bean("integrationMcpStatelessRouterFunction")
    @ConditionalOnProperty(prefix = "assimbly.mcp.integration", name = "protocol", havingValue = "stateless")
    public RouterFunction<ServerResponse> integrationMcpStatelessRouterFunction(
            WebMvcStatelessServerTransport integrationMcpStatelessTransport
    ) {
        return integrationMcpStatelessTransport.getRouterFunction();
    }

    private static List<Object> toolBeans(Integration integration, IntegrationMcpProperties properties) {
        return List.of(
                new IntegrationLifecycleTools(integration, properties),
                new FlowTools(integration, properties),
                new HealthAndStatsTools(integration),
                new CatalogAndValidationTools(integration),
                new MessageAndCacheTools(integration)
        );
    }

    private static List<Object> resourceBeans(Integration integration) {
        return List.of(new IntegrationResources(integration));
    }

    private static List<Object> promptBeans() {
        return List.of(new IntegrationPrompts());
    }

    private static boolean allowedTool(Tool tool, boolean readOnly) {
        return !readOnly || (tool.annotations() != null && Boolean.TRUE.equals(tool.annotations().readOnlyHint()));
    }

    private static ServerCapabilities capabilities() {
        return ServerCapabilities.builder()
                .tools(false)
                .resources(false, false)
                .prompts(false)
                .build();
    }
}
