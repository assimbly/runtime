package org.assimbly.integrationmcp.prompts;

import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.PromptMessage;
import io.modelcontextprotocol.spec.McpSchema.Role;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.springframework.ai.mcp.annotation.McpArg;
import org.springframework.ai.mcp.annotation.McpPrompt;

import java.util.List;

/**
 * Reusable MCP prompt templates for diagnosing and designing Assimbly integration flows.
 */
public class IntegrationPrompts {

    @McpPrompt(
            name = "diagnose_flow",
            description = "Step-by-step guide for diagnosing an unhealthy, failing, or stalled integration flow."
    )
    public GetPromptResult diagnoseFlow(
            @McpArg(name = "flowId", description = "Id of the flow to diagnose.", required = true)
            String flowId
    ) {
        String instructions = """
                Diagnose Assimbly integration flow '%s' using the following steps:
                1. Call `get_flow_info` and `get_flow_status` for flowId='%s'.
                2. Call `get_flow_health` with `includeError=true`, `includeSteps=true`, and `includeDetails=true`.
                3. Call `get_flow_errors`, `get_flow_alerts`, and `get_flow_events` to collect recent failure details.
                4. Call `get_flow_exchanges` (`includeSteps=true`) and `get_flow_stats` (`includeSteps=true`) to pinpoint which step is failing or accumulating pending exchanges.
                5. If configuration inspection is needed, call `get_flow_route` and summarize findings with concrete remediation steps before making any changes.
                """.formatted(flowId, flowId);

        return new GetPromptResult(
                "Diagnose integration flow " + flowId,
                List.of(new PromptMessage(Role.USER, new TextContent(instructions)))
        );
    }

    @McpPrompt(
            name = "design_and_validate_flow",
            description = "Workflow guide for designing a new DIL integration flow using the Camel catalog and validating it before deployment."
    )
    public GetPromptResult designAndValidateFlow(
            @McpArg(name = "description", description = "Short description of the desired integration flow.", required = true)
            String description
    ) {
        String instructions = """
                Design and validate a new Assimbly DIL integration flow for: %s

                Follow these steps:
                1. Discover available components and step templates using `list_components`, `list_step_templates`, and `get_component_schema` / `get_step_template`.
                2. Validate every Camel URI with `validate_uri`, every cron schedule with `validate_cron`, and any expressions/scripts/XSLT with `validate_expression`, `validate_script`, or `validate_xslt`.
                3. Dry-run the DIL configuration using `test_flow` before deploying with `install_flow`.
                4. Confirm deployment health via `get_flow_status` and `get_flow_health`.
                """.formatted(description);

        return new GetPromptResult(
                "Design and validate a new integration flow",
                List.of(new PromptMessage(Role.USER, new TextContent(instructions)))
        );
    }
}
