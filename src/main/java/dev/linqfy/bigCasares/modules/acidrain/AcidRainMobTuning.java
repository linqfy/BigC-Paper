package dev.linqfy.bigCasares.modules.acidrain;

import java.util.EnumMap;
import java.util.Map;

/**
 * Per-family balance of the Acid Rain mobs ({@code acid-rain.mobs.tuning}):
 * stats and loot of each family, the three family abilities, how far from a
 * player they may appear and how long the end-of-storm melt lasts. Every
 * record clamps its values so a bad config cannot produce absurd mobs.
 */
record AcidRainMobTuning(
    int minDistance,
    int meltTicks,
    Map<AcidRainMobType, AcidRainMobStats> stats,
    AcidRainLungeSettings lunge,
    AcidRainSlamSettings slam,
    AcidRainSpitSettings spit
) {
    AcidRainMobTuning {
        minDistance = Math.max(0, Math.min(48, minDistance));
        meltTicks = Math.max(10, Math.min(100, meltTicks));
        EnumMap<AcidRainMobType, AcidRainMobStats> filled = new EnumMap<>(AcidRainMobType.class);
        for (AcidRainMobType type : AcidRainMobType.values()) {
            AcidRainMobStats value = stats == null ? null : stats.get(type);
            filled.put(type, value == null ? AcidRainMobStats.defaults(type) : value);
        }
        stats = Map.copyOf(filled);
        lunge = lunge == null ? AcidRainLungeSettings.defaults() : lunge;
        slam = slam == null ? AcidRainSlamSettings.defaults() : slam;
        spit = spit == null ? AcidRainSpitSettings.defaults() : spit;
    }

    static AcidRainMobTuning defaults() {
        return new AcidRainMobTuning(10, 30, Map.of(), AcidRainLungeSettings.defaults(),
            AcidRainSlamSettings.defaults(), AcidRainSpitSettings.defaults());
    }

    AcidRainMobStats statsFor(AcidRainMobType type) {
        return stats.get(type);
    }
}

/** Vanilla attributes written on spawn plus the {@code nitric_acid} loot of one family. */
record AcidRainMobStats(
    double health,
    double damage,
    double speed,
    double knockbackResistance,
    AcidRainMobDropSettings drops
) {
    AcidRainMobStats {
        health = clamp(health, 1.0, 200.0, 20.0);
        damage = clamp(damage, 0.0, 30.0, 3.0);
        speed = clamp(speed, 0.05, 0.6, 0.25);
        knockbackResistance = clamp(knockbackResistance, 0.0, 1.0, 0.0);
        drops = drops == null ? AcidRainMobDropSettings.disabled() : drops;
    }

    static AcidRainMobStats defaults(AcidRainMobType type) {
        return switch (type) {
            // Fast ambusher: frail, light hits, drops acid half of the time.
            case CRAWLER -> new AcidRainMobStats(18.0, 3.0, 0.36, 0.0,
                new AcidRainMobDropSettings(true, 50, 1, 1));
            // Slow tank: hard to push, hits hard, always drops.
            case BRUTE -> new AcidRainMobStats(40.0, 5.0, 0.2, 0.6,
                new AcidRainMobDropSettings(true, 100, 1, 3));
            // Ranged: its damage comes from the acid spit.
            case SPITTER -> new AcidRainMobStats(20.0, 2.0, 0.25, 0.0,
                new AcidRainMobDropSettings(true, 75, 1, 2));
        };
    }

    static double clamp(double value, double minimum, double maximum, double fallback) {
        if (!Double.isFinite(value)) {
            return fallback;
        }
        return Math.max(minimum, Math.min(maximum, value));
    }
}

/** Crawler: leaps at a player between {@code minRange} and {@code maxRange} blocks. */
record AcidRainLungeSettings(boolean enabled, int cooldownTicks, double minRange, double maxRange, double strength) {
    AcidRainLungeSettings {
        cooldownTicks = Math.max(20, Math.min(1200, cooldownTicks));
        minRange = AcidRainMobStats.clamp(minRange, 1.0, 16.0, 4.0);
        maxRange = AcidRainMobStats.clamp(maxRange, minRange, 24.0, 9.0);
        strength = AcidRainMobStats.clamp(strength, 0.2, 2.5, 1.0);
    }

    static AcidRainLungeSettings defaults() {
        return new AcidRainLungeSettings(true, 120, 4.0, 9.0, 1.0);
    }
}

/**
 * Brute: when a player is within {@code range} it raises its arms for
 * {@code windupTicks} (the warning) and smashes the ground, hurting and
 * pushing every player within {@code radius}.
 */
record AcidRainSlamSettings(
    boolean enabled,
    int cooldownTicks,
    int windupTicks,
    double range,
    double radius,
    double damage,
    double knockback
) {
    AcidRainSlamSettings {
        cooldownTicks = Math.max(40, Math.min(1200, cooldownTicks));
        windupTicks = Math.max(4, Math.min(60, windupTicks));
        range = AcidRainMobStats.clamp(range, 1.0, 8.0, 3.0);
        radius = AcidRainMobStats.clamp(radius, 1.0, 8.0, 2.8);
        damage = AcidRainMobStats.clamp(damage, 0.0, 20.0, 4.0);
        knockback = AcidRainMobStats.clamp(knockback, 0.0, 3.0, 0.9);
    }

    static AcidRainSlamSettings defaults() {
        return new AcidRainSlamSettings(true, 160, 12, 3.0, 2.8, 4.0, 0.9);
    }
}

/** Spitter: its bow shots become acid globs that hurt and poison briefly. */
record AcidRainSpitSettings(boolean enabled, double damage, int poisonTicks, double speed) {
    AcidRainSpitSettings {
        damage = AcidRainMobStats.clamp(damage, 0.0, 20.0, 3.0);
        poisonTicks = Math.max(0, Math.min(200, poisonTicks));
        speed = AcidRainMobStats.clamp(speed, 0.3, 3.0, 1.0);
    }

    static AcidRainSpitSettings defaults() {
        return new AcidRainSpitSettings(true, 3.0, 40, 1.0);
    }
}
