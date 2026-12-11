package org.assimbly.dil.blocks.connections.database.kerberos;

import org.apache.kerby.KOptions;
import org.apache.kerby.kerberos.kerb.KrbErrorCode;
import org.apache.kerby.kerberos.kerb.KrbException;
import org.apache.kerby.kerberos.kerb.client.KrbClient;
import org.apache.kerby.kerberos.kerb.client.KrbConfig;
import org.apache.kerby.kerberos.kerb.client.KrbConfigKey;
import org.apache.kerby.kerberos.kerb.client.KrbOption;
import org.apache.kerby.kerberos.kerb.type.ticket.SgtTicket;
import org.apache.kerby.kerberos.kerb.type.ticket.TgtTicket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.security.auth.Subject;
import javax.security.auth.kerberos.KerberosPrincipal;
import javax.security.auth.kerberos.KerberosTicket;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Kerberos login of one service account at one domain controller, done with Apache Kerby so
 * that the realm and KDC stay with this login instead of in the JVM-wide Kerberos configuration.
 *
 * <p>It keeps the account's ticket-granting ticket and the service tickets of the databases it
 * connects to, fetching new ones shortly before they expire. {@link #subject(String)} hands them to
 * the JDK in a {@link Subject}: run the SQL Server driver inside it, and the driver logs in with
 * them without contacting a KDC itself.
 */
public final class KerberosLogin {

    private static final Logger log = LoggerFactory.getLogger(KerberosLogin.class);

    // Why: one login per account, keytab and domain controller, however many steps connect with it
    private static final Map<String, KerberosLogin> LOGINS = new ConcurrentHashMap<>();

    // Why: Kerby's request options are JVM-wide (see client()), so requests to any KDC run one at a time;
    // they are rare: a login and a ticket per database, renewed about once per ticket lifetime
    private static final Object KDC_REQUESTS = new Object();

    private static final Duration RENEW_BEFORE_EXPIRY = Duration.ofMinutes(5);
    /** How long Kerby waits for a KDC's answer once connected. */
    private static final int KDC_TIMEOUT_MILLIS = 10_000;

    // Why: Kerby connects with no connect timeout (KDC_TIMEOUT_MILLIS only bounds the reading), so a KDC that
    // drops packets would hold the KDC_REQUESTS lock until the OS gives up, more than a minute, and every other
    // login would wait. A connection made first, outside the lock and with this timeout, keeps that out.
    static volatile int kdcConnectTimeoutMillis = 5_000;
    // Why: a flow retries on every message; after a failure the login answers with it for a while instead of
    // going to the KDC again
    static volatile Duration retryAfterFailure = Duration.ofSeconds(30);

    private final KerberosSettings settings;
    private final KdcAddress kdc;
    private final KrbClient client;

    private TgtTicket tgt;
    private KerberosTicket jdkTgt;
    private final Map<String, KerberosTicket> serviceTickets = new HashMap<>();

    private KerberosLoginException lastFailure;
    private Instant retryAt = Instant.MIN;

    private KerberosLogin(KerberosSettings settings) {
        this.settings = settings;
        this.kdc = KdcAddress.locate(settings.realm(), settings.kdcHost());
        this.client = client(settings.realm(), kdc);
    }

    /** The login for these settings, shared with every connection that has the same account, keytab and KDC. */
    public static KerberosLogin of(KerberosSettings settings) {
        return LOGINS.computeIfAbsent(settings.loginKey(), key -> new KerberosLogin(settings));
    }

    /**
     * A subject with the account's tickets for {@code servicePrincipal}, fetched or renewed when
     * they are missing or about to expire.
     */
    public synchronized Subject subject(String servicePrincipal) throws KerberosLoginException {
        KerberosTicket serviceTicket = serviceTicket(servicePrincipal);
        Set<Object> privateCredentials = Set.of(jdkTgt, serviceTicket);
        return new Subject(false, Set.of(new KerberosPrincipal(settings.principal())), Set.of(),
                new java.util.HashSet<>(privateCredentials));
    }

    private KerberosTicket serviceTicket(String servicePrincipal) throws KerberosLoginException {
        if (lastFailure != null && Instant.now().isBefore(retryAt)) {
            throw new KerberosLoginException(lastFailure.getMessage(), lastFailure);
        }
        try {
            KerberosTicket ticket = fetchServiceTicket(servicePrincipal);
            lastFailure = null;
            return ticket;
        } catch (KerberosLoginException e) {
            lastFailure = e;
            retryAt = Instant.now().plus(retryAfterFailure);
            // Why: the flow's own error only says the connection failed; this is where the reason is known
            if (RepeatedWarnings.shouldLog(settings.loginKey(), e.getMessage(), Instant.now())) {
                log.warn("Windows authentication failed: {}", e.getMessage());
            }
            throw e;
        }
    }

    private KerberosTicket fetchServiceTicket(String servicePrincipal) throws KerberosLoginException {
        if (tgt == null || expiresSoon(jdkTgt)) {
            loginWithKeytab();
        }
        KerberosTicket ticket = serviceTickets.get(servicePrincipal);
        if (ticket == null || expiresSoon(ticket)) {
            checkReachable();
            try {
                SgtTicket sgt;
                synchronized (KDC_REQUESTS) {
                    sgt = client.requestSgt(tgt, servicePrincipal);
                }
                ticket = KerberosTickets.toJdk(sgt, settings.principal());
            } catch (KrbException e) {
                throw new KerberosLoginException(describe(e, servicePrincipal), e);
            }
            serviceTickets.put(servicePrincipal, ticket);
            log.info("Kerberos service ticket obtained for {} as {}, valid until {}", servicePrincipal,
                    settings.principal(), ticket.getEndTime());
        }
        return ticket;
    }

    private void loginWithKeytab() throws KerberosLoginException {
        // Why: Kerby reads a keytab only from a file; this one lives only for the login, readable by the runtime alone
        Path keytabFile = null;
        try {
            checkReachable();
            keytabFile = privateTempFile();
            Files.write(keytabFile, settings.keytab());

            synchronized (KDC_REQUESTS) {
                // Inside the lock: these option values are JVM-wide too, see client()
                KOptions options = new KOptions();
                options.add(KrbOption.CLIENT_PRINCIPAL, settings.principal());
                options.add(KrbOption.USE_KEYTAB, true);
                options.add(KrbOption.KEYTAB_FILE, keytabFile.toFile());
                tgt = client.requestTgt(options);
            }
            jdkTgt = KerberosTickets.toJdk(tgt, settings.principal());
            serviceTickets.clear();
            log.info("Kerberos login as {} at {}, valid until {}", settings.principal(), kdc, jdkTgt.getEndTime());
        } catch (KrbException e) {
            throw new KerberosLoginException(describe(e, null), e);
        } catch (IOException e) {
            throw new KerberosLoginException("The keytab could not be prepared for the Kerberos login: " + e.getMessage(), e);
        } finally {
            if (keytabFile != null) {
                try {
                    Files.deleteIfExists(keytabFile);
                } catch (IOException e) {
                    log.warn("The temporary keytab file {} could not be deleted", keytabFile);
                }
            }
        }
    }

    /** Fails fast, before taking the KDC_REQUESTS lock, when the KDC can't be connected to. */
    private void checkReachable() throws KerberosLoginException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(kdc.host(), kdc.port()), kdcConnectTimeoutMillis);
        } catch (IOException e) {
            throw new KerberosLoginException("Kerberos login as " + settings.principal() + " at domain controller " + kdc
                    + " failed: it can't be reached on that port (" + e.getMessage() + ")."
                    + " Check that the domain controller can be reached on that port.", e);
        }
    }

    private static boolean expiresSoon(KerberosTicket ticket) {
        return ticket.getEndTime() == null
                || ticket.getEndTime().toInstant().minus(RENEW_BEFORE_EXPIRY).isBefore(java.time.Instant.now());
    }

    static KrbClient client(String realm, KdcAddress kdc) {
        // Why: Kerby keeps option values (KOptions) on its shared enum constants, so they are JVM-wide;
        // what differs per login (realm and KDC) goes in this client's own configuration instead
        KrbConfig config = new KrbConfig();
        config.setString(KrbConfigKey.KDC_REALM, realm);
        config.setString(KrbConfigKey.KDC_HOST, kdc.host());
        config.setInt(KrbConfigKey.KDC_TCP_PORT, kdc.port());
        config.setBoolean(KrbConfigKey.KDC_ALLOW_TCP, true);
        config.setBoolean(KrbConfigKey.KDC_ALLOW_UDP, false);
        addRealm(config, realm, kdc);
        KrbClient client = new KrbClient(config);
        // Why: Active Directory tickets carry a PAC that is often too big for UDP. These options are the
        // same for every login, so sharing them JVM-wide is harmless (and the timeout can only be set this way)
        client.setAllowTcp(true);
        client.setAllowUdp(false);
        client.setTimeout(KDC_TIMEOUT_MILLIS);
        try {
            client.init();
        } catch (KrbException e) {
            throw new IllegalStateException("The Kerberos client could not be set up: " + e.getMessage(), e);
        }
        return client;
    }

    /**
     * The realm with its KDC, as Kerby looks a realm's KDCs up for every request: without it, it logs
     * "Cannot get kdc for realm" each time before falling back to the KDC host set above. Kerby reads a
     * realm section only from a krb5.conf file, so this one lives just while it is read; it holds no secret.
     */
    private static void addRealm(KrbConfig config, String realm, KdcAddress kdc) {
        Path file = null;
        try {
            file = Files.createTempFile("assimbly-realm-", ".conf");
            String host = kdc.host().contains(":") ? "[" + kdc.host() + "]" : kdc.host();
            Files.writeString(file, "[realms]\n  " + realm + " = {\n    kdc = " + host + ":" + kdc.port() + "\n  }\n");
            config.addKrb5Config(file.toFile());
        } catch (IOException e) {
            log.debug("The realm section for {} could not be added; Kerby falls back to the KDC host", realm, e);
        } finally {
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    log.debug("The temporary realm file {} could not be deleted", file);
                }
            }
        }
    }

    private static Path privateTempFile() throws IOException {
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            return Files.createTempFile("assimbly-", ".keytab",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        }
        return Files.createTempFile("assimbly-", ".keytab");
    }

    /** What went wrong, in terms the person who set up the connection can act on. */
    private String describe(KrbException e, String servicePrincipal) {
        KrbErrorCode code = e.getKrbErrorCode();
        String who = settings.principal();
        if (code == null) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return "Kerberos login as " + who + " at domain controller " + kdc + " failed: " + message
                    + ". Check that the domain controller can be reached on that port.";
        }
        return switch (code) {
            case KDC_ERR_C_PRINCIPAL_UNKNOWN -> "Domain controller " + kdc + " doesn't know principal " + who + ".";
            case KDC_ERR_PREAUTH_FAILED, KRB_AP_ERR_BAD_INTEGRITY -> "The keytab of " + who
                    + " is not accepted: it is outdated (the account's password changed) or lacks the encryption type"
                    + " the domain requires. Export a new keytab.";
            case KDC_ERR_ETYPE_NOSUPP -> "The keytab of " + who + " has no key of an encryption type the domain"
                    + " controller accepts. Export it with AES256.";
            case KRB_AP_ERR_SKEW -> "The clocks of the runtime and domain controller " + kdc
                    + " differ by more than 5 minutes.";
            case KDC_ERR_S_PRINCIPAL_UNKNOWN -> servicePrincipal == null
                    ? "Domain controller " + kdc + " doesn't know a service needed for the login of " + who + "."
                    : "Service principal " + servicePrincipal + " is not registered in the domain. Register the SQL"
                    + " Server's SPN, or set SPN host to the name it is registered with.";
            case KDC_ERR_CLIENT_REVOKED -> "Account " + who + " is disabled or locked in the domain.";
            case KDC_ERR_KEY_EXPIRED -> "The password of account " + who + " has expired.";
            default -> "Kerberos login as " + who + " at domain controller " + kdc + " failed: " + e.getMessage();
        };
    }

    /** Forgets every login, for tests. */
    static void clear() {
        LOGINS.clear();
        RepeatedWarnings.clear();
    }
}
