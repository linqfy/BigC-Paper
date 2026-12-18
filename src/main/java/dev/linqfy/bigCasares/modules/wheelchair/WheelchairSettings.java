package dev.linqfy.bigCasares.modules.wheelchair;

import org.bukkit.configuration.ConfigurationSection;

/**
 * @param speed        velocidad máxima en bloques por segundo (el caballo vanilla más rápido llega a 14.2)
 * @param jumpStrength velocidad vertical inicial del salto, en bloques por tick
 */
record WheelchairSettings(double speed, double jumpStrength) {

    static final double DEFAULT_SPEED = 18.0;
    static final double DEFAULT_JUMP_STRENGTH = 0.8;

    static WheelchairSettings load(ConfigurationSection root) {
        ConfigurationSection section = root == null ? null : root.getConfigurationSection("wheelchair");
        if (section == null) {
            return new WheelchairSettings(DEFAULT_SPEED, DEFAULT_JUMP_STRENGTH);
        }
        return new WheelchairSettings(
            clamp(section.getDouble("speed", DEFAULT_SPEED), DEFAULT_SPEED, 1.0, 40.0),
            clamp(section.getDouble("jump-strength", DEFAULT_JUMP_STRENGTH), DEFAULT_JUMP_STRENGTH, 0.1, 2.0));
    }

    /** {@code .nan} o {@code .inf} en el YAML dejarían la silla sin poder moverse: se usa el valor por defecto. */
    private static double clamp(double value, double fallback, double min, double max) {
        return Double.isFinite(value) ? Math.max(min, Math.min(max, value)) : fallback;
    }
}
