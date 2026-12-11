package org.assimbly.dil.blocks.connections.database.kerberos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.datasource.AbstractDataSource;

import javax.security.auth.Subject;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.time.Instant;
import java.util.Properties;
import java.util.concurrent.CompletionException;

/**
 * A SQL Server data source that logs in with Windows authentication (Kerberos): it opens each
 * connection inside a {@link Subject} holding the service account's tickets, which the SQL Server
 * driver then presents to the server instead of a username and password.
 */
public class KerberosDataSource extends AbstractDataSource {

    private static final Logger log = LoggerFactory.getLogger(KerberosDataSource.class);

    private final String url;
    private final KerberosSettings settings;
    private final String servicePrincipal;
    /** A login of its own (a connection test), or null to use the shared one for these settings. */
    private final KerberosLogin ownLogin;

    /** A step's data source: it shares the login of its account, keytab and KDC with the other steps. */
    public KerberosDataSource(String driverClassName, String url, KerberosSettings settings, String servicePrincipal) {
        this(driverClassName, url, settings, servicePrincipal, true);
    }

    /**
     * @param shared false for a connection test: a login of its own, so the test neither gets a failure
     *               the flows had nor leaves one for them
     */
    public KerberosDataSource(String driverClassName, String url, KerberosSettings settings, String servicePrincipal,
            boolean shared) {
        loadDriver(driverClassName);
        this.url = url;
        this.settings = settings;
        this.servicePrincipal = servicePrincipal;
        this.ownLogin = shared ? null : KerberosLogin.uncached(settings);
    }

    // Why: looked up for each connection, not kept, so the cache can drop a login its flows stopped using
    private KerberosLogin login() {
        return ownLogin != null ? ownLogin : KerberosLogin.of(settings);
    }

    /** The connection properties that make the SQL Server driver use the tickets of the current subject. */
    static Properties driverProperties(String servicePrincipal) {
        Properties properties = new Properties();
        properties.setProperty("integratedSecurity", "true");
        properties.setProperty("authenticationScheme", "JavaKerberos");
        // Why: with the realm in the SPN, the driver doesn't look it up through DNS or a Kerberos configuration
        properties.setProperty("serverSpn", servicePrincipal);
        return properties;
    }

    @Override
    public Connection getConnection() throws SQLException {
        Subject subject = login().subject(servicePrincipal);
        try {
            return Subject.callAs(subject, () -> DriverManager.getConnection(url, driverProperties(servicePrincipal)));
        } catch (CompletionException e) {
            SQLException failure = e.getCause() instanceof SQLException sqlException ? sqlException
                    : new SQLException(e.getCause() == null ? e.getMessage() : e.getCause().getMessage(), e.getCause());
            // Why: the step's error only says no connection was obtained; SQL Server's reason is here
            // Keyed on the SQL state and error code too; RepeatedWarnings drops the driver's ClientConnectionId
            String kind = failure.getSQLState() + " " + failure.getErrorCode() + " " + failure.getMessage();
            if (RepeatedWarnings.shouldLog(url + '\u0000' + settings.principal(), kind, Instant.now())) {
                log.warn("Windows authentication to SQL Server {} as {} failed: {}", servicePrincipal, settings.principal(),
                        failure.getMessage());
            }
            throw failure;
        }
    }

    /** Not supported: a Windows authentication connection logs in with its service account's keytab only. */
    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        throw new SQLFeatureNotSupportedException("A Windows authentication connection takes no username and password");
    }

    public String getServicePrincipal() {
        return servicePrincipal;
    }

    private static void loadDriver(String driverClassName) {
        try {
            Class.forName(driverClassName, true, KerberosDataSource.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("JDBC driver " + driverClassName + " is not available", e);
        }
    }
}
