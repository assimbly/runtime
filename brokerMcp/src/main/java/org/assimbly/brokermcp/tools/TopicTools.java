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
 * MCP tools for inspecting and managing topics on the broker.
 */
public class TopicTools {

    private final BrokerManager brokerManager;
    private final BrokerMcpProperties properties;

    public TopicTools(BrokerManager brokerManager, BrokerMcpProperties properties) {
        this.brokerManager = brokerManager;
        this.properties = properties;
    }

    @McpTool(
            name = "list_topics",
            description = "List all topics on the broker with their details as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult listTopics(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("list_topics", () -> brokerManager.getTopics(type, JSON));
    }

    @McpTool(
            name = "get_topic",
            description = "Get detailed information for a specific topic on the broker as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getTopic(
            @McpToolParam(description = "Name of the topic.", required = true)
            String topicName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("get_topic", () -> brokerManager.getTopic(type, topicName, JSON));
    }

    @McpTool(
            name = "create_topic",
            description = "Create a new topic on the broker.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult createTopic(
            @McpToolParam(description = "Name of the topic to create.", required = true)
            String topicName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("create_topic", () -> brokerManager.createTopic(type, topicName));
    }

    @McpTool(
            name = "delete_topic",
            description = "Permanently delete a topic from the broker.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult deleteTopic(
            @McpToolParam(description = "Name of the topic to delete.", required = true)
            String topicName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("delete_topic", () -> brokerManager.deleteTopic(type, topicName));
    }

    @McpTool(
            name = "clear_topic",
            description = "Remove all messages from the specified topic.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult clearTopic(
            @McpToolParam(description = "Name of the topic to clear.", required = true)
            String topicName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("clear_topic", () -> brokerManager.clearTopic(type, topicName));
    }

    @McpTool(
            name = "clear_all_topics",
            description = "Remove all messages from EVERY topic on the broker. Use with extreme care.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult clearAllTopics(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("clear_all_topics", () -> brokerManager.clearTopics(type));
    }
}
