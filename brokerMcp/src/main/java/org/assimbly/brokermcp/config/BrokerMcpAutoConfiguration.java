package org.assimbly.brokermcp.config;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.assimbly.broker.BrokerManager;
import org.assimbly.brokermcp.prompts.BrokerPrompts;
import org.assimbly.brokermcp.resources.BrokerResources;
import org.assimbly.brokermcp.tools.BrokerLifecycleTools;
import org.assimbly.brokermcp.tools.BrokerMessageTools;
import org.assimbly.brokermcp.tools.QueueTools;
import org.assimbly.brokermcp.tools.TopicTools;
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
 * Spring Boot auto-configuration mounting an isolated Broker MCP endpoint (default {@code /mcp/broker})
 * over Spring MVC Streamable HTTP (or Stateless HTTP) on top of the shared {@link BrokerManager}.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({RouterFunction.class, WebMvcStreamableServerTransportProvider.class})
@ConditionalOnProperty(prefix = "assimbly.mcp.broker", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(BrokerMcpProperties.class)
public class BrokerMcpAutoConfiguration {

    private static final String SERVER_INSTRUCTIONS =
            "Assimbly Broker MCP server for controlling and monitoring ActiveMQ and Artemis message brokers, queues, topics, and messages.";

    @Bean("brokerMcpBrokerManager")
    @ConditionalOnMissingBean(BrokerManager.class)
    public BrokerManager brokerMcpBrokerManager() {
        return new BrokerManager();
    }

    // --- Streamable HTTP transport (default) ---

    @Bean("brokerMcpStreamableTransport")
    @ConditionalOnProperty(prefix = "assimbly.mcp.broker", name = "protocol", havingValue = "streamable", matchIfMissing = true)
    public WebMvcStreamableServerTransportProvider brokerMcpStreamableTransport(BrokerMcpProperties properties) {
        return WebMvcStreamableServerTransportProvider.builder()
                .mcpEndpoint(properties.getEndpoint())
                .keepAliveInterval(properties.getKeepAliveInterval())
                .build();
    }

    @Bean(name = "brokerMcpSyncServer", destroyMethod = "closeGracefully")
    @ConditionalOnProperty(prefix = "assimbly.mcp.broker", name = "protocol", havingValue = "streamable", matchIfMissing = true)
    public McpSyncServer brokerMcpSyncServer(
            WebMvcStreamableServerTransportProvider brokerMcpStreamableTransport,
            BrokerManager brokerManager,
            BrokerMcpProperties properties
    ) {
        List<McpServerFeatures.SyncToolSpecification> tools = SyncMcpAnnotationProviders
                .toolSpecifications(toolBeans(brokerManager, properties))
                .stream()
                .filter(spec -> allowedTool(spec.tool(), properties.isReadOnly()))
                .toList();
        List<Object> resources = resourceBeans(brokerManager, properties);
        List<Object> prompts = promptBeans(properties);

        return McpServer.sync(brokerMcpStreamableTransport)
                .serverInfo(properties.getServerName(), properties.getServerVersion())
                .instructions(SERVER_INSTRUCTIONS)
                .capabilities(capabilities())
                .tools(tools)
                .resources(SyncMcpAnnotationProviders.resourceSpecifications(resources))
                .resourceTemplates(SyncMcpAnnotationProviders.resourceTemplateSpecifications(resources))
                .prompts(SyncMcpAnnotationProviders.promptSpecifications(prompts))
                .build();
    }

    @Bean("brokerMcpRouterFunction")
    @ConditionalOnProperty(prefix = "assimbly.mcp.broker", name = "protocol", havingValue = "streamable", matchIfMissing = true)
    public RouterFunction<ServerResponse> brokerMcpRouterFunction(
            WebMvcStreamableServerTransportProvider brokerMcpStreamableTransport
    ) {
        return brokerMcpStreamableTransport.getRouterFunction();
    }

    // --- Stateless HTTP transport (optional, for multi-replica deployments without sticky sessions) ---

    @Bean("brokerMcpStatelessTransport")
    @ConditionalOnProperty(prefix = "assimbly.mcp.broker", name = "protocol", havingValue = "stateless")
    public WebMvcStatelessServerTransport brokerMcpStatelessTransport(BrokerMcpProperties properties) {
        return WebMvcStatelessServerTransport.builder()
                .messageEndpoint(properties.getEndpoint())
                .build();
    }

    @Bean(name = "brokerMcpStatelessSyncServer", destroyMethod = "closeGracefully")
    @ConditionalOnProperty(prefix = "assimbly.mcp.broker", name = "protocol", havingValue = "stateless")
    public McpStatelessSyncServer brokerMcpStatelessSyncServer(
            WebMvcStatelessServerTransport brokerMcpStatelessTransport,
            BrokerManager brokerManager,
            BrokerMcpProperties properties
    ) {
        List<McpStatelessServerFeatures.SyncToolSpecification> tools = SyncMcpAnnotationProviders
                .statelessToolSpecifications(toolBeans(brokerManager, properties))
                .stream()
                .filter(spec -> allowedTool(spec.tool(), properties.isReadOnly()))
                .toList();
        List<Object> resources = resourceBeans(brokerManager, properties);
        List<Object> prompts = promptBeans(properties);

        return McpServer.sync(brokerMcpStatelessTransport)
                .serverInfo(properties.getServerName(), properties.getServerVersion())
                .instructions(SERVER_INSTRUCTIONS)
                .capabilities(capabilities())
                .tools(tools)
                .resources(SyncMcpAnnotationProviders.statelessResourceSpecifications(resources))
                .resourceTemplates(SyncMcpAnnotationProviders.statelessResourceTemplateSpecifications(resources))
                .prompts(SyncMcpAnnotationProviders.statelessPromptSpecifications(prompts))
                .build();
    }

    @Bean("brokerMcpStatelessRouterFunction")
    @ConditionalOnProperty(prefix = "assimbly.mcp.broker", name = "protocol", havingValue = "stateless")
    public RouterFunction<ServerResponse> brokerMcpStatelessRouterFunction(
            WebMvcStatelessServerTransport brokerMcpStatelessTransport
    ) {
        return brokerMcpStatelessTransport.getRouterFunction();
    }

    private static List<Object> toolBeans(BrokerManager brokerManager, BrokerMcpProperties properties) {
        return List.of(
                new BrokerLifecycleTools(brokerManager, properties),
                new QueueTools(brokerManager, properties),
                new TopicTools(brokerManager, properties),
                new BrokerMessageTools(brokerManager, properties)
        );
    }

    private static List<Object> resourceBeans(BrokerManager brokerManager, BrokerMcpProperties properties) {
        return List.of(new BrokerResources(brokerManager, properties));
    }

    private static List<Object> promptBeans(BrokerMcpProperties properties) {
        return List.of(new BrokerPrompts(properties));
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
