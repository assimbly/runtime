package org.assimbly.integrationmcp.resources;

import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;
import org.assimbly.integration.Integration;
import org.springframework.ai.mcp.annotation.McpResource;

import java.util.List;

import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.JSON;

/**
 * Read-only MCP resources and resource templates exposing live integration state and catalog overview.
 */
public class IntegrationResources {

    private final Integration integration;

    public IntegrationResources(Integration integration) {
        this.integration = integration;
    }

    @McpResource(
            uri = "integration://info",
            name = "integration-info",
            description = "Summary of the integration runtime state, uptime, and version.",
            mimeType = JSON
    )
    public ReadResourceResult integrationInfo() throws Exception {
        String info = integration.info(JSON);
        return new ReadResourceResult(List.of(new TextResourceContents("integration://info", JSON, info)));
    }

    @McpResource(
            uri = "integration://flows",
            name = "integration-flows",
            description = "List of loaded integration flows with details.",
            mimeType = JSON
    )
    public ReadResourceResult integrationFlows() throws Exception {
        String flows = integration.getListOfFlowsDetails(null, JSON);
        return new ReadResourceResult(List.of(new TextResourceContents("integration://flows", JSON, flows)));
    }

    @McpResource(
            uri = "integration://catalog/summary",
            name = "integration-catalog-summary",
            description = "Summary of available Camel catalog components, languages, dataformats, and models.",
            mimeType = JSON
    )
    public ReadResourceResult catalogSummary() {
        String summary = integration.getCatalogSummary(JSON);
        return new ReadResourceResult(List.of(new TextResourceContents("integration://catalog/summary", JSON, summary)));
    }

    @McpResource(
            uri = "integration://flows/{flowId}/info",
            name = "integration-flow-info",
            description = "Detailed runtime information for a specific flow.",
            mimeType = JSON
    )
    public ReadResourceResult flowInfo(String flowId) throws Exception {
        String info = integration.getFlowInfo(flowId, JSON);
        return new ReadResourceResult(List.of(new TextResourceContents("integration://flows/" + flowId + "/info", JSON, info)));
    }

    @McpResource(
            uri = "integration://flows/{flowId}/route",
            name = "integration-flow-route",
            description = "Generated Apache Camel route definition for a specific flow.",
            mimeType = JSON
    )
    public ReadResourceResult flowRoute(String flowId) throws Exception {
        String route = integration.getCamelRouteConfiguration(flowId, JSON);
        return new ReadResourceResult(List.of(new TextResourceContents("integration://flows/" + flowId + "/route", JSON, route)));
    }
}
