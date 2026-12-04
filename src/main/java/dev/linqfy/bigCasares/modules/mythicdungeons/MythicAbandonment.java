package dev.linqfy.bigCasares.modules.mythicdungeons;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Un jefe mitico sin nadie cerca durante {@code timeout} se va solo: asi un jefe abandonado (todos se fueron o
 * murieron y el chunk sigue cargado por otro motivo) no deja el altar trabado para siempre. Sin servidor.
 */
final class MythicAbandonment {

    /** Cuanto puede quedarse un jefe sin ningun jugador cerca. */
    static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(3);

    private final Duration timeout;
    private Instant lastSeen;
    private boolean abandoned;

    MythicAbandonment(Duration timeout) {
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** Anota si hay alguien; {@code true} una sola vez, cuando el jefe lleva {@code timeout} solo. */
    boolean observe(Instant now, boolean anyonePresent) {
        Objects.requireNonNull(now, "now");
        if (abandoned) {
            return false;
        }
        if (anyonePresent || lastSeen == null) {
            lastSeen = now;
            return false;
        }
        if (Duration.between(lastSeen, now).compareTo(timeout) >= 0) {
            abandoned = true;
            return true;
        }
        return false;
    }
}
