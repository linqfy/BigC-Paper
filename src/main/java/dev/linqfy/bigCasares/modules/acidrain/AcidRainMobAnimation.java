package dev.linqfy.bigCasares.modules.acidrain;

/**
 * Stable BetterModel animation keys of the three Acid Rain models and the
 * window during which a one-shot keeps the walk/idle loop from replacing it.
 */
enum AcidRainMobAnimation {
    IDLE("idle", false, 0L),
    WALK("walk", false, 0L),
    ATTACK("attack", true, 12L),
    HURT("hurt", true, 7L),
    /** Rising out of an acid puddle. */
    SPAWN("spawn", true, 20L),
    /** Dissolving into a puddle when the storm ends. Never released: the mob is removed. */
    MELT("melt", true, Long.MAX_VALUE / 4),
    /** Crawler leap. */
    LUNGE("lunge", true, 14L),
    /** Brute wind-up and ground smash. */
    SLAM("slam", true, 24L),
    /** Spitter throat pump and spit. */
    SPIT("spit", true, 12L);

    /** About 0.1 blocks per tick. */
    private static final double WALKING_SPEED_SQUARED = 0.01;

    private final String key;
    private final boolean oneShot;
    private final long lockTicks;

    AcidRainMobAnimation(String key, boolean oneShot, long lockTicks) {
        this.key = key;
        this.oneShot = oneShot;
        this.lockTicks = lockTicks;
    }

    String key() {
        return key;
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

    /** Animations every Acid Rain model must contain. */
    static java.util.List<AcidRainMobAnimation> requiredFor(AcidRainMobType type) {
        AcidRainMobAnimation ability = switch (type) {
            case CRAWLER -> LUNGE;
            case BRUTE -> SLAM;
            case SPITTER -> SPIT;
        };
        return java.util.List.of(IDLE, WALK, ATTACK, HURT, SPAWN, MELT, ability);
    }
}
