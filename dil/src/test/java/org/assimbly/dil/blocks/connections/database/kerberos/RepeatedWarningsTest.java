package org.assimbly.dil.blocks.connections.database.kerberos;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RepeatedWarningsTest {

    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");

    @AfterEach
    void forget() {
        RepeatedWarnings.clear();
    }

    @Test
    void theSameFailureOfTheSameConnectionIsLoggedOncePerQuietPeriod() {
        assertTrue(RepeatedWarnings.shouldLog("login-a", "keytab not accepted", NOW));
        assertFalse(RepeatedWarnings.shouldLog("login-a", "keytab not accepted", NOW.plusSeconds(30)));
        assertFalse(RepeatedWarnings.shouldLog("login-a", "keytab not accepted",
                NOW.plus(RepeatedWarnings.QUIET_FOR).minusSeconds(1)));
        assertTrue(RepeatedWarnings.shouldLog("login-a", "keytab not accepted", NOW.plus(RepeatedWarnings.QUIET_FOR)));
    }

    @Test
    void anotherFailureOrAnotherConnectionIsLoggedRightAway() {
        assertTrue(RepeatedWarnings.shouldLog("login-a", "keytab not accepted", NOW));
        assertTrue(RepeatedWarnings.shouldLog("login-a", "domain controller can't be reached", NOW));
        assertTrue(RepeatedWarnings.shouldLog("login-b", "keytab not accepted", NOW));
    }
}
