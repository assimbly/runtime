package org.assimbly.dil.blocks.connections.database.kerberos;

import org.apache.kerby.kerberos.kerb.keytab.Keytab;
import org.apache.kerby.kerberos.kerb.type.base.PrincipalName;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The Windows authentication (Kerberos) settings of one database connection: the service account's
 * principal and keytab, and where its domain controller and the database's service principal are.
 *
 * <p>Everything is per connection, held in memory: nothing goes into the JVM-wide Kerberos
 * configuration ({@code krb5.conf}) or JAAS configuration, so connections to different domains,
 * even of different tenants with the same realm name, do not affect each other.
 *
 * @param principal the account, with its realm: {@code svc_flux@CORP.EXAMPLE.COM}
 * @param keytab the keytab file's bytes
 * @param kdcHost the domain controller as {@code host} or {@code host:port}; null to find it through DNS
 * @param spnHost the database server's name as registered in Active Directory; null to use the connection's host
 */
public record KerberosSettings(String principal, byte[] keytab, String kdcHost, String spnHost) {

    private static final String DATA_URL_MARKER = ";base64,";

    public KerberosSettings {
        kdcHost = blankToNull(kdcHost);
        spnHost = blankToNull(spnHost);
    }

    /** A realm as Active Directory names one: its DNS domain in capitals. */
    static final Pattern REALM = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?");

    /**
     * The settings from a connection's keys. The keytab comes as base64, possibly as a data URL the
     * way a browser reads a file. Fails with a message for the user when a value is missing or the
     * keytab holds no key for the principal.
     */
    public static KerberosSettings of(String principal, String keytabBase64, String kdcHost, String spnHost) {
        if (isBlank(principal)) {
            throw new IllegalArgumentException("Windows authentication needs a principal.");
        }
        String trimmedPrincipal = principal.strip();
        int at = trimmedPrincipal.lastIndexOf('@');
        if (at <= 0 || at == trimmedPrincipal.length() - 1) {
            throw new IllegalArgumentException("Principal '" + trimmedPrincipal
                    + "' has no realm: write it as account@REALM, for example svc_flux@CORP.EXAMPLE.COM.");
        }
        if (!REALM.matcher(trimmedPrincipal.substring(at + 1)).matches()) {
            throw new IllegalArgumentException("Principal '" + trimmedPrincipal
                    + "' has an invalid realm: use letters, digits, dots and dashes, for example CORP.EXAMPLE.COM.");
        }
        if (isBlank(keytabBase64)) {
            throw new IllegalArgumentException("Windows authentication needs a keytab file.");
        }

        byte[] keytab = decode(keytabBase64);
        KerberosSettings settings = new KerberosSettings(trimmedPrincipal, keytab, kdcHost, spnHost);
        settings.checkKeytabHasPrincipal();
        return settings;
    }

    /** The realm: the part of the principal after its last {@code @}. */
    public String realm() {
        return principal.substring(principal.lastIndexOf('@') + 1);
    }

    /**
     * The database's service principal, {@code MSSQLSvc/host:port@REALM}, with the realm given so
     * neither the driver nor the JDK has to look it up in a Kerberos configuration.
     */
    public String servicePrincipal(String host, String port) {
        String serverHost = spnHost != null ? spnHost : host;
        return "MSSQLSvc/" + serverHost.toLowerCase(Locale.ROOT) + ":" + port + "@" + realm();
    }

    /**
     * Identifies one login: the same account, keytab and domain controller share one, however many
     * connections use them; a replaced keytab gets a new one.
     */
    String loginKey() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(principal.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(String.valueOf(kdcHost).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(keytab);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void checkKeytabHasPrincipal() {
        List<PrincipalName> principals;
        try {
            principals = Keytab.loadKeytab(new ByteArrayInputStream(keytab)).getPrincipals();
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("The keytab file can't be read: it is not a keytab or it is damaged.");
        }
        boolean found = principals.stream().anyMatch(name -> name.getName().equalsIgnoreCase(principal));
        if (!found) {
            throw new IllegalArgumentException("The keytab has no key for principal '" + principal + "'. It has: "
                    + String.join(", ", principals.stream().map(PrincipalName::getName).distinct().toList()) + ".");
        }
    }

    private static byte[] decode(String keytabBase64) {
        String data = keytabBase64.strip();
        int marker = data.indexOf(DATA_URL_MARKER);
        if (data.startsWith("data:") && marker > 0) {
            data = data.substring(marker + DATA_URL_MARKER.length());
        }
        try {
            return Base64.getMimeDecoder().decode(data);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("The keytab file can't be read: it is not valid base64.");
        }
    }

    private static String blankToNull(String value) {
        return isBlank(value) || value.strip().equals("undefined") ? null : value.strip();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    // Why: the keytab is a credential; keep it out of logs and exception messages
    @Override
    public String toString() {
        return "KerberosSettings[principal=" + principal + ", kdcHost=" + kdcHost + ", spnHost=" + spnHost + "]";
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof KerberosSettings that && loginKey().equals(that.loginKey())
                && java.util.Objects.equals(spnHost, that.spnHost);
    }

    @Override
    public int hashCode() {
        return loginKey().hashCode();
    }
}
