package org.assimbly.integrationmcp.tools;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.assimbly.dil.validation.beans.Regex;
import org.assimbly.dil.validation.beans.ValidationExpression;
import org.assimbly.dil.validation.beans.script.EvaluationRequest;
import org.assimbly.integration.Integration;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import tools.jackson.core.type.TypeReference;

import java.util.AbstractMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.JSON;
import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.execute;
import static org.assimbly.integrationmcp.tools.IntegrationToolSupport.mapper;

/**
 * Read-only MCP tools for inspecting the Camel/Assimbly catalog and validating URIs, expressions, scripts, XSLT, and connections.
 */
public class CatalogAndValidationTools {

    private final Integration integration;

    public CatalogAndValidationTools(Integration integration) {
        this.integration = integration;
    }

    // --- Catalog & component discovery ---

    @McpTool(
            name = "get_catalog_summary",
            description = "Get a summary of the available Camel catalog (components, dataformats, languages, models, transformers) as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getCatalogSummary() {
        return execute("get_catalog_summary", () -> integration.getCatalogSummary(JSON));
    }

    @McpTool(
            name = "list_catalog_items",
            description = "List items in the Camel catalog by type (components, dataformats, languages, models, beans, transformers, others) as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult listCatalogItems(
            @McpToolParam(description = "Catalog list type: components, dataformats, languages, models, beans, transformers, or others.", required = true)
            String listType
    ) {
        return execute("list_catalog_items", () -> integration.getCatalogList(JSON, listType.strip().toLowerCase(Locale.ROOT)));
    }

    @McpTool(
            name = "get_catalog_schema",
            description = "Get the JSON schema for a specific Camel catalog item (component, language, dataformat, main, model, transformer, other).",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getCatalogSchema(
            @McpToolParam(description = "Schema type: component, language, dataformat, main, model, transformer, or other.", required = true)
            String schemaType,
            @McpToolParam(description = "Name of the catalog item (for example 'http', 'simple', 'json').", required = true)
            String name
    ) {
        return execute("get_catalog_schema", () -> integration.getCatalogSchema(JSON, schemaType.strip().toLowerCase(Locale.ROOT), name.strip()));
    }

    @McpTool(
            name = "list_components",
            description = "List available integration components (optionally including custom Assimbly components) as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult listComponents(
            @McpToolParam(description = "Include custom Assimbly components. Defaults to true.", required = false)
            Boolean includeCustomComponents
    ) {
        boolean includeCustom = includeCustomComponents == null || includeCustomComponents;
        return execute("list_components", () -> integration.getComponents(includeCustom, JSON));
    }

    @McpTool(
            name = "get_component_schema",
            description = "Get the property schema for a Camel or Assimbly component (or Kamelet when type is specified) as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getComponentSchema(
            @McpToolParam(description = "Component scheme name (for example 'http', 'file', 'timer').", required = true)
            String componentType,
            @McpToolParam(description = "Optional Kamelet type ('source', 'sink', 'action') when inspecting a Kamelet.", required = false)
            String kameletType
    ) {
        return execute("get_component_schema", () -> integration.getComponentSchema(componentType.strip(), kameletType, JSON));
    }

    @McpTool(
            name = "get_component_documentation",
            description = "Get documentation and parameter options for a specific component as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getComponentDocumentation(
            @McpToolParam(description = "Component scheme name (for example 'http', 'file').", required = true)
            String componentType
    ) {
        return execute("get_component_documentation", () -> integration.getDocumentation(componentType.strip(), JSON));
    }

    @McpTool(
            name = "list_step_templates",
            description = "List all available Assimbly DIL step templates.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult listStepTemplates() {
        return execute("list_step_templates", integration::getListOfStepTemplates);
    }

    @McpTool(
            name = "get_step_template",
            description = "Get the definition of a specific Assimbly DIL step template as JSON.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult getStepTemplate(
            @McpToolParam(description = "Name of the step template (for example 'setbody').", required = true)
            String templateName
    ) {
        return execute("get_step_template", () -> integration.getStepTemplate(JSON, templateName.strip()));
    }

    // --- Validation ---

    @McpTool(
            name = "validate_uri",
            description = "Validate a Camel endpoint URI and its query options.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult validateUri(
            @McpToolParam(description = "Camel URI to validate (for example 'timer:demo?period=1000').", required = true)
            String uri
    ) {
        return execute("validate_uri", () -> integration.validateFlow(uri));
    }

    @McpTool(
            name = "validate_cron",
            description = "Validate a Quartz/Camel cron expression.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult validateCron(
            @McpToolParam(description = "Cron expression to validate (for example '0 * * * * ?').", required = true)
            String expression
    ) {
        return execute("validate_cron", () -> {
            var error = integration.validateCron(expression);
            return error == null ? Map.of("valid", true) : error;
        });
    }

    @McpTool(
            name = "validate_expression",
            description = "Validate one or more Camel expressions or predicates (simple, xpath, jsonpath, groovy) passed as a JSON array.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult validateExpression(
            @McpToolParam(description = "JSON array of expression objects: [{\"name\":\"...\",\"expression\":\"...\",\"language\":\"groovy\",\"nextNode\":\"...\"}].", required = true)
            String expressionsJson,
            @McpToolParam(description = "When true, validate as a boolean predicate instead of an expression. Defaults to false.", required = false)
            Boolean isPredicate
    ) {
        return execute("validate_expression", () -> {
            List<ValidationExpression> expressions = mapper().readValue(expressionsJson, new TypeReference<>() {});
            List<ValidationExpression> results = integration.validateExpressions(expressions, Boolean.TRUE.equals(isPredicate));
            return results == null ? List.of() : results;
        });
    }

    @McpTool(
            name = "validate_regex",
            description = "Validate a regular expression pattern.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult validateRegex(
            @McpToolParam(description = "JSON object with regex fields (for example {\"expression\":\"^[a-zA-Z0-9]+$\"}).", required = true)
            String regexJson
    ) {
        return execute("validate_regex", () -> {
            Regex regex = mapper().readValue(regexJson, Regex.class);
            AbstractMap.SimpleEntry<Integer, String> result = integration.validateRegex(regex);
            if (result == null) {
                return Map.of("valid", false, "message", "No validation result");
            }
            return Map.of("valid", result.getKey() != -1, "groups", result.getKey(), "message", result.getValue());
        });
    }

    @McpTool(
            name = "validate_script",
            description = "Validate and dry-run a script (for example Groovy) against a sample exchange.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult validateScript(
            @McpToolParam(description = "JSON EvaluationRequest with script and exchange: {\"script\":{\"language\":\"groovy\",\"script\":\"return 1+1;\"},\"exchange\":{\"body\":\"\",\"headers\":{},\"properties\":{}}}.", required = true)
            String evaluationRequestJson
    ) {
        return execute("validate_script", () -> {
            EvaluationRequest request = mapper().readValue(evaluationRequestJson, EvaluationRequest.class);
            return integration.validateScript(request);
        });
    }

    @McpTool(
            name = "validate_xslt",
            description = "Validate an XSLT stylesheet provided either by URL or inline XML body.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false)
    )
    public CallToolResult validateXslt(
            @McpToolParam(description = "Optional URL pointing to the XSLT stylesheet.", required = false)
            String xsltUrl,
            @McpToolParam(description = "Optional inline XSLT stylesheet content.", required = false)
            String xsltBody
    ) {
        return execute("validate_xslt", () -> {
            var errors = integration.validateXslt(xsltUrl, xsltBody);
            return errors == null || errors.isEmpty() ? Map.of("valid", true) : errors;
        });
    }

    @McpTool(
            name = "validate_url",
            description = "Validate an HTTP/HTTPS URL.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = true)
    )
    public CallToolResult validateUrl(
            @McpToolParam(description = "HTTP or HTTPS URL to validate.", required = true)
            String url
    ) {
        return execute("validate_url", () -> {
            var error = integration.validateUrl(url);
            return error == null ? Map.of("valid", true) : error;
        });
    }

    @McpTool(
            name = "test_connection",
            description = "Test TCP network connectivity from the runtime to a host and port.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = true)
    )
    public CallToolResult testConnection(
            @McpToolParam(description = "Target hostname or IP address.", required = true)
            String host,
            @McpToolParam(description = "Target TCP port (1-65535).", required = true)
            int port,
            @McpToolParam(description = "Connection timeout in seconds (default 5).", required = false)
            Integer timeoutSeconds
    ) {
        int timeout = (timeoutSeconds == null || timeoutSeconds <= 0) ? 5 : timeoutSeconds;
        return execute("test_connection", () -> integration.testConnection(host, port, timeout));
    }
}
