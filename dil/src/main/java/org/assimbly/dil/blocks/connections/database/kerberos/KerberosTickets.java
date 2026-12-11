package org.assimbly.dil.blocks.connections.database.kerberos;

import org.apache.kerby.kerberos.kerb.type.KerberosTime;
import org.apache.kerby.kerberos.kerb.type.base.HostAddress;
import org.apache.kerby.kerberos.kerb.type.base.HostAddresses;
import org.apache.kerby.kerberos.kerb.type.kdc.EncKdcRepPart;
import org.apache.kerby.kerberos.kerb.type.ticket.KrbTicket;

import javax.security.auth.kerberos.KerberosPrincipal;
import javax.security.auth.kerberos.KerberosTicket;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Date;
import java.util.List;

/**
 * Turns tickets Kerby obtained into the JDK's {@link KerberosTicket}, the form the JDK's Kerberos
 * (GSS-API), and so the SQL Server driver, finds in a {@link javax.security.auth.Subject}.
 */
final class KerberosTickets {

    // Why: the JDK numbers ticket flags as Kerberos does, bit 0 being the most significant
    private static final int FLAG_COUNT = 32;
    private static final int FORWARDABLE = 1;

    private KerberosTickets() {
    }

    /**
     * The JDK form of a ticket, for {@code client}.
     *
     * <p>The forwardable flag is left out: the SQL Server driver asks to delegate credentials, and
     * the JDK would then ask the KDC for a forwarded ticket itself, through the JVM-wide Kerberos
     * configuration this connection does not use. Delegation is not needed to log in.
     */
    static KerberosTicket toJdk(KrbTicket ticket, String client) {
        byte[] encoded;
        try {
            encoded = ticket.getTicket().encode();
        } catch (IOException e) {
            throw new IllegalStateException("A Kerberos ticket could not be encoded", e);
        }
        EncKdcRepPart part = ticket.getEncKdcRepPart();
        String server = ticket.getTicket().getSname().getName() + "@" + ticket.getTicket().getRealm();

        boolean[] flags = flags(part.getFlags().getFlags());
        flags[FORWARDABLE] = false;

        return new KerberosTicket(
                encoded,
                new KerberosPrincipal(client, KerberosPrincipal.KRB_NT_PRINCIPAL),
                new KerberosPrincipal(server, KerberosPrincipal.KRB_NT_PRINCIPAL),
                ticket.getSessionKey().getKeyData(),
                ticket.getSessionKey().getKeyType().getValue(),
                flags,
                date(part.getAuthTime()),
                date(part.getStartTime()),
                date(part.getEndTime()),
                date(part.getRenewTill()),
                addresses(part.getCaddr()));
    }

    static boolean[] flags(int value) {
        boolean[] flags = new boolean[FLAG_COUNT];
        for (int bit = 0; bit < FLAG_COUNT; bit++) {
            flags[bit] = (value & (0x80000000 >>> bit)) != 0;
        }
        return flags;
    }

    private static Date date(KerberosTime time) {
        return time == null ? null : new Date(time.getTime());
    }

    private static InetAddress[] addresses(HostAddresses hostAddresses) {
        if (hostAddresses == null) {
            return null;
        }
        List<HostAddress> elements = hostAddresses.getElements();
        if (elements == null || elements.isEmpty()) {
            return null;
        }
        InetAddress[] addresses = new InetAddress[elements.size()];
        for (int i = 0; i < addresses.length; i++) {
            try {
                addresses[i] = InetAddress.getByAddress(elements.get(i).getAddress());
            } catch (UnknownHostException e) {
                throw new IllegalStateException("A Kerberos ticket has an invalid client address", e);
            }
        }
        return addresses;
    }
}
