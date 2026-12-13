package dev.linqfy.bigCasares.modules.acidrain;

import java.util.HashMap;
import java.util.Map;

/**
 * When the rain eats armour, free of Bukkit: only on the configured levels,
 * only for exposed players without bypass, at most once per interval per
 * player, and each piece with a chance reduced by the acid protection worn.
 */
final class AcidRainCorrosion {
    private final Map<String, Long> lastCorrodedAt = new HashMap<>();

    /** True when this player's armour should be corroded now; records the time. */
    boolean due(String playerId, long now, AcidRainLevel level, boolean exposed, boolean bypass,
                AcidRainCorrosionSettings settings) {
        if (!settings.enabled() || !exposed || bypass || level == null || !settings.levels().contains(level)) {
            return false;
        }
        long interval = settings.intervalSeconds() * 20L;
        Long last = lastCorrodedAt.get(playerId);
        if (last != null && now - last < interval) {
            return false;
        }
        lastCorrodedAt.put(playerId, now);
        return true;
    }

    /** 0 % protection: every piece wears; 85 % (full netherite): 15 % of the time. */
    static double pieceChance(double protectionPercent) {
        double protection = Double.isFinite(protectionPercent) ? protectionPercent : 0.0;
        return Math.max(0.0, Math.min(1.0, 1.0 - protection / 100.0));
    }

    void forget(String playerId) {
        lastCorrodedAt.remove(playerId);
    }

    void clear() {
        lastCorrodedAt.clear();
    }
}
