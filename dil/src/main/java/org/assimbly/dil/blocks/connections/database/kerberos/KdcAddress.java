package org.assimbly.dil.blocks.connections.database.kerberos;

import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Hashtable;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Where a realm's KDC (in Active Directory: a domain controller) answers: the host given in the
 * connection, or else the one the realm's DNS {@code _kerberos._tcp} SRV record names.
 */
record KdcAddress(String host, int port) {

    static final int DEFAULT_PORT = 88;

    /** A host name, or an IPv4 address. */
    private static final Pattern HOST_NAME = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?");
    /** An IPv6 address, written without its brackets. */
    private static final Pattern IPV6 = Pattern.compile("[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*");

    KdcAddress {
        if (!isValidHost(host)) {
            throw new IllegalArgumentException("KDC host '" + host + "' is not a host name or IP address.");
        }
    }

    /** A host as the KDC host field may hold it: a host name, an IPv4 address or an IPv6 address. */
    static boolean isValidHost(String host) {
        return host != null && (HOST_NAME.matcher(host).matches() || IPV6.matcher(host).matches());
    }

    /**
     * The KDC in {@code value}: {@code host}, {@code host:port}, an IPv6 address, or {@code [address]:port}.
     *
     * @throws IllegalArgumentException when it is none of those
     */
    static KdcAddress parse(String value) {
        String text = value.strip();
        // Why: an IPv6 address has colons of its own; only [address]:port carries a port
        if (text.startsWith("[")) {
            int close = text.indexOf(']');
            if (close < 0) {
                throw new IllegalArgumentException("KDC host '" + value + "' has a '[' without its ']'.");
            }
            String host = text.substring(1, close);
            String rest = text.substring(close + 1);
            if (!rest.isEmpty() && !rest.startsWith(":")) {
                throw new IllegalArgumentException("KDC host '" + value + "' has text after its ']'.");
            }
            return new KdcAddress(host, rest.isEmpty() ? DEFAULT_PORT : port(rest.substring(1), value));
        }
        int colon = text.lastIndexOf(':');
        if (colon >= 0 && text.indexOf(':') == colon) {
            return new KdcAddress(text.substring(0, colon), port(text.substring(colon + 1), value));
        }
        return new KdcAddress(text, DEFAULT_PORT);
    }

    private static int port(String text, String value) {
        try {
            int port = Integer.parseInt(text);
            if (port > 0 && port <= 65535) {
                return port;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new IllegalArgumentException("KDC host '" + value + "' has no valid port.");
    }

    /** The realm's KDCs from its DNS SRV records, lowest priority first. */
    static List<KdcAddress> lookup(String realm) {
        Hashtable<String, String> environment = new Hashtable<>();
        environment.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
        DirContext context = null;
        try {
            context = new InitialDirContext(environment);
            Attributes attributes = context.getAttributes("_kerberos._tcp." + realm.toLowerCase(Locale.ROOT),
                    new String[]{"SRV"});
            Attribute srv = attributes.get("SRV");
            List<String[]> records = new ArrayList<>();
            if (srv != null) {
                NamingEnumeration<?> values = srv.getAll();
                while (values.hasMore()) {
                    // priority weight port target
                    String[] parts = values.next().toString().strip().split("\\s+");
                    if (parts.length == 4) {
                        records.add(parts);
                    }
                }
            }
            return records.stream()
                    .sorted(Comparator.comparingInt(parts -> Integer.parseInt(parts[0])))
                    .filter(parts -> isValidHost(stripDot(parts[3])))
                    .map(parts -> new KdcAddress(stripDot(parts[3]), Integer.parseInt(parts[2])))
                    .toList();
        } catch (NamingException | NumberFormatException e) {
            return List.of();
        } finally {
            if (context != null) {
                try {
                    context.close();
                } catch (NamingException e) {
                    // nothing to release
                }
            }
        }
    }

    private static String stripDot(String host) {
        return host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
    }

    @Override
    public String toString() {
        return host + ":" + port;
    }
}
