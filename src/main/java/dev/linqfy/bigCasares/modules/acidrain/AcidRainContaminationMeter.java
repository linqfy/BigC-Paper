package dev.linqfy.bigCasares.modules.acidrain;

import java.util.HashMap;
import java.util.Map;

/**
 * How much acid each player carries, 0 to 100: it rises while they stand in the rain (faster at worse levels), falls
 * slowly under a roof and is washed away by water, milk or an antacid. A full meter makes the rain hurt half again as
 * much, and the HUD shows it as ten pieces, so standing in the rain has a cost players can see coming.
 */
final class AcidRainContaminationMeter {
    static final double FULL = 100;
    private final Map<String, Double> values = new HashMap<>();

    /** Points gained per second exposed: full after 50 s of acid rain, 33 s of toxic and 25 s of chemical. */
    static double risePerSecond(AcidRainLevel level) {
        return switch (level == null ? AcidRainLevel.ACID : level) {
            case ACID -> 2;
            case TOXIC -> 3;
            case CHEMICAL -> 4;
        };
    }

    /** Points lost per second under a roof (or after the storm). */
    static final double FALL_PER_SECOND = 5;

    void exposed(String playerId, AcidRainLevel level, double seconds) {
        values.merge(playerId, risePerSecond(level) * Math.max(0, seconds), (a, b) -> Math.min(FULL, a + b));
    }

    void sheltered(String playerId, double seconds) {
        Double value = values.get(playerId);
        if (value == null) return;
        double next = value - FALL_PER_SECOND * Math.max(0, seconds);
        if (next <= 0) values.remove(playerId); else values.put(playerId, next);
    }

    void clear(String playerId) {
        values.remove(playerId);
    }

    void clearAll() {
        values.clear();
    }

    double value(String playerId) {
        return values.getOrDefault(playerId, 0.0);
    }

    /** Lit pieces out of {@code total}, rounding up so any acid shows. */
    int pieces(String playerId, int total) {
        return (int) Math.ceil(value(playerId) / FULL * total - 1e-9);
    }

    /** Damage multiplier: 1 when clean, 1.5 when full. */
    double damageMultiplier(String playerId) {
        return 1 + value(playerId) / FULL * 0.5;
    }
}
