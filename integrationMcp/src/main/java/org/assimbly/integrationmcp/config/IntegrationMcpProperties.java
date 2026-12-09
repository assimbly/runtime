package org.assimbly.integrationmcp.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Configuration properties for the Assimbly Integration MCP server endpoint.
 */
@ConfigurationProperties(prefix = "assimbly.mcp.integration")
public class IntegrationMcpProperties {

    public enum Protocol {
        STREAMABLE,
        STATELESS
    }

    /** Enable the Integration MCP endpoint (opt-in by default). */
    private boolean enabled = false;

    /** HTTP endpoint path for the Integration MCP server. */
    private String endpoint = "/mcp/integration";

    /** MCP HTTP transport mode: STREAMABLE (default) or STATELESS. */
    private Protocol protocol = Protocol.STREAMABLE;

    /** When true, only read-only/diagnostic/validation tools are exposed; mutating and destructive tools are omitted. */
    private boolean readOnly = false;

    /** MCP server implementation name advertised during initialization. */
    private String serverName = "assimbly-integration-mcp";

    /** MCP server implementation version advertised during initialization. */
    private String serverVersion = "6.1.0";

    /** Keep-alive interval for Streamable HTTP SSE streams. */
    private Duration keepAliveInterval = Duration.ofSeconds(30);

    /** Default lifecycle timeout in milliseconds when omitted from flow lifecycle tools. */
    private long defaultTimeoutMs = 3000L;

    /** Default maximum entries for error and event log queries. */
    private int defaultMaxEntries = 100;

    /** Hard upper bound for error and event log queries to protect agent context windows. */
    private int maxEntriesLimit = 500;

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

    public long getDefaultTimeoutMs() {
        return defaultTimeoutMs;
    }

    public void setDefaultTimeoutMs(long defaultTimeoutMs) {
        this.defaultTimeoutMs = defaultTimeoutMs;
    }

    public int getDefaultMaxEntries() {
        return defaultMaxEntries;
    }

    public void setDefaultMaxEntries(int defaultMaxEntries) {
        this.defaultMaxEntries = defaultMaxEntries;
    }

    public int getMaxEntriesLimit() {
        return maxEntriesLimit;
    }

    public void setMaxEntriesLimit(int maxEntriesLimit) {
        this.maxEntriesLimit = maxEntriesLimit;
    }
}
