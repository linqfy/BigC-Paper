package dev.linqfy.bigCasares.modules.acidrain;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcidRainMobAnimationTest {
    private static final Path MODELS = Path.of("src/main/resources/bettermodel/models");

    @Test
    void movementSelectsWalkAndStationaryMobsUseIdle() {
        assertEquals(AcidRainMobAnimation.IDLE, AcidRainMobAnimation.loopFor(0.0));
        assertEquals(AcidRainMobAnimation.IDLE, AcidRainMobAnimation.loopFor(0.001));
        assertEquals(AcidRainMobAnimation.WALK, AcidRainMobAnimation.loopFor(0.02));
    }

    @Test
    void attackAndHurtAreBoundedOneShots() {
        assertFalse(AcidRainMobAnimation.IDLE.oneShot());
        assertFalse(AcidRainMobAnimation.WALK.oneShot());
        assertTrue(AcidRainMobAnimation.ATTACK.oneShot());
        assertTrue(AcidRainMobAnimation.HURT.oneShot());
        assertTrue(AcidRainMobAnimation.ATTACK.lockTicks() > AcidRainMobAnimation.HURT.lockTicks());
        assertTrue(AcidRainMobAnimation.HURT.lockTicks() > 0L);
    }

    @Test
    void abilitiesBorrowTheAttackTheMeltTheHurtAndTheRiseNothing() {
        for (AcidRainMobAnimation ability : Set.of(AcidRainMobAnimation.LUNGE, AcidRainMobAnimation.SLAM,
            AcidRainMobAnimation.SPIT)) {
            assertEquals("attack", ability.clip(), ability.name());
        }
        assertEquals("hurt", AcidRainMobAnimation.MELT.clip());
        assertNull(AcidRainMobAnimation.SPAWN.clip(), "rising out of a puddle keeps the idle loop");
        assertEquals(0L, AcidRainMobAnimation.SPAWN.lockTicks(), "and does not hold it back");
    }

    /** A clip a model lacks leaves the mob frozen in its last pose: every model must carry every clip played. */
    @Test
    void everyModelCarriesEveryClipPlayedWithTheRightLoopMode() throws Exception {
        for (String model : Set.of("toxic_mob", "toxic_brute", "toxic_spitter")) {
            Map<String, String> loops = new HashMap<>();
            JsonObject json = JsonParser.parseString(Files.readString(MODELS.resolve(model + ".bbmodel")))
                .getAsJsonObject();
            for (JsonElement element : json.getAsJsonArray("animations")) {
                JsonObject animation = element.getAsJsonObject();
                loops.put(animation.get("name").getAsString(), animation.get("loop").getAsString());
            }
            for (String clip : AcidRainMobAnimation.clipsPlayed()) {
                assertTrue(loops.containsKey(clip), model + " lacks the '" + clip + "' animation");
            }
            for (AcidRainMobAnimation animation : AcidRainMobAnimation.values()) {
                if (animation.clip() == null) continue;
                String expected = animation.oneShot() ? "once" : "loop";
                assertEquals(expected, loops.get(animation.clip()), model + " " + animation.name());
            }
        }
    }
}
