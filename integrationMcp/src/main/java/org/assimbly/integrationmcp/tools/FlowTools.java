package org.assimbly.integrationmcp.tools;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.assimbly.integration.Integration;
import org.assimbly.integrationmcp.config.IntegrationMcpProperties;
import org.assimbly.util.helper.ConfigurationMasker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;

import java.util.Map;

import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.JSON;
import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.clampEntries;
import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.execute;
import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.resolveContentMediaType;
import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.resolveTimeout;

/**
 * MCP tools for installing, configuring, starting, stopping, and inspecting integration flows.
 */
public class FlowTools {

    private static final Logger log = LoggerFactory.getLogger(FlowTools.class);

    private final Integration integration;
    private final IntegrationMcpProperties properties;

    public FlowTools(Integration integration, IntegrationMcpProperties properties) {
        this.integration = integration;
        this.properties = properties;
    }

    // --- Read-only inspection ---

    @McpTool(
            name = "get_flow_info",
            description = "Get summary information about a flow (id, name, version, environment, status, uptime, last error) as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowInfo(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId
    ) {
        return execute("get_flow_info", () -> integration.getFlowInfo(flowId, JSON));
    }

    @McpTool(
            name = "get_flow_status",
            description = "Get the lifecycle status (started, stopped, suspended) of a flow.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowStatus(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId
    ) {
        return execute("get_flow_status", () -> Map.of(
                "flowId", flowId,
                "status", integration.getFlowStatus(flowId),
                "started", integration.isFlowStarted(flowId)
        ));
    }

    @McpTool(
            name = "get_flow_uptime",
            description = "Get the uptime of a running flow in human-readable form.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowUptime(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId
    ) {
        return execute("get_flow_uptime", () -> integration.getFlowUptime(flowId));
    }

    @McpTool(
            name = "has_flow",
            description = "Check whether a flow with the given id is currently configured in the integration runtime.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult hasFlow(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId
    ) {
        return execute("has_flow", () -> Map.of("flowId", flowId, "configured", integration.hasFlow(flowId)));
    }

    @McpTool(
            name = "get_flow_route",
            description = "Get the generated Apache Camel route definition of a flow (JSON by default, or XML).",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowRoute(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId,
            @McpToolParam(description = "Output format: 'application/json' (default) or 'application/xml'.", required = false)
            String mediaType
    ) {
        String format = (mediaType == null || mediaType.isBlank()) ? JSON : mediaType.strip();
        return execute("get_flow_route", () -> integration.getCamelRouteConfiguration(flowId, format));
    }

    @McpTool(
            name = "get_flow_errors",
            description = "List recent errors recorded for a flow, along with the flow's last error.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowErrors(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId,
            @McpToolParam(description = "Maximum number of error entries to return (default 100, capped by server limit).", required = false)
            Integer maxNumberOfEntries
    ) {
        int limit = clampEntries(maxNumberOfEntries, properties);
        return execute("get_flow_errors", () -> integration.getFlowErrors(flowId, limit, JSON));
    }

    @McpTool(
            name = "get_step_errors",
            description = "List recent errors recorded for a specific step within a flow as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getStepErrors(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId,
            @McpToolParam(description = "Id of the step within the flow.", required = true)
            String stepId,
            @McpToolParam(description = "Maximum number of error entries to return (default 100, capped by server limit).", required = false)
            Integer maxNumberOfEntries
    ) {
        int limit = clampEntries(maxNumberOfEntries, properties);
        return execute("get_step_errors", () -> integration.getStepErrors(flowId, stepId, limit, JSON));
    }

    @McpTool(
            name = "get_flow_alerts",
            description = "Get the failure alerts log and alert count for a flow.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowAlerts(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId
    ) {
        return execute("get_flow_alerts", () -> Map.of(
                "flowId", flowId,
                "count", integration.getFlowAlertsCount(flowId),
                "alerts", integration.getFlowAlertsLog(flowId)
        ));
    }

    @McpTool(
            name = "get_flow_events",
            description = "Get recent lifecycle and failure events for a flow.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getFlowEvents(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId,
            @McpToolParam(description = "Maximum number of events to return (default 100, capped by server limit).", required = false)
            Integer maxNumberOfEntries
    ) {
        int limit = clampEntries(maxNumberOfEntries, properties);
        return execute("get_flow_events", () -> integration.getFlowEventsLog(flowId, limit));
    }

    // --- Mutating lifecycle & configuration ---

    @McpTool(
            name = "install_flow",
            description = "Configure and start an integration flow from a DIL (JSON or XML) configuration.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult installFlow(
            @McpToolParam(description = "Id of the flow to install.", required = true)
            String flowId,
            @McpToolParam(description = "Flow DIL configuration as JSON or XML.", required = true)
            String configuration,
            @McpToolParam(description = "Media type of configuration: 'application/json' or 'application/xml'. Auto-detected if omitted.", required = false)
            String mediaType,
            @McpToolParam(description = "Timeout in milliseconds (default 3000).", required = false)
            Long timeoutMs
    ) {
        String contentType = resolveContentMediaType(mediaType, configuration);
        long timeout = resolveTimeout(timeoutMs, properties);
        log.info("MCP install_flow flowId={}. Configuration:\n{}", flowId, ConfigurationMasker.mask(configuration));
        return execute("install_flow", () -> integration.installFlow(flowId, timeout, contentType, configuration));
    }

    @McpTool(
            name = "uninstall_flow",
            description = "Stop and uninstall a running flow from the integration runtime.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult uninstallFlow(
            @McpToolParam(description = "Id of the flow to uninstall.", required = true)
            String flowId,
            @McpToolParam(description = "Timeout in milliseconds (default 3000).", required = false)
            Long timeoutMs
    ) {
        long timeout = resolveTimeout(timeoutMs, properties);
        return execute("uninstall_flow", () -> integration.uninstallFlow(flowId, timeout));
    }

    @McpTool(
            name = "test_flow",
            description = "Install and test a DIL flow configuration without permanently deploying it.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult testFlow(
            @McpToolParam(description = "Id of the flow to test.", required = true)
            String flowId,
            @McpToolParam(description = "Flow DIL configuration as JSON or XML.", required = true)
            String configuration,
            @McpToolParam(description = "Media type of configuration: 'application/json' or 'application/xml'. Auto-detected if omitted.", required = false)
            String mediaType,
            @McpToolParam(description = "Timeout in milliseconds (default 3000).", required = false)
            Long timeoutMs
    ) {
        String contentType = resolveContentMediaType(mediaType, configuration);
        long timeout = resolveTimeout(timeoutMs, properties);
        log.info("MCP test_flow flowId={}. Configuration:\n{}", flowId, ConfigurationMasker.mask(configuration));
        return execute("test_flow", () -> integration.testFlow(flowId, timeout, contentType, configuration));
    }

    @McpTool(
            name = "set_flow_configuration",
            description = "Set or update the DIL configuration of a flow without starting it.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult setFlowConfiguration(
            @McpToolParam(description = "Id of the flow.", required = true)
            String flowId,
            @McpToolParam(description = "Flow DIL configuration as JSON, XML, or YAML.", required = true)
            String configuration,
            @McpToolParam(description = "Media type of configuration: 'application/json' or 'application/xml'. Auto-detected if omitted.", required = false)
            String mediaType
    ) {
        String contentType = resolveContentMediaType(mediaType, configuration);
        log.info("MCP set_flow_configuration flowId={}. Configuration:\n{}", flowId, ConfigurationMasker.mask(configuration));
        return execute("set_flow_configuration", () -> {
            integration.setFlowConfiguration(flowId, contentType, configuration);
            return Map.of("flowId", flowId, "status", "configured");
        });
    }

    @McpTool(
            name = "remove_flow",
            description = "Remove a flow definition from the integration runtime.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult removeFlow(
            @McpToolParam(description = "Id of the flow to remove.", required = true)
            String flowId
    ) {
        return execute("remove_flow", () -> Map.of("flowId", flowId, "removed", integration.removeFlow(flowId)));
    }

    @McpTool(
            name = "start_flow",
            description = "Start a configured flow.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult startFlow(
            @McpToolParam(description = "Id of the flow to start.", required = true)
            String flowId,
            @McpToolParam(description = "Timeout in milliseconds (default 3000).", required = false)
            Long timeoutMs
    ) {
        long timeout = resolveTimeout(timeoutMs, properties);
        return execute("start_flow", () -> integration.startFlow(flowId, timeout));
    }

    @McpTool(
            name = "stop_flow",
            description = "Stop a running flow.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult stopFlow(
            @McpToolParam(description = "Id of the flow to stop.", required = true)
            String flowId,
            @McpToolParam(description = "Timeout in milliseconds (default 3000).", required = false)
            Long timeoutMs
    ) {
        long timeout = resolveTimeout(timeoutMs, properties);
        return execute("stop_flow", () -> integration.stopFlow(flowId, timeout));
    }

    @McpTool(
            name = "restart_flow",
            description = "Restart a flow.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false, openWorldHint = false)
    )
    public CallToolResult restartFlow(
            @McpToolParam(description = "Id of the flow to restart.", required = true)
            String flowId,
            @McpToolParam(description = "Timeout in milliseconds (default 3000).", required = false)
            Long timeoutMs
    ) {
        long timeout = resolveTimeout(timeoutMs, properties);
        return execute("restart_flow", () -> integration.restartFlow(flowId, timeout));
    }

    @McpTool(
            name = "pause_flow",
            description = "Pause (suspend) a running flow without removing it.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult pauseFlow(
            @McpToolParam(description = "Id of the flow to pause.", required = true)
            String flowId
    ) {
        return execute("pause_flow", () -> integration.pauseFlow(flowId));
    }

    @McpTool(
            name = "resume_flow",
            description = "Resume a paused flow.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult resumeFlow(
            @McpToolParam(description = "Id of the flow to resume.", required = true)
            String flowId
    ) {
        return execute("resume_flow", () -> integration.resumeFlow(flowId));
    }
}
