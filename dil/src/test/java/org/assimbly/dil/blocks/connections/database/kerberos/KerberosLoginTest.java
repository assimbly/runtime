package org.assimbly.dil.blocks.connections.database.kerberos;

import org.apache.kerby.kerberos.kerb.server.SimpleKdcServer;
import org.ietf.jgss.GSSContext;
import org.ietf.jgss.GSSCredential;
import org.ietf.jgss.GSSManager;
import org.ietf.jgss.GSSName;
import org.ietf.jgss.Oid;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.security.auth.Subject;
import javax.security.auth.kerberos.KerberosPrincipal;
import javax.security.auth.kerberos.KerberosTicket;
import javax.security.auth.kerberos.KeyTab;
import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Logs in at an in-process KDC with a keytab, then checks that the JDK's own Kerberos (GSS-API,
 * which the SQL Server driver uses) authenticates to a service with those tickets alone: no
 * {@code krb5.conf}, no JAAS configuration and no Kerberos system property.
 */
class KerberosLoginTest {

    private static final String REALM = "CORP.EXAMPLE.TEST";
    private static final String CLIENT = "svc_flux@" + REALM;
    private static final String SERVICE = "MSSQLSvc/sqlsrv01.corp.example.test:1433@" + REALM;
    private static final String OTHER_SERVICE = "MSSQLSvc/sqlsrv02.corp.example.test:1433@" + REALM;
    private static final String UNKNOWN_SERVICE = "MSSQLSvc/nowhere.corp.example.test:1433@" + REALM;
    private static final Oid KERBEROS;

    static {
        try {
            KERBEROS = new Oid("1.2.840.113554.1.2.2");
        } catch (org.ietf.jgss.GSSException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static SimpleKdcServer kdc;
    private static Path workDir;
    private static int kdcPort;
    private static byte[] clientKeytab;
    private static File serviceKeytab;

    @BeforeAll
    static void startKdc() throws Exception {
        assertNull(System.getProperty("java.security.krb5.conf"), "the test must run without a JVM-wide krb5.conf");

        workDir = Files.createTempDirectory("kerberos-login-test");
        kdcPort = freePort();
        kdc = new SimpleKdcServer();
        kdc.setWorkDir(workDir.toFile());
        kdc.setKdcRealm(REALM);
        kdc.setKdcHost("localhost");
        kdc.setAllowUdp(false);
        kdc.setAllowTcp(true);
        kdc.setKdcTcpPort(kdcPort);
        kdc.init();
        kdc.start();

        kdc.createPrincipal(CLIENT);
        kdc.createPrincipal(SERVICE);
        kdc.createPrincipal(OTHER_SERVICE);
        File clientKeytabFile = workDir.resolve("svc_flux.keytab").toFile();
        kdc.exportPrincipal(CLIENT, clientKeytabFile);
        clientKeytab = Files.readAllBytes(clientKeytabFile.toPath());
        serviceKeytab = workDir.resolve("sql.keytab").toFile();
        kdc.exportPrincipal(SERVICE, serviceKeytab);
    }

    @AfterAll
    static void stopKdc() throws Exception {
        if (kdc != null) {
            kdc.stop();
        }
    }

    @AfterEach
    void forgetLogins() {
        KerberosLogin.clear();
        KerberosLogin.kdcConnectTimeoutMillis = 5_000;
        KerberosLogin.retryAfterFailure = java.time.Duration.ofSeconds(30);
        KerberosLogin.dnsLookup = KdcAddress::lookup;
    }

    @Test
    void theSubjectHoldsTheAccountsTicketsForTheService() throws Exception {
        Subject subject = KerberosLogin.of(settings()).subject(SERVICE);

        Set<KerberosTicket> tickets = subject.getPrivateCredentials(KerberosTicket.class);
        assertEquals(2, tickets.size());
        assertTrue(tickets.stream().anyMatch(t -> t.getServer().getName().equals("krbtgt/" + REALM + "@" + REALM)));
        assertTrue(tickets.stream().anyMatch(t -> t.getServer().getName().equals(SERVICE)));
        assertTrue(tickets.stream().allMatch(t -> t.getClient().getName().equals(CLIENT)));
        assertTrue(tickets.stream().noneMatch(KerberosTicket::isForwardable),
                "a forwardable ticket would make the JDK ask the KDC for delegation itself");
    }

    @Test
    void theJdkAuthenticatesToTheServiceWithTheseTicketsAlone() throws Exception {
        Subject client = KerberosLogin.of(settings()).subject(SERVICE);
        GSSManager manager = GSSManager.getInstance();

        // The client side, as the SQL Server driver does it: a credential from the current subject, then a context
        GSSContext initiator = Subject.callAs(client, () -> {
            GSSCredential credential = manager.createCredential(null, GSSCredential.DEFAULT_LIFETIME, KERBEROS,
                    GSSCredential.INITIATE_ONLY);
            GSSContext context = manager.createContext(manager.createName(SERVICE, null), KERBEROS, credential,
                    GSSContext.DEFAULT_LIFETIME);
            context.requestMutualAuth(true);
            context.requestCredDeleg(true);
            context.requestInteg(true);
            return context;
        });

        // The service side, with its own keytab
        KerberosPrincipal servicePrincipal = new KerberosPrincipal(SERVICE);
        Subject service = new Subject(false, Set.of(servicePrincipal), Set.of(),
                Set.of(KeyTab.getInstance(servicePrincipal, serviceKeytab)));
        GSSContext acceptor = Subject.callAs(service, () -> manager.createContext(
                manager.createCredential(manager.createName(SERVICE, null), GSSCredential.INDEFINITE_LIFETIME,
                        KERBEROS, GSSCredential.ACCEPT_ONLY)));

        byte[] request = Subject.callAs(client, () -> initiator.initSecContext(new byte[0], 0, 0));
        byte[] reply = Subject.callAs(service, () -> acceptor.acceptSecContext(request, 0, request.length));
        Subject.callAs(client, () -> initiator.initSecContext(reply, 0, reply.length));

        assertTrue(initiator.isEstablished());
        assertTrue(acceptor.isEstablished());
        assertEquals(CLIENT, acceptor.getSrcName().toString());
        assertFalse(acceptor.getCredDelegState());
    }

    /**
     * Two domains with the same realm and account names but their own keys, like two customers with a
     * CORP.LOCAL domain. Both logins are set up before either logs in, as flows restored at startup are:
     * each must still reach its own KDC (Kerby's client options are JVM-wide, so they must not carry the KDC).
     */
    @Test
    void loginsToDomainsWithTheSameRealmReachTheirOwnKdc() throws Exception {
        Path otherWorkDir = Files.createTempDirectory("kerberos-login-test-other");
        int otherPort = freePort();
        SimpleKdcServer otherKdc = new SimpleKdcServer();
        otherKdc.setWorkDir(otherWorkDir.toFile());
        otherKdc.setKdcRealm(REALM);
        otherKdc.setKdcHost("localhost");
        otherKdc.setAllowUdp(false);
        otherKdc.setAllowTcp(true);
        otherKdc.setKdcTcpPort(otherPort);
        otherKdc.init();
        otherKdc.start();
        try {
            otherKdc.createPrincipal(CLIENT);
            otherKdc.createPrincipal(SERVICE);
            File otherKeytab = otherWorkDir.resolve("svc_flux.keytab").toFile();
            otherKdc.exportPrincipal(CLIENT, otherKeytab);
            KerberosSettings other = KerberosSettings.of(CLIENT,
                    Base64.getEncoder().encodeToString(Files.readAllBytes(otherKeytab.toPath())),
                    "localhost:" + otherPort, null);

            KerberosLogin first = KerberosLogin.of(settings());
            KerberosLogin second = KerberosLogin.of(other);

            // The login set up first logs in first: with a JVM-wide KDC it would reach the other domain and be refused
            assertEquals(2, first.subject(SERVICE).getPrivateCredentials(KerberosTicket.class).size());
            assertEquals(2, second.subject(SERVICE).getPrivateCredentials(KerberosTicket.class).size());
        } finally {
            otherKdc.stop();
        }
    }

    @Test
    void connectionsWithTheSameAccountShareOneLogin() {
        assertSame(KerberosLogin.of(settings()), KerberosLogin.of(settings()));
    }

    @Test
    void anUnknownServiceIsReportedAsAnUnregisteredSpn() {
        String unknown = "MSSQLSvc/other.corp.example.test:1433@" + REALM;

        KerberosLoginException e = assertThrows(KerberosLoginException.class,
                () -> KerberosLogin.of(settings()).subject(unknown));

        assertTrue(e.getMessage().contains("is not registered in the domain"), e.getMessage());
    }

    /**
     * 10.255.255.1 is not routed: a connection to it gets no answer, like a firewalled domain controller.
     * Kerby connects without a timeout, so without the check outside the lock this held every other login
     * for over a minute (measured: 75 s on macOS).
     */
    @Test
    void aLoginToAnUnreachableKdcDoesNotHoldUpOtherLogins() throws Exception {
        KerberosLogin.kdcConnectTimeoutMillis = 1_000;
        KerberosSettings dropped = KerberosSettings.of(CLIENT, Base64.getEncoder().encodeToString(clientKeytab),
                "10.255.255.1:88", null);

        java.util.concurrent.CompletableFuture<Throwable> stuck = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                KerberosLogin.of(dropped).subject(SERVICE);
                return null;
            } catch (KerberosLoginException e) {
                return e;
            }
        });
        Thread.sleep(100);
        long started = System.nanoTime();
        KerberosLogin.of(settings()).subject(SERVICE);
        long millis = (System.nanoTime() - started) / 1_000_000;

        assertTrue(millis < 900, "the healthy login waited " + millis + " ms");
        Throwable failure = stuck.get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertTrue(failure != null && failure.getMessage().contains("domain controller 10.255.255.1:88"), String.valueOf(failure));
    }

    @Test
    void aFailedLoginAnswersWithItsFailureUntilThePauseEnds() throws Exception {
        KerberosLogin.retryAfterFailure = java.time.Duration.ofMillis(500);
        KerberosSettings refused = KerberosSettings.of(CLIENT, Base64.getEncoder().encodeToString(clientKeytab),
                "localhost:" + freePort(), null);
        KerberosLogin login = KerberosLogin.of(refused);

        KerberosLoginException first = assertThrows(KerberosLoginException.class, () -> login.subject(SERVICE));
        KerberosLoginException again = assertThrows(KerberosLoginException.class, () -> login.subject(SERVICE));
        assertEquals(first.getMessage(), again.getMessage());
        assertTrue(again.getCause() == first, "the second attempt went to the KDC again");

        Thread.sleep(600);
        KerberosLoginException retried = assertThrows(KerberosLoginException.class, () -> login.subject(SERVICE));
        assertTrue(retried != first && retried.getCause() != first, "after the pause the login tries again");
    }

    /** Kerby looks a realm's KDCs up for each request and warns "Cannot get kdc for realm" when it has none. */
    @Test
    void eachClientKnowsItsRealmsKdc() throws Exception {
        org.apache.kerby.kerberos.kerb.client.KrbClient client = KerberosLogin.client(REALM, new KdcAddress("dc01.corp.example.test", 1088));
        org.apache.kerby.kerberos.kerb.client.KrbClient other = KerberosLogin.client("OTHER.EXAMPLE.TEST", new KdcAddress("::1", 88));

        assertEquals(java.util.List.of("dc01.corp.example.test:1088"),
                org.apache.kerby.kerberos.kerb.client.ClientUtil.getKDCList(REALM, client.getSetting()));
        assertEquals(java.util.List.of("[::1]:88"),
                org.apache.kerby.kerberos.kerb.client.ClientUtil.getKDCList("OTHER.EXAMPLE.TEST", other.getSetting()));
    }

    /** One database's unregistered SPN must not stop the account's other databases, nor a ticket it already has. */
    @Test
    void aFailedServiceTicketBlocksNeitherACachedTicketNorAnotherDatabase() throws Exception {
        KerberosLogin login = KerberosLogin.of(settings());
        login.subject(SERVICE);

        KerberosLoginException unknown = assertThrows(KerberosLoginException.class, () -> login.subject(UNKNOWN_SERVICE));
        assertTrue(unknown.getMessage().contains("is not registered in the domain"), unknown.getMessage());

        assertEquals(2, login.subject(SERVICE).getPrivateCredentials(KerberosTicket.class).size());
        assertEquals(2, login.subject(OTHER_SERVICE).getPrivateCredentials(KerberosTicket.class).size());
        // The unknown one still answers with its own failure during the pause
        KerberosLoginException again = assertThrows(KerberosLoginException.class, () -> login.subject(UNKNOWN_SERVICE));
        assertTrue(again.getCause() == unknown);
    }

    /** A connection test neither gets a failure the flows had nor leaves one, nor stays in the cache. */
    @Test
    void aConnectionTestHasALoginOfItsOwn() throws IOException {
        KerberosSettings refused = KerberosSettings.of(CLIENT, Base64.getEncoder().encodeToString(clientKeytab),
                "localhost:" + freePort(), null);

        KerberosLoginException tested = assertThrows(KerberosLoginException.class,
                () -> KerberosLogin.uncached(refused).subject(SERVICE));
        assertFalse(KerberosLogin.isCached(refused));

        KerberosLoginException flow = assertThrows(KerberosLoginException.class,
                () -> KerberosLogin.of(refused).subject(SERVICE));
        assertTrue(flow != tested && flow.getCause() != tested, "the flow went to the KDC itself");

        KerberosLoginException retest = assertThrows(KerberosLoginException.class,
                () -> KerberosLogin.uncached(refused).subject(SERVICE));
        assertTrue(retest.getCause() != flow, "a new test doesn't get the flow's failure back");
    }

    @Test
    void aLoginNotUsedForAnHourIsDroppedFromTheCache() {
        KerberosSettings settings = settings();
        KerberosLogin.of(settings);
        assertTrue(KerberosLogin.isCached(settings));

        KerberosLogin.evictIdle(java.time.Instant.now().plus(java.time.Duration.ofMinutes(30)));
        assertTrue(KerberosLogin.isCached(settings));

        KerberosLogin.clear(); // lets the next eviction run now
        KerberosLogin.of(settings);
        KerberosLogin.evictIdle(java.time.Instant.now().plus(java.time.Duration.ofHours(2)));
        assertFalse(KerberosLogin.isCached(settings));
    }

    /** With no KDC host, a domain controller DNS names that can't be reached is replaced by another one. */
    @Test
    void aDomainControllerFromDnsThatCantBeReachedIsReplacedByAnother() throws Exception {
        int down = freePort();
        KerberosLogin.dnsLookup = realm -> java.util.List.of(new KdcAddress("localhost", down), new KdcAddress("localhost", kdcPort));
        KerberosSettings fromDns = KerberosSettings.of(CLIENT, Base64.getEncoder().encodeToString(clientKeytab), null, null);

        assertEquals(2, KerberosLogin.of(fromDns).subject(SERVICE).getPrivateCredentials(KerberosTicket.class).size());
    }

    @Test
    void noDomainControllerThroughDnsAsksForTheKdcHost() {
        KerberosLogin.dnsLookup = realm -> java.util.List.of();
        KerberosSettings fromDns = KerberosSettings.of(CLIENT, Base64.getEncoder().encodeToString(clientKeytab), null, null);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> KerberosLogin.of(fromDns));
        assertTrue(e.getMessage().contains("Fill in the KDC host"), e.getMessage());
    }

    @Test
    void anUnreachableKdcIsReported() throws IOException {
        KerberosSettings unreachable = KerberosSettings.of(CLIENT, Base64.getEncoder().encodeToString(clientKeytab),
                "localhost:" + freePort(), null);

        KerberosLoginException e = assertThrows(KerberosLoginException.class,
                () -> KerberosLogin.of(unreachable).subject(SERVICE));

        assertTrue(e.getMessage().contains("domain controller localhost:"), e.getMessage());
    }

    @Test
    void theTemporaryKeytabFileIsRemovedAfterTheLogin() throws Exception {
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        long before = countKeytabs(tmp);

        assertNotNull(KerberosLogin.of(settings()).subject(SERVICE));

        assertEquals(before, countKeytabs(tmp));
    }

    @Test
    void theTicketFlagsKeepTheirKerberosBitOrder() {
        // forwardable (bit 1) and renewable (bit 8)
        boolean[] flags = KerberosTickets.flags(0x40000000 | 0x00800000);

        boolean[] expected = new boolean[32];
        expected[1] = true;
        expected[8] = true;
        assertArrayEquals(expected, flags);
    }

    private static KerberosSettings settings() {
        return KerberosSettings.of(CLIENT, Base64.getEncoder().encodeToString(clientKeytab),
                "localhost:" + kdcPort, null);
    }

    private static long countKeytabs(Path dir) throws IOException {
        try (var files = Files.list(dir)) {
            return files.filter(f -> f.getFileName().toString().startsWith("assimbly-")
                    && f.getFileName().toString().endsWith(".keytab")).count();
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
