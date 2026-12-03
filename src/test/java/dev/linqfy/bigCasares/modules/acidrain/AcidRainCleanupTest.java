package dev.linqfy.bigCasares.modules.acidrain;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AcidRainCleanupTest {

    @Test
    void cleanupRemovesStormTemporaryState() {
        Instant now = Instant.parse("2026-08-07T12:00:00Z");
        AcidRainStormService service = new AcidRainStormService(AcidRainSettings.safeDefaults(), Clock.fixed(now, ZoneOffset.UTC));

        service.startNow(AcidRainLevel.ACID, now);
        service.contaminate(new AcidRainContamination("player-1", 1.0, now.plusSeconds(30)));

        service.shutdown();

        assertEquals(AcidRainState.INACTIVE, service.snapshot(now).state());
        assertEquals(0, service.temporaryStateCount());
    }
}
