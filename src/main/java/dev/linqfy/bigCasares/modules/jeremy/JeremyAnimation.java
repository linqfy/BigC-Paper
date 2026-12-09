package dev.linqfy.bigCasares.modules.jeremy;

/**
 * Animation keys of the {@code bigcasares_jeremy} BetterModel robot. Loops
 * describe what Jeremy is doing; one-shots react to an event and keep the
 * loop from replacing them for {@link #lockTicks()} ticks.
 */
enum JeremyAnimation {
    IDLE("idle", false, 0L),
    DRIVE("drive", false, 0L),
    CHARGE("charge", false, 0L),
    CELEBRATE("celebrate", false, 0L),
    RAM("ram", true, 12L),
    FIRE("fire", true, 10L),
    HURT("hurt", true, 6L);

    /** About 0.1 blocks per tick: below this the spider is turning or idling in place. */
    static final double DRIVING_SPEED_SQUARED = 0.01;

    private final String key;
    private final boolean oneShot;
    private final long lockTicks;

    JeremyAnimation(String key, boolean oneShot, long lockTicks) {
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

    /**
     * The loop that matches Jeremy's state: celebrating beats charging, which
     * beats moving; a still robot idles.
     */
    static JeremyAnimation loopFor(JeremyPhase phase, boolean chargingUltrasound, double horizontalSpeedSquared) {
        if (phase == JeremyPhase.CELEBRATING) {
            return CELEBRATE;
        }
        if (chargingUltrasound) {
            return CHARGE;
        }
        return horizontalSpeedSquared >= DRIVING_SPEED_SQUARED ? DRIVE : IDLE;
    }
}
