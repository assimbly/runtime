package org.assimbly.brokermcp.tools;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.assimbly.broker.BrokerManager;
import org.assimbly.brokermcp.config.BrokerMcpProperties;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import tools.jackson.core.type.TypeReference;

import java.util.Map;

import static org.assimbly.brokermcp.tools.BrokerToolSupport.JSON;
import static org.assimbly.brokermcp.tools.BrokerToolSupport.execute;
import static org.assimbly.brokermcp.tools.BrokerToolSupport.mapper;
import static org.assimbly.brokermcp.tools.BrokerToolSupport.resolveBrokerType;

/**
 * MCP tools for browsing, counting, sending, moving, and removing messages on the broker.
 */
public class BrokerMessageTools {

    private final BrokerManager brokerManager;
    private final BrokerMcpProperties properties;

    public BrokerMessageTools(BrokerManager brokerManager, BrokerMcpProperties properties) {
        this.brokerManager = brokerManager;
        this.properties = properties;
    }

    @McpTool(
            name = "list_messages",
            description = "List messages on a queue or topic, optionally filtered by a JMS selector expression.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult listMessages(
            @McpToolParam(description = "Name of the queue or topic.", required = true)
            String endpointName,
            @McpToolParam(description = "Optional JMS selector filter (for example \"JMSPriority > 4\").", required = false)
            String filter,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("list_messages", () -> brokerManager.listMessages(type, endpointName, filter, JSON));
    }

    @McpTool(
            name = "count_messages",
            description = "Count the number of messages currently on a queue or topic.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult countMessages(
            @McpToolParam(description = "Name of the queue or topic.", required = true)
            String endpointName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("count_messages", () -> brokerManager.countMessages(type, endpointName));
    }

    @McpTool(
            name = "count_messages_from_list",
            description = "Count total messages across a comma-separated list of queue or topic names.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult countMessagesFromList(
            @McpToolParam(description = "Comma-separated list of queue or topic names.", required = true)
            String endpointNames,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("count_messages_from_list", () -> brokerManager.countMessagesFromList(type, endpointNames));
    }

    @McpTool(
            name = "get_flow_message_counts",
            description = "Get message counts grouped per integration flow across broker queues.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowMessageCounts(
            @McpToolParam(description = "When true, omit queues with zero messages. Defaults to false.", required = false)
            Boolean excludeEmptyQueues,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        boolean excludeEmpty = Boolean.TRUE.equals(excludeEmptyQueues);
        return execute("get_flow_message_counts", () -> brokerManager.getFlowMessageCountsList(type, excludeEmpty));
    }

    @McpTool(
            name = "count_delayed_messages",
            description = "Count the number of delayed/scheduled messages on a queue or topic.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult countDelayedMessages(
            @McpToolParam(description = "Name of the queue or topic.", required = true)
            String endpointName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("count_delayed_messages", () -> brokerManager.countDelayedMessages(type, endpointName));
    }

    @McpTool(
            name = "browse_message",
            description = "Inspect a single message by messageId on a queue or topic without consuming it.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult browseMessage(
            @McpToolParam(description = "Name of the queue or topic.", required = true)
            String endpointName,
            @McpToolParam(description = "JMS message ID to inspect.", required = true)
            String messageId,
            @McpToolParam(description = "When true, return headers only without the message body. Defaults to false.", required = false)
            Boolean excludeBody,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        boolean skipBody = Boolean.TRUE.equals(excludeBody);
        return execute("browse_message", () -> brokerManager.browseMessage(type, endpointName, messageId, JSON, skipBody));
    }

    @McpTool(
            name = "browse_messages",
            description = "Browse messages on a queue or topic with pagination without consuming them. Page size is bounded to protect context size.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult browseMessages(
            @McpToolParam(description = "Name of the queue or topic.", required = true)
            String endpointName,
            @McpToolParam(description = "1-based page number. Defaults to 1.", required = false)
            Integer page,
            @McpToolParam(description = "Number of messages per page (capped at configured maxBrowseMessages, default 20).", required = false)
            Integer numberOfMessages,
            @McpToolParam(description = "When true, return headers only without message bodies. Defaults to false.", required = false)
            Boolean excludeBody,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        int resolvedPage = page == null ? 1 : page;
        int requestedSize = numberOfMessages == null ? properties.getDefaultBrowseMessages() : numberOfMessages;
        int clampedSize = Math.min(requestedSize, properties.getMaxBrowseMessages());
        boolean skipBody = Boolean.TRUE.equals(excludeBody);
        return execute("browse_messages", () -> brokerManager.browseMessages(type, endpointName, resolvedPage, clampedSize, JSON, skipBody));
    }

    @McpTool(
            name = "send_broker_message",
            description = "Send a message with optional headers to a queue or topic on the broker.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult sendBrokerMessage(
            @McpToolParam(description = "Target queue or topic name.", required = true)
            String endpointName,
            @McpToolParam(description = "Message payload body.", required = true)
            String messageBody,
            @McpToolParam(description = "Optional JSON object string of JMS message headers (for example {\"priority\":\"5\"}).", required = false)
            String messageHeadersJson,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("send_broker_message", () -> {
            Map<String, Object> headers = parseHeaders(messageHeadersJson);
            return brokerManager.sendMessage(type, endpointName, headers, messageBody);
        });
    }

    @McpTool(
            name = "move_message",
            description = "Move a single message by messageId from one queue to another queue.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult moveMessage(
            @McpToolParam(description = "Source queue name.", required = true)
            String sourceQueueName,
            @McpToolParam(description = "Target queue name.", required = true)
            String targetQueueName,
            @McpToolParam(description = "JMS message ID to move.", required = true)
            String messageId,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("move_message", () -> brokerManager.moveMessage(type, sourceQueueName, targetQueueName, messageId));
    }

    @McpTool(
            name = "move_messages",
            description = "Move all messages from a source queue to a target queue.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult moveMessages(
            @McpToolParam(description = "Source queue name.", required = true)
            String sourceQueueName,
            @McpToolParam(description = "Target queue name.", required = true)
            String targetQueueName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("move_messages", () -> brokerManager.moveMessages(type, sourceQueueName, targetQueueName));
    }

    @McpTool(
            name = "remove_message",
            description = "Permanently delete a single message by messageId from a queue or topic.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult removeMessage(
            @McpToolParam(description = "Name of the queue or topic.", required = true)
            String endpointName,
            @McpToolParam(description = "JMS message ID to delete.", required = true)
            String messageId,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("remove_message", () -> brokerManager.removeMessage(type, endpointName, messageId));
    }

    @McpTool(
            name = "remove_messages",
            description = "Permanently delete all messages from the specified queue or topic.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult removeMessages(
            @McpToolParam(description = "Name of the queue or topic.", required = true)
            String endpointName,
            @McpToolParam(description = "Broker type: 'activemq' or 'artemis'. Defaults to configured default type.", required = false)
            String brokerType
    ) {
        String type = resolveBrokerType(brokerType, properties);
        return execute("remove_messages", () -> brokerManager.removeMessages(type, endpointName));
    }

    private static Map<String, Object> parseHeaders(String messageHeadersJson) {
        if (messageHeadersJson == null || messageHeadersJson.isBlank()) {
            return Map.of();
        }
        Map<String, Object> parsed = mapper().readValue(messageHeadersJson, new TypeReference<>() {});
        return parsed == null ? Map.of() : parsed;
    }
}
