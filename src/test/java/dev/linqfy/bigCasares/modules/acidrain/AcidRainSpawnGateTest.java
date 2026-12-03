package dev.linqfy.bigCasares.modules.acidrain;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcidRainSpawnGateTest {

    @Test
    void aPeacefulWorldIsReportedOnceNotOnEveryAttempt() {
        AcidRainSpawnGate gate = new AcidRainSpawnGate();

        assertTrue(gate.shouldReport("world", false));
        for (int attempt = 0; attempt < 200; attempt++) {
            assertFalse(gate.shouldReport("world", false));
        }
    }

    @Test
    void reportsAgainAfterTheWorldWasAllowedInBetween() {
        AcidRainSpawnGate gate = new AcidRainSpawnGate();
        assertTrue(gate.shouldReport("world", false));
        assertFalse(gate.shouldReport("world", true));
        assertTrue(gate.shouldReport("world", false));
    }

    @Test
    void worldsAreTrackedSeparately() {
        AcidRainSpawnGate gate = new AcidRainSpawnGate();
        assertTrue(gate.shouldReport("world", false));
        assertTrue(gate.shouldReport("world_nether", false));
        assertFalse(gate.shouldReport("world_the_end", true));
    }

    @Test
    void spawnOffsetsStayOnTheRingAroundThePlayer() {
        Random random = new Random(42);
        for (int i = 0; i < 5_000; i++) {
            int[] offset = AcidRainSpawnGate.ringOffset(random, 10, 20);
            double distance = Math.hypot(offset[0], offset[1]);
            // Rounding to whole blocks moves a point by at most ~0.71 blocks.
            assertTrue(distance >= 10 - 0.75, "spawned at arm's length: " + distance);
            assertTrue(distance <= 20 + 0.75, "outside the radius: " + distance);
        }
    }

    @Test
    void aMinimumBeyondTheRadiusIsClampedToTheRadius() {
        Random random = new Random(1);
        for (int i = 0; i < 100; i++) {
            int[] offset = AcidRainSpawnGate.ringOffset(random, 40, 12);
            assertTrue(Math.hypot(offset[0], offset[1]) <= 12.75);
        }
    }
}
