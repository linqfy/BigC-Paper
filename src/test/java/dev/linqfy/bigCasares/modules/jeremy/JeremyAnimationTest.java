package dev.linqfy.bigCasares.modules.jeremy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JeremyAnimationTest {
    private static final double MOVING = 0.04;  // 0.2 blocks per tick
    private static final double STILL = 0.0;

    @Test
    void stateDecidesTheLoopBeforeSpeed() {
        assertEquals(JeremyAnimation.CELEBRATE, JeremyAnimation.loopFor(JeremyPhase.CELEBRATING, true, MOVING));
        assertEquals(JeremyAnimation.CHARGE, JeremyAnimation.loopFor(JeremyPhase.HUNTING, true, MOVING));
        assertEquals(JeremyAnimation.DRIVE, JeremyAnimation.loopFor(JeremyPhase.HUNTING, false, MOVING));
        assertEquals(JeremyAnimation.IDLE, JeremyAnimation.loopFor(JeremyPhase.HUNTING, false, STILL));
    }

    @Test
    void turningInPlaceDoesNotSpinTheWheels() {
        assertEquals(JeremyAnimation.IDLE, JeremyAnimation.loopFor(JeremyPhase.HUNTING, false, 0.002));
    }

    @Test
    void onlyReactionsAreOneShots() {
        for (JeremyAnimation animation : JeremyAnimation.values()) {
            boolean reaction = animation == JeremyAnimation.RAM || animation == JeremyAnimation.FIRE
                || animation == JeremyAnimation.HURT;
            assertEquals(reaction, animation.oneShot(), animation.name());
            assertTrue(!animation.oneShot() || animation.lockTicks() > 0, animation.name());
        }
    }
}
