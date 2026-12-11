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

/**
 * Where a realm's KDC (in Active Directory: a domain controller) answers: the host given in the
 * connection, or else the one the realm's DNS {@code _kerberos._tcp} SRV record names.
 */
record KdcAddress(String host, int port) {

    static final int DEFAULT_PORT = 88;

    /** The KDC for a realm: {@code configured} as {@code host} or {@code host:port}, or found through DNS when null. */
    static KdcAddress locate(String realm, String configured) {
        if (configured != null) {
            return parse(configured);
        }
        List<KdcAddress> found = lookup(realm);
        if (found.isEmpty()) {
            throw new IllegalArgumentException("No domain controller found for realm " + realm
                    + " through DNS (_kerberos._tcp." + realm.toLowerCase(Locale.ROOT)
                    + "). Fill in the KDC host.");
        }
        return found.getFirst();
    }

    static KdcAddress parse(String value) {
        String text = value.strip();
        // Why: an IPv6 address has colons of its own; only [address]:port carries a port
        if (text.startsWith("[")) {
            int close = text.indexOf(']');
            String host = text.substring(1, close);
            String rest = text.substring(close + 1);
            return new KdcAddress(host, rest.startsWith(":") ? port(rest.substring(1), value) : DEFAULT_PORT);
        }
        int colon = text.lastIndexOf(':');
        if (colon > 0 && text.indexOf(':') == colon) {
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
