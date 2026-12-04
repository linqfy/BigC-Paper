package dev.linqfy.bigCasares.modules.brainrot67;

import org.bukkit.configuration.ConfigurationSection;

import java.util.List;

/**
 * @param spawnIntervalTicks   cada cuanto tira el dado cada jugador
 * @param spawnChance          probabilidad de que aparezca una entidad en cada tirada
 * @param maxAlive             entidades cargadas a la vez en todo el servidor
 * @param minDistance          distancia minima al jugador donde aparece
 * @param maxDistance          distancia maxima al jugador donde aparece
 * @param nearbyRadius         no aparece otra si ya hay una a esta distancia del jugador
 * @param despawnRadius        se va si no queda ningun jugador a esta distancia
 * @param health               vida de cada entidad
 * @param worlds               mundos donde aparecen; vacio = solo el mundo principal
 * @param mobDamageMultiplier  dano que recibe de mobs vanilla quien lleva la pechera
 * @param hungerMultiplier     hambre que gasta quien lleva la pechera
 */
record FragmentSettings(
    long spawnIntervalTicks,
    double spawnChance,
    int maxAlive,
    double minDistance,
    double maxDistance,
    double nearbyRadius,
    double despawnRadius,
    double health,
    List<String> worlds,
    double mobDamageMultiplier,
    double hungerMultiplier
) {

    static FragmentSettings defaults() {
        return new FragmentSettings(1200L, 0.04, 4, 24.0, 48.0, 96.0, 128.0, 20.0, List.of(), 0.85, 0.6);
    }

    static FragmentSettings load(ConfigurationSection root) {
        FragmentSettings d = defaults();
        ConfigurationSection section = root == null ? null : root.getConfigurationSection("brainrot67");
        if (section == null) {
            return d;
        }
        double min = Math.max(4.0, section.getDouble("min-distance", d.minDistance()));
        double max = Math.max(min, section.getDouble("max-distance", d.maxDistance()));
        return new FragmentSettings(
            Math.max(20L, section.getLong("spawn-interval-ticks", d.spawnIntervalTicks())),
            clamp(section.getDouble("spawn-chance", d.spawnChance()), 0.0, 1.0),
            Math.max(0, section.getInt("max-alive", d.maxAlive())),
            min,
            max,
            Math.max(0.0, section.getDouble("nearby-radius", d.nearbyRadius())),
            Math.max(max, section.getDouble("despawn-radius", d.despawnRadius())),
            Math.max(1.0, section.getDouble("health", d.health())),
            List.copyOf(section.getStringList("worlds")),
            clamp(section.getDouble("pechera.mob-damage-multiplier", d.mobDamageMultiplier()), 0.0, 1.0),
            clamp(section.getDouble("pechera.hunger-multiplier", d.hungerMultiplier()), 0.0, 1.0));
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
