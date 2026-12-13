package dev.linqfy.bigCasares.modules.acidrain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Storm hazards beyond the rain damage ({@code acid-rain.hazards}): acid
 * puddles on the ground, armour corrosion, cleansing with water or milk and
 * the throwable acid-rain flask. Every record clamps its values.
 */
record AcidRainHazardSettings(
    AcidRainPuddleSettings puddles,
    AcidRainCorrosionSettings corrosion,
    AcidRainCleanseSettings cleanse,
    AcidRainFlaskSettings flask
) {
    AcidRainHazardSettings {
        puddles = puddles == null ? AcidRainPuddleSettings.defaults() : puddles;
        corrosion = corrosion == null ? AcidRainCorrosionSettings.defaults() : corrosion;
        cleanse = cleanse == null ? AcidRainCleanseSettings.defaults() : cleanse;
        flask = flask == null ? AcidRainFlaskSettings.defaults() : flask;
    }

    static AcidRainHazardSettings defaults() {
        return new AcidRainHazardSettings(null, null, null, null);
    }
}

/**
 * Acid puddles that form near exposed players (and where a storm mob melts):
 * standing in one hurts a little and slows you down.
 */
record AcidRainPuddleSettings(
    boolean enabled,
    int intervalSeconds,
    int durationTicks,
    double radius,
    double damage,
    int slownessTicks,
    int minDistance,
    int maxDistance,
    boolean fromMeltedMobs
) {
    AcidRainPuddleSettings {
        intervalSeconds = Math.max(3, Math.min(600, intervalSeconds));
        durationTicks = Math.max(20, Math.min(1200, durationTicks));
        radius = AcidRainMobStats.clamp(radius, 0.5, 5.0, 1.6);
        damage = AcidRainMobStats.clamp(damage, 0.0, 10.0, 1.0);
        slownessTicks = Math.max(0, Math.min(200, slownessTicks));
        minDistance = Math.max(0, Math.min(24, minDistance));
        maxDistance = Math.max(minDistance + 1, Math.min(32, maxDistance));
    }

    static AcidRainPuddleSettings defaults() {
        return new AcidRainPuddleSettings(true, 14, 160, 1.6, 1.0, 40, 3, 8, true);
    }
}

/**
 * Exposure wears armour: every {@code intervalSeconds} each worn piece loses
 * {@code amount} durability, with a chance reduced by the acid protection.
 */
record AcidRainCorrosionSettings(boolean enabled, int intervalSeconds, int amount, Set<AcidRainLevel> levels) {
    AcidRainCorrosionSettings {
        intervalSeconds = Math.max(2, Math.min(600, intervalSeconds));
        amount = Math.max(1, Math.min(20, amount));
        levels = levels == null || levels.isEmpty() ? EnumSet.of(AcidRainLevel.TOXIC, AcidRainLevel.CHEMICAL)
            : Set.copyOf(levels);
    }

    static AcidRainCorrosionSettings defaults() {
        return new AcidRainCorrosionSettings(true, 10, 1, EnumSet.of(AcidRainLevel.TOXIC, AcidRainLevel.CHEMICAL));
    }
}

/** Getting into water or drinking milk washes off the acid. */
record AcidRainCleanseSettings(boolean water, boolean milk) {
    static AcidRainCleanseSettings defaults() {
        return new AcidRainCleanseSettings(true, true);
    }
}

/**
 * Right-clicking a glass bottle in the open during the storm fills it with
 * acid rain: a throwable flask that hurts and poisons where it breaks.
 */
record AcidRainFlaskSettings(boolean enabled, double damage, int poisonTicks, double radius, boolean leavesPuddle) {
    AcidRainFlaskSettings {
        damage = AcidRainMobStats.clamp(damage, 0.0, 20.0, 4.0);
        poisonTicks = Math.max(0, Math.min(400, poisonTicks));
        radius = AcidRainMobStats.clamp(radius, 0.5, 6.0, 2.5);
    }

    static AcidRainFlaskSettings defaults() {
        return new AcidRainFlaskSettings(true, 4.0, 60, 2.5, true);
    }
}
