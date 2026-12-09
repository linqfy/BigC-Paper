package dev.linqfy.bigCasares.modules.acidrain;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcidRainGearTest {

    @Test
    void maskAndSuitAddTheirProtectionOnTopOfTheArmourUpToFull() {
        assertEquals(0, AcidRainGear.combine(0, false, false), 1e-9);
        assertEquals(35, AcidRainGear.combine(0, true, false), 1e-9);
        assertEquals(40, AcidRainGear.combine(0, false, true), 1e-9);
        assertEquals(75, AcidRainGear.combine(0, true, true), 1e-9);
        assertEquals(85, AcidRainGear.combine(50, true, false), 1e-9);
        assertEquals(100, AcidRainGear.combine(85, true, true), 1e-9);
        assertEquals(40, AcidRainGear.combine(-10, false, true), 1e-9);
    }

    @Test
    void aBootDoesNotStartAStormRightAway() {
        Instant boot = Instant.parse("2026-11-29T12:00:00Z");
        AcidRainSettings settings = AcidRainSettings.safeDefaults()
            .withAutomatic(new AcidRainAutomaticSettings(true, 100, 60, 60));
        AcidRainStormService service = new AcidRainStormService(settings, Clock.fixed(boot, ZoneOffset.UTC));
        service.deferAutomaticStart(boot);

        assertFalse(service.attemptAutomaticStart(boot.plusSeconds(5), 0).started(),
            "the first window opens one interval after the boot");
        assertTrue(service.attemptAutomaticStart(boot.plusSeconds(60 * 60), 0).started());
    }
}
