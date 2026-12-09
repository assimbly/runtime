package org.assimbly.brokermcp.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Configuration properties for the Assimbly Broker MCP server endpoint.
 */
@ConfigurationProperties(prefix = "assimbly.mcp.broker")
public class BrokerMcpProperties {

    public enum Protocol {
        STREAMABLE,
        STATELESS
    }

    /** Enable the Broker MCP endpoint (opt-in by default). */
    private boolean enabled = false;

    /** HTTP endpoint path for the Broker MCP server. */
    private String endpoint = "/mcp/broker";

    /** MCP HTTP transport mode: STREAMABLE (default) or STATELESS. */
    private Protocol protocol = Protocol.STREAMABLE;

    /** When true, only read-only/diagnostic tools are exposed; mutating and destructive tools are omitted. */
    private boolean readOnly = false;

    /** Default broker type used when a tool call omits brokerType ("activemq" or "artemis"). */
    private String defaultType = "activemq";

    /** MCP server implementation name advertised during initialization. */
    private String serverName = "assimbly-broker-mcp";

    /** MCP server implementation version advertised during initialization. */
    private String serverVersion = "6.1.0";

    /** Keep-alive interval for Streamable HTTP SSE streams. */
    private Duration keepAliveInterval = Duration.ofSeconds(30);

    /** Default page size for browse_messages when numberOfMessages is omitted. */
    private int defaultBrowseMessages = 20;

    /** Hard upper bound for browse_messages page size to avoid overflowing agent context windows. */
    private int maxBrowseMessages = 100;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public Protocol getProtocol() {
        return protocol;
    }

    public void setProtocol(Protocol protocol) {
        this.protocol = protocol;
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    public void setReadOnly(boolean readOnly) {
        this.readOnly = readOnly;
    }

    public String getDefaultType() {
        return defaultType;
    }

    public void setDefaultType(String defaultType) {
        this.defaultType = defaultType;
    }

    public String getServerName() {
        return serverName;
    }

    public void setServerName(String serverName) {
        this.serverName = serverName;
    }

    public String getServerVersion() {
        return serverVersion;
    }

    public void setServerVersion(String serverVersion) {
        this.serverVersion = serverVersion;
    }

    public Duration getKeepAliveInterval() {
        return keepAliveInterval;
    }

    public void setKeepAliveInterval(Duration keepAliveInterval) {
        this.keepAliveInterval = keepAliveInterval;
    }

    public int getDefaultBrowseMessages() {
        return defaultBrowseMessages;
    }

    public void setDefaultBrowseMessages(int defaultBrowseMessages) {
        this.defaultBrowseMessages = defaultBrowseMessages;
    }

    public int getMaxBrowseMessages() {
        return maxBrowseMessages;
    }

    public void setMaxBrowseMessages(int maxBrowseMessages) {
        this.maxBrowseMessages = maxBrowseMessages;
    }
}
