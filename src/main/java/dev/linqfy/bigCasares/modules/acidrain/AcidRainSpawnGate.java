package dev.linqfy.bigCasares.modules.acidrain;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/**
 * Where and whether Acid Rain mobs may appear. Worlds on Peaceful (or with
 * monster spawning turned off) are skipped before any spawn is attempted;
 * {@link #shouldReport} says when that is worth one log line, so the console
 * gets a single notice per world instead of a warning per attempt.
 */
final class AcidRainSpawnGate {
    private final Set<String> blockedWorlds = new HashSet<>();

    /** Records the world's state; true only when it has just become blocked. */
    boolean shouldReport(String world, boolean monstersAllowed) {
        if (monstersAllowed) {
            blockedWorlds.remove(world);
            return false;
        }
        return blockedWorlds.add(world);
    }

    void reset() {
        blockedWorlds.clear();
    }

    /**
     * A random block offset on the ring between {@code minDistance} and
     * {@code radius} around the player, so mobs never pop up at arm's length.
     */
    static int[] ringOffset(Random random, int minDistance, int radius) {
        int outer = Math.max(1, radius);
        int inner = Math.max(0, Math.min(minDistance, outer));
        double angle = random.nextDouble() * Math.PI * 2.0;
        // Uniform over the ring's area rather than its radius.
        double distance = Math.sqrt(inner * (double) inner
            + random.nextDouble() * (outer * (double) outer - inner * (double) inner));
        int dx = (int) Math.round(Math.cos(angle) * distance);
        int dz = (int) Math.round(Math.sin(angle) * distance);
        return new int[] {dx, dz};
    }
}
