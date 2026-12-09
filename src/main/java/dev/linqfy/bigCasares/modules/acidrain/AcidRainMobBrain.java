package dev.linqfy.bigCasares.modules.acidrain;

import java.util.Objects;
import java.util.Random;

/**
 * Decisions of one Acid Rain mob, free of Bukkit so they can be tested: when
 * its family ability fires and when it melts once the storm is over. Time is
 * counted in the runtime's mob ticks (game ticks).
 */
final class AcidRainMobBrain {

    enum Ability {
        NONE,
        LUNGE,
        SLAM
    }

    /** What the mob sees this cycle, read from the world by the controller. */
    record Senses(boolean hasTarget, double distanceToTarget, boolean onGround, boolean canSeeTarget) {
        static Senses none() {
            return new Senses(false, Double.MAX_VALUE, true, false);
        }
    }

    private final AcidRainMobType type;
    private long abilityReadyAt;
    private long meltAt = Long.MAX_VALUE;
    private boolean melting;

    AcidRainMobBrain(AcidRainMobType type, long now, Random random) {
        this.type = Objects.requireNonNull(type, "type");
        // Stagger the first ability so a fresh pack does not all fire on the same tick.
        this.abilityReadyAt = now + 40L + random.nextInt(40);
    }

    AcidRainMobType type() {
        return type;
    }

    boolean melting() {
        return melting;
    }

    boolean meltScheduled() {
        return meltAt != Long.MAX_VALUE;
    }

    /** The ability to start now, if any. Starting it puts it on cooldown. */
    Ability decide(long now, Senses senses, AcidRainMobTuning tuning) {
        if (melting || meltScheduled() || now < abilityReadyAt || !senses.hasTarget() || !senses.canSeeTarget()) {
            return Ability.NONE;
        }
        double distance = senses.distanceToTarget();
        switch (type) {
            case CRAWLER -> {
                AcidRainLungeSettings lunge = tuning.lunge();
                if (lunge.enabled() && senses.onGround()
                    && distance >= lunge.minRange() && distance <= lunge.maxRange()) {
                    abilityReadyAt = now + lunge.cooldownTicks();
                    return Ability.LUNGE;
                }
            }
            case BRUTE -> {
                AcidRainSlamSettings slam = tuning.slam();
                if (slam.enabled() && senses.onGround() && distance <= slam.range()) {
                    abilityReadyAt = now + slam.cooldownTicks();
                    return Ability.SLAM;
                }
            }
            case SPITTER -> {
                // The spit replaces the vanilla bow shot; it has no timer of its own.
            }
        }
        return Ability.NONE;
    }

    /**
     * Picks a moment inside the storm's recovery window to melt, so the pack
     * dissolves one by one instead of all at once. Keeps an earlier schedule.
     */
    void scheduleMelt(long now, long windowTicks, Random random) {
        if (meltScheduled()) {
            return;
        }
        long window = Math.max(1L, windowTicks);
        meltAt = now + (long) (random.nextDouble() * window);
    }

    /** True exactly once: on the cycle the melt starts. */
    boolean startMeltIfDue(long now) {
        if (melting || now < meltAt) {
            return false;
        }
        melting = true;
        return true;
    }
}
