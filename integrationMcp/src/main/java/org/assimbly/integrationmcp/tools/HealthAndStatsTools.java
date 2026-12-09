package org.assimbly.integrationmcp.tools;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.assimbly.integration.Integration;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;

import java.util.Map;

import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.JSON;
import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.execute;

/**
 * MCP tools for inspecting health checks, statistics, exchanges, transactions, and metrics.
 */
public class HealthAndStatsTools {

    private final Integration integration;

    public HealthAndStatsTools(Integration integration) {
        this.integration = integration;
    }

    @McpTool(
            name = "get_health",
            description = "Get health check status for all flows or a comma-separated subset of flowIds as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getHealth(
            @McpToolParam(description = "Optional comma-separated list of flowIds. Omit to inspect all flows.", required = false)
            String flowIds,
            @McpToolParam(description = "Health check type: 'route' (default), 'consumer', or 'producer'.", required = false)
            String type
    ) {
        String healthType = (type == null || type.isBlank()) ? "route" : type.strip();
        return execute("get_health", () -> (flowIds == null || flowIds.isBlank())
                ? integration.getHealth(healthType, JSON)
                : integration.getHealthByFlowIds(flowIds.strip(), healthType, JSON));
    }

    @McpTool(
            name = "get_flow_health",
            description = "Get detailed health check status for a specific flow as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowHealth(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId,
            @McpToolParam(description = "Health check type: 'route' (default), 'consumer', or 'producer'.", required = false)
            String type,
            @McpToolParam(description = "Include error details when unhealthy. Defaults to true.", required = false)
            Boolean includeError,
            @McpToolParam(description = "Include per-step health entries. Defaults to false.", required = false)
            Boolean includeSteps,
            @McpToolParam(description = "Include extended health check details. Defaults to false.", required = false)
            Boolean includeDetails
    ) {
        String healthType = (type == null || type.isBlank()) ? "route" : type.strip();
        boolean err = includeError == null || includeError;
        boolean steps = Boolean.TRUE.equals(includeSteps);
        boolean details = Boolean.TRUE.equals(includeDetails);
        return execute("get_flow_health", () -> integration.getFlowHealth(flowId, healthType, err, steps, details, JSON));
    }

    @McpTool(
            name = "get_step_health",
            description = "Get detailed health check status for a specific step inside a flow as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getStepHealth(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId,
            @McpToolParam(description = "Id of the step within the flow.", required = true)
            String stepId,
            @McpToolParam(description = "Health check type: 'route' (default), 'consumer', or 'producer'.", required = false)
            String type,
            @McpToolParam(description = "Include error details when unhealthy. Defaults to true.", required = false)
            Boolean includeError,
            @McpToolParam(description = "Include extended health check details. Defaults to false.", required = false)
            Boolean includeDetails
    ) {
        String healthType = (type == null || type.isBlank()) ? "route" : type.strip();
        boolean err = includeError == null || includeError;
        boolean details = Boolean.TRUE.equals(includeDetails);
        return execute("get_step_health", () -> integration.getFlowStepHealth(flowId, stepId, healthType, err, details, JSON));
    }

    @McpTool(
            name = "get_integration_stats",
            description = "Get overall statistics for the integration runtime as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getIntegrationStats() {
        return execute("get_integration_stats", () -> integration.getStats(JSON));
    }

    @McpTool(
            name = "get_flows_stats",
            description = "Get statistics for all flows (or a comma-separated subset of flowIds) as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowsStats(
            @McpToolParam(description = "Optional comma-separated list of flowIds. Omit to return stats for all flows.", required = false)
            String flowIds,
            @McpToolParam(description = "When true, include status, uptime, and timings instead of counts only. Defaults to true.", required = false)
            Boolean fullStats,
            @McpToolParam(description = "Optional filter string used when flowIds is specified.", required = false)
            String filter
    ) {
        boolean full = fullStats == null || fullStats;
        return execute("get_flows_stats", () -> (flowIds == null || flowIds.isBlank())
                ? integration.getFlowsStats(full, JSON)
                : integration.getStatsByFlowIds(flowIds.strip(), filter == null ? "" : filter, JSON));
    }

    @McpTool(
            name = "get_flow_stats",
            description = "Get detailed statistics for a single flow as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowStats(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId,
            @McpToolParam(description = "Include full statistics fields. Defaults to false.", required = false)
            Boolean fullStats,
            @McpToolParam(description = "Include flow metadata. Defaults to false.", required = false)
            Boolean includeMetaData,
            @McpToolParam(description = "Include per-step statistics. Defaults to false.", required = false)
            Boolean includeSteps,
            @McpToolParam(description = "Optional filter string.", required = false)
            String filter
    ) {
        return execute("get_flow_stats", () -> integration.getFlowStats(
                flowId,
                Boolean.TRUE.equals(fullStats),
                Boolean.TRUE.equals(includeMetaData),
                Boolean.TRUE.equals(includeSteps),
                filter == null ? "" : filter
        ));
    }

    @McpTool(
            name = "get_step_stats",
            description = "Get statistics for a specific step inside a flow as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getStepStats(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId,
            @McpToolParam(description = "Id of the step within the flow.", required = true)
            String stepId,
            @McpToolParam(description = "Include full statistics fields. Defaults to false.", required = false)
            Boolean fullStats
    ) {
        return execute("get_step_stats", () -> integration.getFlowStepStats(flowId, stepId, Boolean.TRUE.equals(fullStats)));
    }

    @McpTool(
            name = "get_flow_exchanges",
            description = "Get exchange counts (total, completed, failed, pending) for a flow, counting each message once per step.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowExchanges(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId,
            @McpToolParam(description = "Include per-step exchange breakdown. Defaults to false.", required = false)
            Boolean includeSteps
    ) {
        return execute("get_flow_exchanges", () -> integration.getFlowExchanges(flowId, Boolean.TRUE.equals(includeSteps), JSON));
    }

    @McpTool(
            name = "get_flow_transactions",
            description = "Get transaction counts (total, completed, failed, pending) for a flow, counting each message once across the flow.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowTransactions(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId
    ) {
        return execute("get_flow_transactions", () -> integration.getFlowTransactions(flowId, JSON));
    }

    @McpTool(
            name = "get_metrics",
            description = "Get current or historical metrics for the integration runtime as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getMetrics(
            @McpToolParam(description = "When true, return historical metrics instead of current snapshot. Defaults to false.", required = false)
            Boolean history
    ) {
        return execute("get_metrics", () -> Boolean.TRUE.equals(history)
                ? integration.getHistoryMetrics(JSON)
                : integration.getMetrics(JSON));
    }

    @McpTool(
            name = "reset_stats",
            description = "Reset statistics counters across ALL flows in the integration runtime.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult resetStats() {
        return execute("reset_stats", () -> {
            integration.resetStats();
            return Map.of("status", "success");
        });
    }

    @McpTool(
            name = "reset_flow_stats",
            description = "Reset statistics counters for a single flow.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult resetFlowStats(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId
    ) {
        return execute("reset_flow_stats", () -> {
            integration.resetFlowStats(flowId);
            return Map.of("flowId", flowId, "status", "success");
        });
    }
}
