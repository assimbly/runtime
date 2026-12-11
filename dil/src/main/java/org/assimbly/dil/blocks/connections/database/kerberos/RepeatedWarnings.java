package org.assimbly.dil.blocks.connections.database.kerberos;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Decides whether a Windows authentication failure is worth a warning in the log: a flow tries again
 * on every message, so the same failure of the same connection is logged once per quiet period.
 */
final class RepeatedWarnings {

    static final Duration QUIET_FOR = Duration.ofMinutes(5);

    private static final Map<String, Instant> LAST_LOGGED = new ConcurrentHashMap<>();

    private RepeatedWarnings() {
    }

    /** Whether to log {@code message} for {@code source} now: not when it was logged less than {@link #QUIET_FOR} ago. */
    static boolean shouldLog(String source, String message, Instant now) {
        String key = source + '\u0000' + message;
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

    static void clear() {
        LAST_LOGGED.clear();
    }
}
