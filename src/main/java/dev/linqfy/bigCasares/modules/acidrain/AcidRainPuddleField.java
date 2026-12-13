package dev.linqfy.bigCasares.modules.acidrain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

/**
 * The live acid puddles and when each player gets the next one, free of
 * Bukkit. Time is counted in game ticks.
 */
final class AcidRainPuddleField {

    record Puddle(String world, double x, double y, double z, double radius, long expiresAt) {
        boolean contains(String otherWorld, double px, double py, double pz) {
            if (!world.equals(otherWorld) || Math.abs(py - y) > 1.5) {
                return false;
            }
            double dx = px - x;
            double dz = pz - z;
            return dx * dx + dz * dz <= radius * radius;
        }
    }

    private final List<Puddle> puddles = new ArrayList<>();
    private final Map<String, Long> nextPuddleAt = new HashMap<>();

    void add(Puddle puddle) {
        puddles.add(puddle);
    }

    /** Drops expired puddles; returns how many are left. */
    int expire(long now) {
        puddles.removeIf(puddle -> puddle.expiresAt() <= now);
        return puddles.size();
    }

    Optional<Puddle> containing(String world, double x, double y, double z) {
        for (Puddle puddle : puddles) {
            if (puddle.contains(world, x, y, z)) {
                return Optional.of(puddle);
            }
        }
        return Optional.empty();
    }

    /**
     * True when this player is due a new puddle; schedules the next one
     * {@code interval} ticks later, give or take a quarter, so players do not
     * get puddles in lockstep. A player seen for the first time waits a
     * random part of the interval.
     */
    boolean due(String playerId, long now, long interval, Random random) {
        Long next = nextPuddleAt.get(playerId);
        if (next == null) {
            nextPuddleAt.put(playerId, now + (long) (random.nextDouble() * interval));
            return false;
        }
        if (now < next) {
            return false;
        }
        long jitter = (long) ((random.nextDouble() - 0.5) * interval * 0.5);
        nextPuddleAt.put(playerId, now + interval + jitter);
        return true;
    }

    void forget(String playerId) {
        nextPuddleAt.remove(playerId);
    }

    void clear() {
        puddles.clear();
        nextPuddleAt.clear();
    }

    int size() {
        return puddles.size();
    }
}
