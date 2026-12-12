package dev.linqfy.bigCasares.modules.mythicdungeons;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MythicAbandonmentTest {

    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void aBossAloneForTheTimeoutLeavesOnce() {
        MythicAbandonment abandonment = new MythicAbandonment(Duration.ofMinutes(3));
        assertFalse(abandonment.observe(START, true));
        assertFalse(abandonment.observe(START.plusSeconds(60), false));
        assertFalse(abandonment.observe(START.plusSeconds(179), false));
        assertTrue(abandonment.observe(START.plusSeconds(180), false));
        assertFalse(abandonment.observe(START.plusSeconds(300), false));
    }

    @Test
    void anyoneComingBackResetsTheClock() {
        MythicAbandonment abandonment = new MythicAbandonment(Duration.ofMinutes(3));
        assertFalse(abandonment.observe(START, false));
        assertFalse(abandonment.observe(START.plusSeconds(170), true));
        assertFalse(abandonment.observe(START.plusSeconds(340), false));
        assertTrue(abandonment.observe(START.plusSeconds(350), false));
        assertThrows(IllegalArgumentException.class, () -> new MythicAbandonment(Duration.ZERO));
    }
}
