package org.assimbly.dil.blocks.connections.database.kerberos;

import org.apache.kerby.kerberos.kerb.keytab.Keytab;
import org.apache.kerby.kerberos.kerb.keytab.KeytabEntry;
import org.apache.kerby.kerberos.kerb.type.KerberosTime;
import org.apache.kerby.kerberos.kerb.type.base.EncryptionKey;
import org.apache.kerby.kerberos.kerb.type.base.EncryptionType;
import org.apache.kerby.kerberos.kerb.type.base.PrincipalName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KerberosSettingsTest {

    private static final String PRINCIPAL = "svc_flux@CORP.EXAMPLE.COM";

    @Test
    void theRealmIsThePartAfterTheAt() {
        assertEquals("CORP.EXAMPLE.COM", settings(PRINCIPAL, null, null).realm());
    }

    @Test
    void theServicePrincipalUsesTheHostAndTheRealm() {
        assertEquals("MSSQLSvc/sql.example.com:1433@CORP.EXAMPLE.COM",
                settings(PRINCIPAL, null, null).servicePrincipal("SQL.example.com", "1433"));
    }

    @Test
    void theSpnHostReplacesTheConnectionsHost() {
        assertEquals("MSSQLSvc/sqlsrv01.corp.example.com:1433@CORP.EXAMPLE.COM",
                settings(PRINCIPAL, null, "sqlsrv01.corp.example.com").servicePrincipal("10.0.0.5", "1433"));
    }

    @Test
    void emptyOptionalValuesCountAsNotGiven() {
        KerberosSettings settings = settings(PRINCIPAL, " ", "undefined");

        assertNull(settings.kdcHost());
        assertNull(settings.spnHost());
    }

    @Test
    void aKeytabReadAsADataUrlIsAccepted() throws IOException {
        String dataUrl = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(keytab(PRINCIPAL));

        assertEquals(PRINCIPAL, KerberosSettings.of(PRINCIPAL, dataUrl, null, null).principal());
    }

    @Test
    void aPrincipalWithoutRealmIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> KerberosSettings.of("svc_flux", base64Keytab(PRINCIPAL), null, null));

        assertTrue(e.getMessage().contains("has no realm"), e.getMessage());
    }

    @Test
    void aKeytabWithoutThePrincipalIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> KerberosSettings.of(PRINCIPAL, base64Keytab("other@CORP.EXAMPLE.COM"), null, null));

        assertEquals("The keytab has no key for principal 'svc_flux@CORP.EXAMPLE.COM'. It has: other@CORP.EXAMPLE.COM.",
                e.getMessage());
    }

    @Test
    void somethingElseThanAKeytabIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> KerberosSettings.of(PRINCIPAL, Base64.getEncoder().encodeToString("hello".getBytes()), null, null));

        assertTrue(e.getMessage().startsWith("The keytab file can't be read"), e.getMessage());
    }

    @Test
    void missingValuesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> KerberosSettings.of(" ", base64Keytab(PRINCIPAL), null, null));
        assertThrows(IllegalArgumentException.class, () -> KerberosSettings.of(PRINCIPAL, "", null, null));
    }

    @Test
    void aReplacedKeytabIsANewLogin() {
        KerberosSettings first = settings(PRINCIPAL, "dc01:88", null);
        KerberosSettings second = KerberosSettings.of(PRINCIPAL, base64Keytab(PRINCIPAL), "dc01:88", null);

        assertNotEquals(first.loginKey(), second.loginKey());
    }

    @Test
    void theKeytabStaysOutOfToString() {
        String text = settings(PRINCIPAL, null, null).toString();

        assertTrue(text.contains(PRINCIPAL));
        assertFalse(text.contains("keytab="));
    }

    @Test
    void kdcAddressesTakeAnOptionalPort() {
        assertEquals(new KdcAddress("dc01.corp.example.com", 88), KdcAddress.parse("dc01.corp.example.com"));
        assertEquals(new KdcAddress("dc01.corp.example.com", 8888), KdcAddress.parse("dc01.corp.example.com:8888"));
        assertEquals(new KdcAddress("2001:db8::1", 88), KdcAddress.parse("[2001:db8::1]"));
        assertEquals(new KdcAddress("2001:db8::1", 750), KdcAddress.parse("[2001:db8::1]:750"));
        assertThrows(IllegalArgumentException.class, () -> KdcAddress.parse("dc01:http"));
    }

    private static KerberosSettings settings(String principal, String kdcHost, String spnHost) {
        return KerberosSettings.of(principal, base64Keytab(principal), kdcHost, spnHost);
    }

    private static String base64Keytab(String principal) {
        try {
            return Base64.getEncoder().encodeToString(keytab(principal));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A keytab with a random AES key for {@code principal}, as ktpass or kadmin would export it. */
    private static byte[] keytab(String principal) throws IOException {
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        Keytab keytab = new Keytab();
        keytab.addEntry(new KeytabEntry(new PrincipalName(principal), KerberosTime.now(), 1,
                new EncryptionKey(EncryptionType.AES256_CTS_HMAC_SHA1_96, key, 1)));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        keytab.store(out);
        return out.toByteArray();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"svc@CORP.TEST }", "svc@CORP TEST", "svc@CORP.TEST{", "svc@.CORP"})
    void aRealmAKrb5ConfCantTakeIsRefused(String principal) {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> KerberosSettings.of(principal, "BQI=", null, null));
    }

    @org.junit.jupiter.api.Test
    void aRealmWithALineBreakIsRefused() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> KerberosSettings.of("svc@CORP.TEST\n[realms]", "BQI=", null, null));
    }
}
