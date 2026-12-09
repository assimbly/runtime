package org.assimbly.integrationmcp.tools;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.assimbly.integrationmcp.config.IntegrationMcpProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.concurrent.Callable;

/**
 * Shared helpers for Integration MCP tool implementations: JSON serialization,
 * timeout/limit bounds, configuration media-type detection, and structured error handling.
 */
public final class IntegrationToolSupport {

    public static final String JSON = "application/json";
    public static final String XML = "application/xml";

    private static final Logger log = LoggerFactory.getLogger(IntegrationToolSupport.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ObjectMapper NON_NULL_MAPPER = JsonMapper.builder()
            .changeDefaultPropertyInclusion(incl -> incl.withValueInclusion(JsonInclude.Include.NON_NULL))
            .build();

    private IntegrationToolSupport() {
    }

    public static CallToolResult execute(String action, Callable<Object> call) {
        try {
            Object result = call.call();
            return CallToolResult.builder()
                    .addTextContent(formatResult(result))
                    .isError(false)
                    .build();
        } catch (Exception e) {
            log.error("Integration MCP tool '{}' failed: {}", action, e.getMessage(), e);
            String message = e.getMessage() != null && !e.getMessage().isBlank()
                    ? e.getMessage()
                    : e.getClass().getSimpleName();
            return CallToolResult.builder()
                    .addTextContent("Error in " + action + ": " + message)
                    .isError(true)
                    .build();
        }
    }

    public static String formatResult(Object result) {
        if (result == null) {
            return "";
        }
        if (result instanceof String s) {
            return s;
        }
        return NON_NULL_MAPPER.writeValueAsString(result);
    }

    public static long resolveTimeout(Long timeoutMs, IntegrationMcpProperties properties) {
        if (timeoutMs == null || timeoutMs <= 0) {
            return properties.getDefaultTimeoutMs();
        }
        return timeoutMs;
    }

    public static int clampEntries(Integer maxEntries, IntegrationMcpProperties properties) {
        int requested = (maxEntries == null || maxEntries <= 0) ? properties.getDefaultMaxEntries() : maxEntries;
        return Math.min(requested, properties.getMaxEntriesLimit());
    }

    public static String resolveContentMediaType(String mediaType, String payload) {
        if (mediaType != null && !mediaType.isBlank()) {
            return mediaType.strip();
        }
        if (payload != null && payload.stripLeading().startsWith("<")) {
            return XML;
        }
        return JSON;
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }
}
