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

    @Test
    void theSqlServerDriversConnectionIdDoesNotMakeEachFailureNew() {
        assertTrue(RepeatedWarnings.shouldLog("db", "Login failed for user 'CORP\\svc'. ClientConnectionId:17d93aa0-0ac8-46f1-a9a5-dc6b2005c09d", NOW));
        assertFalse(RepeatedWarnings.shouldLog("db", "Login failed for user 'CORP\\svc'. ClientConnectionId:0a1b2c3d-1111-2222-3333-444455556666", NOW.plusSeconds(1)));
    }

    @Test
    void itRemembersABoundedNumberOfWarnings() {
        for (int i = 0; i < RepeatedWarnings.MAX_REMEMBERED + 50; i++) {
            RepeatedWarnings.shouldLog("db-" + i, "failure", NOW);
        }
        assertTrue(RepeatedWarnings.size() <= RepeatedWarnings.MAX_REMEMBERED, "remembers " + RepeatedWarnings.size());

        // Once their quiet period is over, old ones go first
        RepeatedWarnings.shouldLog("db-new", "failure", NOW.plus(RepeatedWarnings.QUIET_FOR).plusSeconds(1));
        assertTrue(RepeatedWarnings.size() < 100, "remembers " + RepeatedWarnings.size());
    }
}
