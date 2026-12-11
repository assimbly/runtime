package org.assimbly.dil.blocks.connections.database.kerberos;

import java.sql.SQLInvalidAuthorizationSpecException;

/** A Kerberos login that failed, with a message for the person who set up the connection. */
public class KerberosLoginException extends SQLInvalidAuthorizationSpecException {

    public KerberosLoginException(String message, Throwable cause) {
        super(message, cause);
    }
}
