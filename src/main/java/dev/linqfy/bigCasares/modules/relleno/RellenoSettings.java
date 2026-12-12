package dev.linqfy.bigCasares.modules.relleno;

import org.bukkit.configuration.ConfigurationSection;

/**
 * Cuánto aparece el relleno en los cofres.
 *
 * @param chestChance  probabilidad de que un cofre de estructura traiga un objeto de relleno
 * @param secondChance si ya trajo uno, probabilidad de que traiga otro distinto
 * @param maxPerChest  tope de objetos de relleno por cofre (0 a 2)
 */
public record RellenoSettings(double chestChance, double secondChance, int maxPerChest) {

    public static final int HARD_MAX_PER_CHEST = 2;
    public static final double DEFAULT_CHEST_CHANCE = 0.06;
    public static final double DEFAULT_SECOND_CHANCE = 0.2;

    public RellenoSettings {
        chestChance = clampChance(chestChance);
        secondChance = clampChance(secondChance);
        maxPerChest = Math.max(0, Math.min(HARD_MAX_PER_CHEST, maxPerChest));
    }

    public static RellenoSettings defaults() {
        return new RellenoSettings(DEFAULT_CHEST_CHANCE, DEFAULT_SECOND_CHANCE, HARD_MAX_PER_CHEST);
    }

    public static RellenoSettings from(ConfigurationSection config) {
        if (config == null) {
            return defaults();
        }
        return new RellenoSettings(
            config.getDouble("relleno.loot.chest-chance", DEFAULT_CHEST_CHANCE),
            config.getDouble("relleno.loot.second-chance", DEFAULT_SECOND_CHANCE),
            config.getInt("relleno.loot.max-per-chest", HARD_MAX_PER_CHEST));
    }

    private static double clampChance(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
