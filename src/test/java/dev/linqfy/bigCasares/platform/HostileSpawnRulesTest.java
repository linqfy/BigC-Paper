package dev.linqfy.bigCasares.platform;

import org.bukkit.Difficulty;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The difficulty half of the rules. The game-rule half uses Paper's
 * {@code GameRules}, absent from the Spigot API the unit tests run on; it is
 * exercised on the run-paper server.
 */
class HostileSpawnRulesTest {

    @Test
    void peacefulRejectsEveryMonsterSpawn() {
        assertFalse(HostileSpawnRules.allowsMonsters(world(Difficulty.PEACEFUL)));
        assertFalse(HostileSpawnRules.allowsMonsters(Difficulty.PEACEFUL));
    }

    @Test
    void otherDifficultiesAllowScriptedSpawns() {
        for (Difficulty difficulty : new Difficulty[] {Difficulty.EASY, Difficulty.NORMAL, Difficulty.HARD}) {
            assertTrue(HostileSpawnRules.allowsMonsters(world(difficulty)));
        }
    }

    @Test
    void aMissingWorldOrDifficultyIsNeverAllowed() {
        assertFalse(HostileSpawnRules.allowsMonsters((World) null));
        assertFalse(HostileSpawnRules.allowsMonsters((Difficulty) null));
    }

    private static World world(Difficulty difficulty) {
        return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[] {World.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getDifficulty" -> difficulty;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "world(" + difficulty + ")";
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
}
