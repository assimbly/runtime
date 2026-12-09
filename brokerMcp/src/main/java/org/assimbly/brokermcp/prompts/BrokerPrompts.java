package org.assimbly.brokermcp.prompts;

import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.PromptMessage;
import io.modelcontextprotocol.spec.McpSchema.Role;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.assimbly.brokermcp.config.BrokerMcpProperties;
import org.springframework.ai.mcp.annotation.McpArg;
import org.springframework.ai.mcp.annotation.McpPrompt;

import java.util.List;

/**
 * Reusable MCP prompt templates for diagnosing Assimbly broker issues.
 */
public class BrokerPrompts {

    private final BrokerMcpProperties properties;

    public BrokerPrompts(BrokerMcpProperties properties) {
        this.properties = properties;
    }

    @McpPrompt(
            name = "diagnose_broker_backlog",
            description = "Step-by-step investigation guide for diagnosing message backlogs, stalled consumers, or dead-letter queues on the broker."
    )
    public GetPromptResult diagnoseBrokerBacklog(
            @McpArg(name = "brokerType", description = "Broker type ('activemq' or 'artemis'). Defaults to configured default.", required = false)
            String brokerType
    ) {
        String type = brokerType == null || brokerType.isBlank() ? properties.getDefaultType() : brokerType.strip();
        String instructions = """
                Diagnose message backlogs on the Assimbly %s broker using the following steps:
                1. Call `get_broker_status` and `get_broker_stats` for brokerType='%s' to check health and memory/store usage.
                2. Call `get_flow_message_counts` with `excludeEmptyQueues=true` and `list_queues` to identify queues with growing depth or zero consumers.
                3. Call `get_broker_connections` and `get_broker_consumers` to verify expected consumers are attached.
                4. For any backed-up or dead-letter queue, call `browse_messages` (with `excludeBody=true` first, then inspect representative message bodies with `browse_message`) to determine why messages are failing or stalling.
                5. Summarize root causes and propose concrete remediation steps before invoking any mutating or destructive tools.
                """.formatted(type, type);

        return new GetPromptResult(
                "Investigate message backlogs on the " + type + " broker",
                List.of(new PromptMessage(Role.USER, new TextContent(instructions)))
        );
    }
}
