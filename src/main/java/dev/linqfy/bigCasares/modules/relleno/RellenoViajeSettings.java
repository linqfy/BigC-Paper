package dev.linqfy.bigCasares.modules.relleno;

import org.bukkit.configuration.ConfigurationSection;

/**
 * Lo que hace el porro. Los efectos y las caras empiezan y se cortan juntos.
 *
 * @param seconds        segundos que dura el viaje (0 lo apaga)
 * @param nauseaLevel    nivel de náuseas (0 sin náuseas)
 * @param slownessLevel  nivel de lentitud (0 sin lentitud)
 * @param hungerLevel    nivel de hambre (0 sin hambre)
 * @param faces          si se ven las caras en la pantalla (solo Java)
 */
public record RellenoViajeSettings(int seconds, int nauseaLevel, int slownessLevel, int hungerLevel, boolean faces) {

    public static final int DEFAULT_SECONDS = 20;
    public static final int DEFAULT_NAUSEA_LEVEL = 3;
    public static final int DEFAULT_SLOWNESS_LEVEL = 2;
    public static final int DEFAULT_HUNGER_LEVEL = 1;
    public static final int MAX_SECONDS = 600;
    public static final int MAX_LEVEL = 10;

    public RellenoViajeSettings {
        seconds = clamp(seconds, MAX_SECONDS);
        nauseaLevel = clamp(nauseaLevel, MAX_LEVEL);
        slownessLevel = clamp(slownessLevel, MAX_LEVEL);
        hungerLevel = clamp(hungerLevel, MAX_LEVEL);
    }

    public static RellenoViajeSettings defaults() {
        return new RellenoViajeSettings(DEFAULT_SECONDS, DEFAULT_NAUSEA_LEVEL, DEFAULT_SLOWNESS_LEVEL,
            DEFAULT_HUNGER_LEVEL, true);
    }

    public static RellenoViajeSettings from(ConfigurationSection config) {
        if (config == null) {
            return defaults();
        }
        return new RellenoViajeSettings(
            config.getInt("relleno.porro.seconds", DEFAULT_SECONDS),
            config.getInt("relleno.porro.nausea-level", DEFAULT_NAUSEA_LEVEL),
            config.getInt("relleno.porro.slowness-level", DEFAULT_SLOWNESS_LEVEL),
            config.getInt("relleno.porro.hunger-level", DEFAULT_HUNGER_LEVEL),
            config.getBoolean("relleno.porro.faces", true));
    }

    /** Ticks que dura el viaje: lo mismo para los efectos que para las caras. */
    int ticks() {
        return seconds * 20;
    }

    private static int clamp(int value, int max) {
        return Math.max(0, Math.min(max, value));
    }
}
