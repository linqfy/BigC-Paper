package dev.linqfy.bigCasares.modules.acidrain;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcidRainHazardTest {

    @Test
    void aPuddleHurtsOnlyInsideItsRadiusAndOnItsLevel() {
        AcidRainPuddleField field = new AcidRainPuddleField();
        field.add(new AcidRainPuddleField.Puddle("world", 0.5, 64, 0.5, 1.6, 200));

        assertTrue(field.containing("world", 1.5, 64, 1.0).isPresent());
        assertFalse(field.containing("world", 3.0, 64, 0.5).isPresent(), "outside the radius");
        assertFalse(field.containing("world", 0.5, 67, 0.5).isPresent(), "standing on a roof above it");
        assertFalse(field.containing("world_nether", 0.5, 64, 0.5).isPresent(), "another world");
    }

    @Test
    void puddlesDryUpWhenTheyExpire() {
        AcidRainPuddleField field = new AcidRainPuddleField();
        field.add(new AcidRainPuddleField.Puddle("world", 0, 64, 0, 1.6, 100));
        field.add(new AcidRainPuddleField.Puddle("world", 5, 64, 5, 1.6, 300));

        assertEquals(2, field.expire(99));
        assertEquals(1, field.expire(100));
        assertEquals(0, field.expire(300));
    }

    @Test
    void eachPlayerGetsPuddlesAtTheirOwnIntervalNotEveryTick() {
        AcidRainPuddleField field = new AcidRainPuddleField();
        Random random = new Random(5);
        long interval = 280;
        int puddles = 0;
        for (long tick = 0; tick <= 2_800; tick += 10) {
            if (field.due("player", tick, interval, random)) {
                puddles++;
            }
        }
        // ~10 intervals in 2800 ticks, each one 0.75-1.25 of the interval long.
        assertTrue(puddles >= 7 && puddles <= 13, "puddles: " + puddles);
        assertFalse(new AcidRainPuddleField().due("new", 0, interval, random), "a newcomer waits first");
    }

    @Test
    void corrosionOnlyOnConfiguredLevelsForExposedPlayersOncePerInterval() {
        AcidRainCorrosion corrosion = new AcidRainCorrosion();
        AcidRainCorrosionSettings settings = new AcidRainCorrosionSettings(true, 10, 1,
            EnumSet.of(AcidRainLevel.TOXIC, AcidRainLevel.CHEMICAL));

        assertFalse(corrosion.due("p", 0, AcidRainLevel.ACID, true, false, settings), "mild level");
        assertFalse(corrosion.due("p", 0, AcidRainLevel.TOXIC, false, false, settings), "under a roof");
        assertFalse(corrosion.due("p", 0, AcidRainLevel.TOXIC, true, true, settings), "bypass permission");
        assertTrue(corrosion.due("p", 0, AcidRainLevel.TOXIC, true, false, settings));
        assertFalse(corrosion.due("p", 199, AcidRainLevel.TOXIC, true, false, settings), "within 10 s");
        assertTrue(corrosion.due("p", 200, AcidRainLevel.CHEMICAL, true, false, settings));
    }

    @Test
    void acidProtectionLowersTheChanceThatAPieceWears() {
        assertEquals(1.0, AcidRainCorrosion.pieceChance(0), 1e-9);
        assertEquals(0.5, AcidRainCorrosion.pieceChance(50), 1e-9);
        assertEquals(0.15, AcidRainCorrosion.pieceChance(85), 1e-9);
        assertEquals(0.0, AcidRainCorrosion.pieceChance(150), 1e-9);
        assertEquals(1.0, AcidRainCorrosion.pieceChance(Double.NaN), 1e-9);
    }

    @Test
    void productionConfigEnablesTheHazardsWithCasualValues() {
        AcidRainHazardSettings hazards = AcidRainSettingsLoader
            .load(YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"))).settings().hazards();

        assertTrue(hazards.puddles().enabled() && hazards.corrosion().enabled() && hazards.flask().enabled());
        assertTrue(hazards.cleanse().water() && hazards.cleanse().milk());
        assertFalse(hazards.corrosion().levels().contains(AcidRainLevel.ACID), "the mild storm keeps armour intact");
        assertTrue(hazards.puddles().damage() <= 2.0, "a puddle tick stays at most one heart");
    }

    @Test
    void absurdHazardValuesAreClamped() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("acid-rain.hazards.puddles.interval-seconds", 0);
        yaml.set("acid-rain.hazards.puddles.min-distance", 30);
        yaml.set("acid-rain.hazards.puddles.max-distance", 2);
        yaml.set("acid-rain.hazards.armor-corrosion.levels", java.util.List.of("NOPE"));
        AcidRainHazardSettings hazards = AcidRainSettingsLoader.load(yaml).settings().hazards();

        assertTrue(hazards.puddles().intervalSeconds() >= 3);
        assertTrue(hazards.puddles().maxDistance() > hazards.puddles().minDistance());
        assertFalse(hazards.corrosion().levels().isEmpty(), "unknown levels fall back to the defaults");
    }
}
