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
    private final String principal;
    private final KerberosLogin login;
    private final String servicePrincipal;

    public KerberosDataSource(String driverClassName, String url, KerberosSettings settings, String servicePrincipal) {
        loadDriver(driverClassName);
        this.url = url;
        this.principal = settings.principal();
        this.login = KerberosLogin.of(settings);
        this.servicePrincipal = servicePrincipal;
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
        Subject subject = login.subject(servicePrincipal);
        try {
            return Subject.callAs(subject, () -> DriverManager.getConnection(url, driverProperties(servicePrincipal)));
        } catch (CompletionException e) {
            SQLException failure = e.getCause() instanceof SQLException sqlException ? sqlException
                    : new SQLException(e.getCause() == null ? e.getMessage() : e.getCause().getMessage(), e.getCause());
            // Why: the step's error only says no connection was obtained; SQL Server's reason is here
            if (RepeatedWarnings.shouldLog(url + '\u0000' + principal, String.valueOf(failure.getMessage()), Instant.now())) {
                log.warn("Windows authentication to SQL Server {} as {} failed: {}", servicePrincipal, principal,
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
