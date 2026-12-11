package org.assimbly.dil.blocks.connections.database;

import org.apache.camel.CamelContext;
import org.apache.camel.spi.Registry;
import org.assimbly.dil.blocks.connections.database.kerberos.KerberosDataSource;
import org.assimbly.dil.blocks.connections.database.kerberos.KerberosSettings;
import org.jasypt.properties.EncryptableProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;


public class JDBCConnection {

    /** The value of the connection's {@code authentication} key that logs in to SQL Server with Windows authentication (Kerberos). */
    public static final String WINDOWS_AUTHENTICATION = "windows";

    protected Logger log = LoggerFactory.getLogger(getClass());

    private final CamelContext context;
    private final Properties properties;
    private final String connectionId;

    private String dbtype;
    private String url;
    private String username;
    private String password;
    private String driver;
    private KerberosSettings kerberos;

    public JDBCConnection(CamelContext context, EncryptableProperties properties, String connectionId) {
        this.context = context;
        this.properties = properties;
        this.connectionId = connectionId;
    }

    /** For a connection test, which needs no Camel context: see {@link #connect()}. */
    public JDBCConnection(Properties properties, String connectionId) {
        this.context = null;
        this.properties = properties;
        this.connectionId = connectionId;
    }

    /**
     * Opens one connection with the same driver, url and credentials as the step's datasource,
     * so a connection test connects the way the step does. The caller closes it.
     */
    public Connection connect() throws SQLException {
        setFields();
        return createDataSource(false).getConnection();
    }

    /**
     * Fails when the connection lacks a database type, or both a url and a host with a numeric port.
     * Checked on the properties as received, so before any of its values is decrypted.
     */
    public static void checkComplete(Map<String, String> properties, String connectionId, String connectionName) {
        String prefix = "connection." + connectionId + ".";
        List<String> problems = new ArrayList<>();

        if (isMissing(properties.get(prefix + "dbtype"))) {
            problems.add("database type is missing");
        }
        if (isMissing(properties.get(prefix + "url"))) {
            if (isMissing(properties.get(prefix + "host"))) {
                problems.add("host is missing");
            }
            String port = properties.get(prefix + "port");
            if (isMissing(port)) {
                problems.add("port is missing");
            } else if (!port.chars().allMatch(Character::isDigit)) {
                problems.add("port '" + port + "' is not a number");
            }
        }
        if (WINDOWS_AUTHENTICATION.equals(properties.get(prefix + "authentication"))) {
            String dbtype = properties.get(prefix + "dbtype");
            if (!isMissing(dbtype) && !dbtype.equalsIgnoreCase("sqlserver")) {
                problems.add("Windows authentication is only for SQL Server");
            }
            if (isMissing(properties.get(prefix + "principal"))) {
                problems.add("principal is missing");
            }
            if (isMissing(properties.get(prefix + "keytab"))) {
                problems.add("keytab is missing");
            }
        }

        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("Database connection '" + connectionName + "' is incomplete: "
                    + String.join(", ", problems) + ".");
        }
    }

    // Why: a field never filled in the designer can arrive as the text "undefined"
    private static boolean isMissing(String value) {
        return value == null || value.isBlank() || value.equals("undefined");
    }

    public void start(String direction, Object stepId) throws Exception {

        log.info("Setting up database client connection.");

        setFields();

        if (url != null) {
            log.info("Create datasource for url: {} (driver={})", url, driver);
            setConnection(direction, stepId);
        } else {
            log.error("Database JDBC url is missing.");
            throw new Exception("Database JDBC url is missing.\n");
        }
    }

    private void setFields(){

        username = properties.getProperty("connection." + connectionId + ".username");
        password = properties.getProperty("connection." + connectionId + ".password");
        dbtype = properties.getProperty("connection." + connectionId + ".dbtype");

        setDriverName();
        setUrl();
        setKerberos();

    }

    /**
     * Key names as installed flows have them: the DIL's connection keys arrive lowercased
     * ({@code kdcHost} becomes {@code kdchost}), see marshalling.core.Connection.
     */
    public static final String KDC_HOST = "kdchost";
    public static final String SPN_HOST = "spnhost";

    private void setKerberos() {
        String authentication = properties.getProperty("connection." + connectionId + ".authentication");
        if (!WINDOWS_AUTHENTICATION.equals(authentication)) {
            kerberos = null;
            return;
        }
        if (!"sqlserver".equalsIgnoreCase(dbtype)) {
            throw new IllegalArgumentException("Windows authentication is only for SQL Server, not " + dbtype + ".");
        }
        kerberos = KerberosSettings.of(
                properties.getProperty("connection." + connectionId + ".principal"),
                properties.getProperty("connection." + connectionId + ".keytab"),
                properties.getProperty("connection." + connectionId + "." + KDC_HOST),
                properties.getProperty("connection." + connectionId + "." + SPN_HOST));
    }

    /** The service principal of the SQL Server, for a Windows authentication connection. */
    private String servicePrincipal() {
        String host = properties.getProperty("connection." + connectionId + ".host");
        String port = properties.getProperty("connection." + connectionId + ".port");
        if (isMissing(host) || isMissing(port)) {
            throw new IllegalArgumentException("Windows authentication needs the SQL Server's host and port.");
        }
        return kerberos.servicePrincipal(host, port);
    }

    private void setDriverName() {

        driver = properties.getProperty("connection." + connectionId + ".driver");

        if(driver!=null){
            return;
        }

        switch (dbtype.toLowerCase()) {
            case "mysql":
                driver = "com.mysql.jdbc.Driver";
                break;
            case "oracle":
                driver = "oracle.jdbc.driver.OracleDriver";
                break;
            case "postgres","postgresql":
                driver = "org.postgresql.Driver";
                break;
            case "sqlserver":
                driver = "com.microsoft.sqlserver.jdbc.SQLServerDriver";
                break;
            case "db2":
                driver = "com.ibm.db2.jcc.DB2Driver";
                break;
            case "informix","informix-sqli":
                driver = "com.informix.jdbc.IfxDriver";
                break;
            case "sqlite":
                driver = "org.sqlite.JDBC";
                break;
            default:
                throw new IllegalArgumentException("Unsupported database=" + dbtype);
        }
    }

    private void setUrl() {
        String configuredUrl = properties.getProperty("connection." + connectionId + ".url");

        if (configuredUrl != null) {
            url = configuredUrl;
            return;
        }

        String host = properties.getProperty("connection." + connectionId + ".host");
        String port = properties.getProperty("connection." + connectionId + ".port");
        String dbName = properties.getProperty("connection." + connectionId + ".dbname");

        url = createUrl(dbtype, host, port, dbName);
    }

    static String createUrl(String dbtype, String host, String port, String dbName) {
        String databaseType = dbtype.toLowerCase();
        // Why: without the database in the url, MySQL fails with "No database selected" and Postgres uses the user's database
        String database = (dbName == null || dbName.isBlank()) ? "" : dbName;

        return switch (databaseType) {
            case "mysql" -> (host != null && port != null)
                    ? "jdbc:mysql://" + host + ":" + port + "/" + database
                    : "jdbc:mysql://localhost:3306/" + database;

            case "oracle" -> (host != null && port != null)
                    ? "jdbc:oracle:thin:@" + host + ":" + port + (database.isEmpty() ? "" : "/" + database)
                    : "jdbc:oracle:thin:@localhost:1521:orcl";

            case "postgres", "postgresql" -> (host != null && port != null)
                    ? "jdbc:postgresql://" + host + ":" + port + "/" + database
                    : "jdbc:postgresql://localhost:5432/" + database;

            case "sqlserver" -> (host != null && port != null)
                    ? "jdbc:sqlserver://" + host + ":" + port
                    + ";databaseName=" + dbName
                    + ";encrypt=true;trustServerCertificate=true;"
                    : "jdbc:sqlserver://localhost:1433"
                    + ";databaseName=" + dbName
                    + ";encrypt=true;trustServerCertificate=true;";

            case "db2" -> (host != null && port != null)
                    ? "jdbc:db2://" + host + ":" + port + "/" + database
                    : "jdbc:db2://localhost:50000/" + database;

            case "informix", "informix-sqli" -> (host != null && port != null)
                    ? "jdbc:informix-sqli://" + host + ":" + port + "/" + database
                    : "jdbc:informix-sqli://localhost:9088/" + database;

            case "sqlite" -> (host != null && port != null)
                    ? "jdbc:sqlite://" + host + ":" + port + "/"
                    : "jdbc:sqlite://localhost/";

            default -> throw new IllegalArgumentException("Unsupported database: " + dbtype);
        };

    }

    private void setConnection(String direction, Object stepId) {

        String connectionIdValue;
        if(direction.equals("error")) {
            connectionIdValue = properties.getProperty(direction + ".connection.id");
        }else {
            connectionIdValue = properties.getProperty(direction + "." + stepId + ".connection.id");
        }

        DataSource ds = createDataSource();

        //Add datasource to registry
        Registry registry = context.getRegistry();
        registry.bind(connectionIdValue, ds);

        log.info("Datasource has been created for {} with connection ID: {}{}", dbtype, connectionIdValue,
                kerberos == null ? "" : " (Windows authentication as " + kerberos.principal() + ")");

    }

    private DataSource createDataSource() {
        return createDataSource(true);
    }

    /** @param shared false for a connection test, whose Kerberos login is its own (see KerberosDataSource) */
    private DataSource createDataSource(boolean shared) {
        if (kerberos != null) {
            return new KerberosDataSource(driver, url, kerberos, servicePrincipal(), shared);
        }
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName(driver);
        ds.setUrl(url);
        ds.setUsername(username);
        ds.setPassword(password);
        return ds;
    }

}
