package org.assimbly.brokermcp.tools;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.assimbly.broker.BrokerManager;
import org.assimbly.brokermcp.config.BrokerMcpProperties;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;

import static org.assimbly.brokermcp.tools.BrokerToolSupport.JSON;
import static org.assimbly.brokermcp.tools.BrokerToolSupport.execute;
import static org.assimbly.brokermcp.tools.BrokerToolSupport.resolveBrokerType;

/**
 * MCP tools for controlling and inspecting Assimbly ActiveMQ / Artemis brokers.
 */
public class BrokerLifecycleTools {

    private final BrokerManager brokerManager;
    private final BrokerMcpProperties properties;

    public BrokerLifecycleTools(BrokerManager brokerManager, BrokerMcpProperties properties) {
        this.brokerManager = brokerManager;
        this.properties = properties;
    }

    @McpTool(
            name = "get_broker_status",
            description = "Get the current lifecycle status (started or stopped) of the broker.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getBrokerStatus(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("get_broker_status", () -> brokerManager.getStatus(type));
    }

    @McpTool(
            name = "get_broker_info",
            description = "Get runtime information about the broker (name, version, uptime, protocol details).",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getBrokerInfo(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("get_broker_info", () -> brokerManager.getInfo(type));
    }

    @McpTool(
            name = "get_broker_stats",
            description = "Get broker statistics (memory, store, connections, message counts) as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getBrokerStats(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("get_broker_stats", () -> brokerManager.getStats(type));
    }

    @McpTool(
            name = "get_broker_connections",
            description = "List all active client connections to the broker as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getBrokerConnections(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("get_broker_connections", () -> brokerManager.getConnections(type, JSON));
    }

    @McpTool(
            name = "get_broker_consumers",
            description = "List all active message consumers connected to the broker as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getBrokerConsumers(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("get_broker_consumers", () -> brokerManager.getConsumers(type, JSON));
    }

    @McpTool(
            name = "get_broker_configuration",
            description = "Get the XML file configuration of the broker.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getBrokerConfiguration(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("get_broker_configuration", () -> brokerManager.getConfiguration(type));
    }

    @McpTool(
            name = "set_broker_configuration",
            description = "Write a new XML configuration file for the broker. Restart the broker to apply changes.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult setBrokerConfiguration(
            @McpToolParam(description = "Broker XML configuration content. Pass empty string to reset to default configuration.", required = true)
            String configuration,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("set_broker_configuration", () -> brokerManager.setConfiguration(type, configuration));
    }

    @McpTool(
            name = "start_broker",
            description = "Start the message broker if it is currently stopped.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult startBroker(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType,
            @McpToolParam(description = "Configuration source: 'file' (default) or 'embedded'.", required = false)
            String brokerConfigurationType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        String configType = brokerConfigurationType == null || brokerConfigurationType.isBlank() ? "file" : brokerConfigurationType.strip();
        return execute("start_broker", () -> brokerManager.start(type, configType));
    }

    @McpTool(
            name = "stop_broker",
            description = "Stop the running message broker. Active clients and integrations using this broker will lose connectivity.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult stopBroker(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("stop_broker", () -> brokerManager.stop(type));
    }

    @McpTool(
            name = "restart_broker",
            description = "Restart the running message broker, temporarily interrupting active connections.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult restartBroker(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType,
            @McpToolParam(description = "Configuration source: 'file' (default) or 'embedded'.", required = false)
            String brokerConfigurationType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        String configType = brokerConfigurationType == null || brokerConfigurationType.isBlank() ? "file" : brokerConfigurationType.strip();
        return execute("restart_broker", () -> brokerManager.restart(type, configType));
    }
}
