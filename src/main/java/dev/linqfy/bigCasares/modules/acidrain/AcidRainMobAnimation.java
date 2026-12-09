package dev.linqfy.bigCasares.modules.acidrain;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The moments an Acid Rain mob animates, the BetterModel clip each one plays and the window during which a one-shot
 * keeps the walk/idle loop from replacing it. The three models carry only idle, walk, attack and hurt, so the family
 * abilities borrow the attack and the melt borrows the hurt; rising out of a puddle plays nothing.
 */
enum AcidRainMobAnimation {
    IDLE("idle", false, 0L),
    WALK("walk", false, 0L),
    ATTACK("attack", true, 12L),
    HURT("hurt", true, 7L),
    /** Rising out of an acid puddle: the particles and the sound carry it, the idle loop keeps going. */
    SPAWN(null, true, 0L),
    /** Dissolving into a puddle when the storm ends. Never released: the mob is removed. */
    MELT("hurt", true, Long.MAX_VALUE / 4),
    /** Spider leap. */
    LUNGE("attack", true, 14L),
    /** Zombie wind-up and ground smash. */
    SLAM("attack", true, 24L),
    /** Skeleton acid shot. */
    SPIT("attack", true, 12L);

    /** About 0.1 blocks per tick. */
    private static final double WALKING_SPEED_SQUARED = 0.01;

    private final String clip;
    private final boolean oneShot;
    private final long lockTicks;

    AcidRainMobAnimation(String clip, boolean oneShot, long lockTicks) {
        this.clip = clip;
        this.oneShot = oneShot;
        this.lockTicks = lockTicks;
    }

    /** The model's animation this moment plays, or {@code null} when it plays none. */
    String clip() {
        return clip;
    }

    boolean oneShot() {
        return oneShot;
    }

    long lockTicks() {
        return lockTicks;
    }

    static AcidRainMobAnimation loopFor(double horizontalSpeedSquared) {
        return horizontalSpeedSquared >= WALKING_SPEED_SQUARED ? WALK : IDLE;
    }

    /** Every clip some moment plays: each of the three models must contain them all. */
    static Set<String> clipsPlayed() {
        Set<String> clips = new LinkedHashSet<>();
        for (AcidRainMobAnimation animation : values()) {
            if (animation.clip != null) {
                clips.add(animation.clip);
            }
        }
        return clips;
    }
}
