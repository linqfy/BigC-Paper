package dev.linqfy.bigCasares.modules.toffy;

import dev.linqfy.bigCasares.BigCasares;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * How much a player's equipment toughens a boss. Bosses read the Toffy real level (it remembers gear taken off, so
 * undressing before a summon does not help) as a share of the maximum: no gear changes nothing and the reference kit
 * makes the boss {@link #STEP} stronger, on top of what the player's wins already add.
 */
public final class ToffyBossGear {

    /** How much stronger a boss gets against the full reference kit (+50%). */
    public static final double STEP = 0.5;

    private ToffyBossGear() {
    }

    /** Share of the maximum level, between 0 and 1; anything unreadable counts as no gear. */
    public static double fraction(double level, double maximum) {
        if (!(maximum > 0) || !Double.isFinite(level) || level <= 0) {
            return 0.0;
        }
        return Math.min(1.0, level / maximum);
    }

    /** Multiplier for a gear share: 1 without gear, {@code 1 + STEP} with the full kit. */
    public static double factor(double gear) {
        return 1 + STEP * clamp(gear);
    }

    public static double clamp(double gear) {
        return Double.isFinite(gear) ? Math.max(0.0, Math.min(1.0, gear)) : 0.0;
    }

    /**
     * Gear share of {@code player}, or 0 when Toffy Complementaries is off or fails: a boss never refuses to spawn
     * because of it. Main thread only (it reads the inventory).
     */
    public static double of(Plugin plugin, Player player) {
        if (player == null || !(plugin instanceof BigCasares bigCasares)) {
            return 0.0;
        }
        ToffyModule toffy = bigCasares.getToffyModule();
        if (toffy == null || !toffy.isAvailable()) {
            return 0.0;
        }
        try {
            return fraction(toffy.realLevel(player), toffy.maximum());
        } catch (RuntimeException unavailable) {
            return 0.0;
        }
    }

    /** What the summoner is told about the gear part, or nothing without gear. */
    public static String note(double gear) {
        int percent = (int) Math.round(STEP * clamp(gear) * 100);
        return percent <= 0 ? "" : " §7Tu nivel de equipo lo hace §f+" + percent + "%§7 mas fuerte.";
    }
}
