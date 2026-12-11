package org.assimbly.dil.blocks.connections.database.kerberos;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Decides whether a Windows authentication failure is worth a warning in the log: a flow tries again
 * on every message, so the same failure of the same connection is logged once per quiet period.
 */
final class RepeatedWarnings {

    static final Duration QUIET_FOR = Duration.ofMinutes(5);
    /** Above this many remembered warnings the expired ones are dropped, and if that isn't enough, all. */
    static final int MAX_REMEMBERED = 1_000;

    /** The SQL Server driver ends most messages with an id of its own, different on every attempt. */
    private static final Pattern CONNECTION_ID = Pattern.compile("\\s*ClientConnectionId:\\s*[0-9A-Fa-f-]+");

    private static final Map<String, Instant> LAST_LOGGED = new ConcurrentHashMap<>();

    private RepeatedWarnings() {
    }

    /** Whether to log {@code message} for {@code source} now: not when it was logged less than {@link #QUIET_FOR} ago. */
    static boolean shouldLog(String source, String message, Instant now) {
        if (LAST_LOGGED.size() >= MAX_REMEMBERED) {
            LAST_LOGGED.values().removeIf(last -> !now.isBefore(last.plus(QUIET_FOR)));
            if (LAST_LOGGED.size() >= MAX_REMEMBERED) {
                LAST_LOGGED.clear();
            }
        }
        String key = source + '\u0000' + normalized(message);
        boolean[] log = {false};
        LAST_LOGGED.compute(key, (k, last) -> {
            if (last == null || !now.isBefore(last.plus(QUIET_FOR))) {
                log[0] = true;
                return now;
            }
            return last;
        });
        return log[0];
    }

    /** The message without what differs between attempts that fail the same way. */
    static String normalized(String message) {
        return message == null ? "" : CONNECTION_ID.matcher(message).replaceAll("").strip();
    }

    static int size() {
        return LAST_LOGGED.size();
    }

    static void clear() {
        LAST_LOGGED.clear();
    }
}
