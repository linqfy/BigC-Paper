package dev.linqfy.bigCasares.modules.acidrain;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcidRainMobBrainTest {
    private static final AcidRainMobTuning TUNING = AcidRainMobTuning.defaults();
    /** Past the staggered first cooldown (40-79 ticks). */
    private static final long READY = 100L;

    @Test
    void crawlerLeapsOnlyFromTheGroundInsideItsRange() {
        AcidRainMobBrain brain = brain(AcidRainMobType.CRAWLER);

        assertEquals(AcidRainMobBrain.Ability.NONE, brain.decide(READY, senses(3.0, true), TUNING), "too close");
        assertEquals(AcidRainMobBrain.Ability.NONE, brain.decide(READY, senses(12.0, true), TUNING), "too far");
        assertEquals(AcidRainMobBrain.Ability.NONE, brain.decide(READY, senses(6.0, false), TUNING), "airborne");
        assertEquals(AcidRainMobBrain.Ability.LUNGE, brain.decide(READY, senses(6.0, true), TUNING));
    }

    @Test
    void abilitiesWaitForTheirCooldown() {
        AcidRainMobBrain brain = brain(AcidRainMobType.BRUTE);
        assertEquals(AcidRainMobBrain.Ability.SLAM, brain.decide(READY, senses(2.0, true), TUNING));

        long cooldown = TUNING.slam().cooldownTicks();
        assertEquals(AcidRainMobBrain.Ability.NONE, brain.decide(READY + cooldown - 10, senses(2.0, true), TUNING));
        assertEquals(AcidRainMobBrain.Ability.SLAM, brain.decide(READY + cooldown, senses(2.0, true), TUNING));
    }

    @Test
    void freshMobsDoNotFireOnTheirFirstTick() {
        AcidRainMobBrain brain = brain(AcidRainMobType.BRUTE);
        assertEquals(AcidRainMobBrain.Ability.NONE, brain.decide(10L, senses(2.0, true), TUNING));
    }

    @Test
    void bruteSlamsOnlyWhenAPlayerIsClose() {
        AcidRainMobBrain brain = brain(AcidRainMobType.BRUTE);
        assertEquals(AcidRainMobBrain.Ability.NONE, brain.decide(READY, senses(TUNING.slam().range() + 0.5, true), TUNING));
    }

    @Test
    void noAbilityWithoutSightOfTheTargetOrWhenDisabled() {
        AcidRainMobBrain blind = brain(AcidRainMobType.CRAWLER);
        assertEquals(AcidRainMobBrain.Ability.NONE,
            blind.decide(READY, new AcidRainMobBrain.Senses(true, 6.0, true, false), TUNING));

        AcidRainMobTuning noLunge = new AcidRainMobTuning(10, 30, java.util.Map.of(),
            new AcidRainLungeSettings(false, 120, 4, 9, 1), AcidRainSlamSettings.defaults(), AcidRainSpitSettings.defaults());
        assertEquals(AcidRainMobBrain.Ability.NONE, brain(AcidRainMobType.CRAWLER).decide(READY, senses(6.0, true), noLunge));
    }

    @Test
    void spitterHasNoTimedAbility() {
        AcidRainMobBrain brain = brain(AcidRainMobType.SPITTER);
        for (double distance : new double[] {1, 3, 6, 9}) {
            assertEquals(AcidRainMobBrain.Ability.NONE, brain.decide(READY, senses(distance, true), TUNING));
        }
    }

    @Test
    void meltHappensInsideTheWindowExactlyOnceAndStopsAbilities() {
        AcidRainMobBrain brain = brain(AcidRainMobType.BRUTE);
        brain.scheduleMelt(1_000L, 200L, new Random(7));
        assertTrue(brain.meltScheduled());
        assertEquals(AcidRainMobBrain.Ability.NONE, brain.decide(1_000L, senses(2.0, true), TUNING),
            "a mob about to melt does not start a slam it cannot finish");

        int starts = 0;
        long startedAt = -1;
        for (long tick = 1_000L; tick <= 1_200L; tick += 10L) {
            if (brain.startMeltIfDue(tick)) {
                starts++;
                startedAt = tick;
            }
        }
        assertEquals(1, starts);
        assertTrue(startedAt >= 1_000L && startedAt <= 1_200L);
        assertTrue(brain.melting());
    }

    @Test
    void aSecondScheduleKeepsTheEarlierMelt() {
        AcidRainMobBrain brain = brain(AcidRainMobType.CRAWLER);
        brain.scheduleMelt(0L, 40L, new Random(1));
        brain.scheduleMelt(0L, 10_000L, new Random(2));
        boolean melted = false;
        for (long tick = 0; tick <= 40L; tick += 10L) {
            melted |= brain.startMeltIfDue(tick);
        }
        assertTrue(melted, "the stop command's short window must not be stretched by a later end-of-storm call");
        assertFalse(brain.startMeltIfDue(50L));
    }

    private static AcidRainMobBrain brain(AcidRainMobType type) {
        return new AcidRainMobBrain(type, 0L, new Random(3));
    }

    private static AcidRainMobBrain.Senses senses(double distance, boolean onGround) {
        return new AcidRainMobBrain.Senses(true, distance, onGround, true);
    }
}
