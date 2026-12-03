package dev.linqfy.bigCasares.platform;

import org.bukkit.Difficulty;
import org.bukkit.GameRules;
import org.bukkit.World;

/**
 * Whether a world accepts hostile mobs added by plugin code. Paper rejects a
 * monster spawn on Peaceful with an {@link IllegalStateException}, so every
 * module that summons monsters asks here first instead of catching it.
 */
public final class HostileSpawnRules {

    private HostileSpawnRules() {
    }

    /** True unless the world is missing or on Peaceful (scripted and event spawns). */
    public static boolean allowsMonsters(World world) {
        return world != null && allowsMonsters(world.getDifficulty());
    }

    public static boolean allowsMonsters(Difficulty difficulty) {
        return difficulty != null && difficulty != Difficulty.PEACEFUL;
    }

    /**
     * Ambient spawns that stand in for natural ones also honour the
     * {@code spawn_mobs} and {@code spawn_monsters} game rules.
     */
    public static boolean allowsAmbientMonsters(World world) {
        return allowsMonsters(world)
            && !Boolean.FALSE.equals(world.getGameRuleValue(GameRules.SPAWN_MOBS))
            && !Boolean.FALSE.equals(world.getGameRuleValue(GameRules.SPAWN_MONSTERS));
    }
}
