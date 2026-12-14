package org.assimbly.dil.validation.beans;

/**
 * A jdbc connection to test, with the keys of the connection the SQL2 step configures.
 * A new field must also be copied in CamelIntegration.copyWithDecryptedSecrets, or validation drops it.
 */
public class JdbcConnectionSettings {

    private String dbtype;
    private String dbname;
    private String host;
    private String port;
    private String username;
    private String password;
    private String authentication;
    private String principal;
    private String keytab;
    private String kdcHost;
    private String spnHost;

    public String getDbtype() {
        return dbtype;
    }

    public void setDbtype(String dbtype) {
        this.dbtype = dbtype;
    }

    public String getDbname() {
        return dbname;
    }

    public void setDbname(String dbname) {
        this.dbname = dbname;
    }

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public String getPort() {
        return port;
    }

    public void setPort(String port) {
        this.port = port;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getAuthentication() {
        return authentication;
    }

    public void setAuthentication(String authentication) {
        this.authentication = authentication;
    }

    public String getPrincipal() {
        return principal;
    }

    public void setPrincipal(String principal) {
        this.principal = principal;
    }

    public String getKeytab() {
        return keytab;
    }

    public void setKeytab(String keytab) {
        this.keytab = keytab;
    }

    public String getKdcHost() {
        return kdcHost;
    }

    public void setKdcHost(String kdcHost) {
        this.kdcHost = kdcHost;
    }

    public String getSpnHost() {
        return spnHost;
    }

    public void setSpnHost(String spnHost) {
        this.spnHost = spnHost;
    }
}
