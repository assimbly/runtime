package org.assimbly.brokermcp.resources;

import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;
import org.assimbly.broker.BrokerManager;
import org.assimbly.brokermcp.config.BrokerMcpProperties;
import org.springframework.ai.mcp.annotation.McpResource;

import java.util.List;

import static org.assimbly.brokermcp.tools.BrokerToolSupport.JSON;

/**
 * Read-only MCP resources and resource templates exposing live broker state.
 */
public class BrokerResources {

    private final BrokerManager brokerManager;
    private final BrokerMcpProperties properties;

    public BrokerResources(BrokerManager brokerManager, BrokerMcpProperties properties) {
        this.brokerManager = brokerManager;
        this.properties = properties;
    }

    @McpResource(
            uri = "broker://default/status",
            name = "default-broker-status",
            description = "Current status of the default configured broker.",
            mimeType = "text/plain"
    )
    public ReadResourceResult defaultBrokerStatus() throws Exception {
        String status = brokerManager.getStatus(properties.getDefaultType());
        return new ReadResourceResult(List.of(new TextResourceContents("broker://default/status", "text/plain", status)));
    }

    @McpResource(
            uri = "broker://default/queues",
            name = "default-broker-queues",
            description = "List of queues and statistics on the default configured broker.",
            mimeType = JSON
    )
    public ReadResourceResult defaultBrokerQueues() throws Exception {
        String queues = brokerManager.getQueues(properties.getDefaultType(), JSON);
        return new ReadResourceResult(List.of(new TextResourceContents("broker://default/queues", JSON, queues)));
    }

    @McpResource(
            uri = "broker://default/topics",
            name = "default-broker-topics",
            description = "List of topics and statistics on the default configured broker.",
            mimeType = JSON
    )
    public ReadResourceResult defaultBrokerTopics() throws Exception {
        String topics = brokerManager.getTopics(properties.getDefaultType(), JSON);
        return new ReadResourceResult(List.of(new TextResourceContents("broker://default/topics", JSON, topics)));
    }

    @McpResource(
            uri = "broker://{brokerType}/status",
            name = "broker-status",
            description = "Current lifecycle status for a specific broker type (activemq or artemis).",
            mimeType = "text/plain"
    )
    public ReadResourceResult brokerStatus(String brokerType) throws Exception {
        String status = brokerManager.getStatus(brokerType);
        return new ReadResourceResult(List.of(new TextResourceContents("broker://" + brokerType + "/status", "text/plain", status)));
    }

    @McpResource(
            uri = "broker://{brokerType}/queues",
            name = "broker-queues",
            description = "List of queues on a specific broker type (activemq or artemis).",
            mimeType = JSON
    )
    public ReadResourceResult brokerQueues(String brokerType) throws Exception {
        String queues = brokerManager.getQueues(brokerType, JSON);
        return new ReadResourceResult(List.of(new TextResourceContents("broker://" + brokerType + "/queues", JSON, queues)));
    }

    @McpResource(
            uri = "broker://{brokerType}/topics",
            name = "broker-topics",
            description = "List of topics on a specific broker type (activemq or artemis).",
            mimeType = JSON
    )
    public ReadResourceResult brokerTopics(String brokerType) throws Exception {
        String topics = brokerManager.getTopics(brokerType, JSON);
        return new ReadResourceResult(List.of(new TextResourceContents("broker://" + brokerType + "/topics", JSON, topics)));
    }
}
