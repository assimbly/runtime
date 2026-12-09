package org.assimbly.integrationmcp.tools;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.assimbly.integration.Integration;
import org.assimbly.integrationmcp.config.IntegrationMcpProperties;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;

import java.util.Map;

import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.JSON;
import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.clampEntries;
import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.execute;

/**
 * MCP tools for controlling and inspecting the Assimbly Integration container itself.
 */
public class IntegrationLifecycleTools {

    private final Integration integration;
    private final IntegrationMcpProperties properties;

    public IntegrationLifecycleTools(Integration integration, IntegrationMcpProperties properties) {
        this.integration = integration;
        this.properties = properties;
    }

    @McpTool(
            name = "get_integration_info",
            description = "Get overall information about the integration runtime (state, uptime, version, route counts) as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getIntegrationInfo() {
        return execute("get_integration_info", () -> integration.info(JSON));
    }

    @McpTool(
            name = "is_integration_started",
            description = "Check whether the integration runtime is currently started.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult isIntegrationStarted() {
        return execute("is_integration_started", () -> Map.of("started", integration.isStarted()));
    }

    @McpTool(
            name = "list_flows",
            description = "List loaded integration flows, optionally filtered by status and optionally including full flow details.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult listFlows(
            @McpToolParam(description = "Optional status filter: 'started', 'stopped', or 'suspended'.", required = false)
            String statusFilter,
            @McpToolParam(description = "When true, return detailed flow metadata (name, status, uptime, errors). Defaults to true.", required = false)
            Boolean includeDetails
    ) {
        boolean detailed = includeDetails == null || includeDetails;
        String filter = (statusFilter == null || statusFilter.isBlank()) ? null : statusFilter.strip();
        return execute("list_flows", () -> detailed
                ? integration.getListOfFlowsDetails(filter, JSON)
                : integration.getListOfFlows(filter, JSON));
    }

    @McpTool(
            name = "count_flows",
            description = "Count loaded flows and steps, optionally filtered by status.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult countFlows(
            @McpToolParam(description = "Optional status filter: 'started', 'stopped', or 'suspended'.", required = false)
            String statusFilter
    ) {
        String filter = (statusFilter == null || statusFilter.isBlank()) ? null : statusFilter.strip();
        return execute("count_flows", () -> Map.of(
                "flows", integration.countFlows(filter, JSON),
                "steps", integration.countSteps(filter, JSON)
        ));
    }

    @McpTool(
            name = "get_integration_errors",
            description = "List recent errors across all flows in the integration runtime as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getIntegrationErrors(
            @McpToolParam(description = "Maximum number of error entries to return (default 100, capped by server limit).", required = false)
            Integer maxNumberOfEntries
    ) {
        int limit = clampEntries(maxNumberOfEntries, properties);
        return execute("get_integration_errors", () -> integration.getErrors(limit, JSON));
    }

    @McpTool(
            name = "get_integration_alerts_count",
            description = "Get today's failure alert counts per flow across the integration runtime as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getIntegrationAlertsCount() {
        return execute("get_integration_alerts_count", integration::getIntegrationAlertsCount);
    }

    @McpTool(
            name = "get_threads",
            description = "Inspect active runtime JVM threads, optionally filtered by thread name and limited to top CPU entries.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getThreads(
            @McpToolParam(description = "Optional substring filter matched against thread names (for example 'camel').", required = false)
            String filter,
            @McpToolParam(description = "Optional limit returning only the top N threads by CPU time.", required = false)
            Integer topEntries
    ) {
        String resolvedFilter = filter == null ? "" : filter;
        int resolvedTop = topEntries == null || topEntries < 0 ? 0 : topEntries;
        return execute("get_threads", () -> integration.getThreads(JSON, resolvedFilter, resolvedTop));
    }

    @McpTool(
            name = "start_integration",
            description = "Start the integration runtime container if it is not already started.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult startIntegration() {
        return execute("start_integration", () -> {
            if (integration.isStarted()) {
                return Map.of("status", "already_started");
            }
            integration.start();
            return Map.of("status", "started");
        });
    }

    @McpTool(
            name = "stop_integration",
            description = "Stop the entire integration runtime container and all running flows. Use with extreme care.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult stopIntegration() {
        return execute("stop_integration", () -> {
            integration.stop();
            return Map.of("status", "stopped");
        });
    }
}
