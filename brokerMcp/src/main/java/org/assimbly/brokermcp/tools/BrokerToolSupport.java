package org.assimbly.brokermcp.tools;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.assimbly.brokermcp.config.BrokerMcpProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.util.concurrent.Callable;

/**
 * Shared helpers for Broker MCP tool implementations: default brokerType resolution,
 * consistent JSON formatting, and structured MCP error responses.
 */
public final class BrokerToolSupport {

    public static final String JSON = "application/json";

    private static final Logger log = LoggerFactory.getLogger(BrokerToolSupport.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private BrokerToolSupport() {
    }

    public static String resolveBrokerType(String brokerType, BrokerMcpProperties properties) {
        if (brokerType == null || brokerType.isBlank()) {
            return properties.getDefaultType();
        }
        return brokerType.strip();
    }

    public static CallToolResult execute(String action, Callable<Object> call) {
        try {
            Object result = call.call();
            String text = formatResult(result);
            return CallToolResult.builder()
                    .addTextContent(text)
                    .isError(false)
                    .build();
        } catch (Exception e) {
            log.error("Broker MCP tool '{}' failed: {}", action, e.getMessage(), e);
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
        return MAPPER.writeValueAsString(result);
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }
}
