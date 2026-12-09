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
 * MCP tools for inspecting and managing queues on the broker.
 */
public class QueueTools {

    private final BrokerManager brokerManager;
    private final BrokerMcpProperties properties;

    public QueueTools(BrokerManager brokerManager, BrokerMcpProperties properties) {
        this.brokerManager = brokerManager;
        this.properties = properties;
    }

    @McpTool(
            name = "list_queues",
            description = "List all queues on the broker with their details (message counts, consumers, enqueue/dequeue stats) as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult listQueues(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("list_queues", () -> brokerManager.getQueues(type, JSON));
    }

    @McpTool(
            name = "get_queue",
            description = "Get detailed information for a specific queue on the broker as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getQueue(
            @McpToolParam(description = "Name of the queue.", required = true)
            String queueName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("get_queue", () -> brokerManager.getQueue(type, queueName, JSON));
    }

    @McpTool(
            name = "create_queue",
            description = "Create a new queue on the broker.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult createQueue(
            @McpToolParam(description = "Name of the queue to create.", required = true)
            String queueName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("create_queue", () -> brokerManager.createQueue(type, queueName));
    }

    @McpTool(
            name = "delete_queue",
            description = "Permanently delete a queue and all of its messages from the broker.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult deleteQueue(
            @McpToolParam(description = "Name of the queue to delete.", required = true)
            String queueName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("delete_queue", () -> brokerManager.deleteQueue(type, queueName));
    }

    @McpTool(
            name = "clear_queue",
            description = "Purge (permanently delete) all messages currently in the specified queue.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult clearQueue(
            @McpToolParam(description = "Name of the queue to clear.", required = true)
            String queueName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("clear_queue", () -> brokerManager.clearQueue(type, queueName));
    }

    @McpTool(
            name = "clear_all_queues",
            description = "Purge (permanently delete) all messages across EVERY queue on the broker. Use with extreme care.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult clearAllQueues(
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("clear_all_queues", () -> brokerManager.clearQueues(type));
    }
}
