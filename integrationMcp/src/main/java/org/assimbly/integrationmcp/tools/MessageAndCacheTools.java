package org.assimbly.integrationmcp.tools;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.assimbly.integration.Integration;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import tools.jackson.core.type.TypeReference;

import java.util.Map;
import java.util.TreeMap;

import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.execute;
import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.mapper;

/**
 * MCP tools for sending test/trigger messages to Camel URIs and managing the installed flows cache.
 */
public class MessageAndCacheTools {

    private final Integration integration;

    public MessageAndCacheTools(Integration integration) {
        this.integration = integration;
    }

    @McpTool(
            name = "send_message",
            description = "Send a fire-and-forget message with optional headers to a Camel URI (for example 'direct:start').",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = true)
    )
    public CallToolResult sendMessage(
            @McpToolParam(description = "Target Camel URI (for example 'direct:start').", required = true)
            String uri,
            @McpToolParam(description = "Message body content.", required = false)
            String body,
            @McpToolParam(description = "Optional JSON object string of message headers.", required = false)
            String headersJson,
            @McpToolParam(description = "Number of times to send the message (default 1).", required = false)
            Integer numberOfTimes
    ) {
        return execute("send_message", () -> {
            if (uri == null || uri.isBlank()) {
                throw new IllegalArgumentException("uri is required");
            }
            int count = numberOfTimes == null ? 1 : numberOfTimes;
            if (count < 1) {
                throw new IllegalArgumentException("numberOfTimes must be 1 or more");
            }
            String payload = body == null ? "" : body;
            TreeMap<String, Object> headers = parseHeaders(headersJson);
            if (headers.isEmpty()) {
                integration.send(uri, payload, count);
            } else {
                integration.sendWithHeaders(uri, payload, headers, count);
            }
            return Map.of("status", "sent", "uri", uri, "numberOfTimes", count);
        });
    }

    @McpTool(
            name = "send_request",
            description = "Send a request-reply message with optional headers to a Camel URI and return the reply payload.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = true)
    )
    public CallToolResult sendRequest(
            @McpToolParam(description = "Target Camel URI (for example 'direct:start').", required = true)
            String uri,
            @McpToolParam(description = "Request body content.", required = false)
            String body,
            @McpToolParam(description = "Optional JSON object string of message headers.", required = false)
            String headersJson
    ) {
        return execute("send_request", () -> {
            if (uri == null || uri.isBlank()) {
                throw new IllegalArgumentException("uri is required");
            }
            String payload = body == null ? "" : body;
            TreeMap<String, Object> headers = parseHeaders(headersJson);
            return headers.isEmpty()
                    ? integration.sendRequest(uri, payload)
                    : integration.sendRequestWithHeaders(uri, payload, headers);
        });
    }

    @McpTool(
            name = "get_installed_flows_cache",
            description = "List installed flows currently tracked in the runtime's flow index cache.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getInstalledFlowsCache() {
        return execute("get_installed_flows_cache", integration::getInstalledFlowsIndex);
    }

    @McpTool(
            name = "invalidate_flow_cache",
            description = "Invalidate the cache entry for a specific flowId.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult invalidateFlowCache(
            @McpToolParam(description = "Id of the flow to evict from cache.", required = true)
            String flowId
    ) {
        return execute("invalidate_flow_cache", () -> {
            integration.deleteCacheEntry(flowId);
            return Map.of("flowId", flowId, "status", "invalidated");
        });
    }

    @McpTool(
            name = "invalidate_all_cache",
            description = "Clear all entries from the runtime's installed flows cache.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult invalidateAllCache() {
        return execute("invalidate_all_cache", () -> {
            integration.clearAllCache();
            return Map.of("status", "all_cache_invalidated");
        });
    }

    private static TreeMap<String, Object> parseHeaders(String headersJson) {
        if (headersJson == null || headersJson.isBlank()) {
            return new TreeMap<>();
        }
        TreeMap<String, Object> parsed = mapper().readValue(headersJson, new TypeReference<>() {});
        return parsed == null ? new TreeMap<>() : parsed;
    }
}
