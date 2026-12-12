package dev.linqfy.bigCasares.modules.relleno;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RellenoLootTest {

    @Test
    void onlyTheWorldStructureChestsGetFiller() {
        assertTrue(RellenoLoot.isStructureChest("minecraft", "chests/village/village_plains_house"));
        assertTrue(RellenoLoot.isStructureChest("minecraft", "chests/simple_dungeon"));
        assertTrue(RellenoLoot.isStructureChest("minecraft", "chests/stronghold_library"));
        assertTrue(RellenoLoot.isStructureChest("minecraft", "chests/end_city_treasure"));
        assertTrue(RellenoLoot.isStructureChest("minecraft", "chests/trial_chambers/corridor"));
        assertFalse(RellenoLoot.isStructureChest("minecraft", "chests/spawn_bonus_chest"));
        assertFalse(RellenoLoot.isStructureChest("minecraft", "chests/trial_chambers/reward_ominous"));
        assertFalse(RellenoLoot.isStructureChest("minecraft", "archaeology/desert_pyramid"));
        assertFalse(RellenoLoot.isStructureChest("minecraft", "entities/zombie"));
        assertFalse(RellenoLoot.isStructureChest("caichet", "chests/hotel"));
    }

    @Test
    void aChestNeverGetsMoreThanTwoNorTheSameItemTwice() {
        RellenoLoot loot = new RellenoLoot(new RellenoSettings(1.0, 1.0, 2));
        Random random = new Random(7);
        for (int i = 0; i < 5_000; i++) {
            List<RellenoItem> rolled = loot.roll(random);
            assertEquals(2, rolled.size());
            assertEquals(2, new HashSet<>(rolled).size(), rolled.toString());
        }
    }

    @Test
    void theCapAndTheChanceAreRespected() {
        Random random = new Random(3);
        RellenoLoot single = new RellenoLoot(new RellenoSettings(1.0, 1.0, 1));
        RellenoLoot never = new RellenoLoot(new RellenoSettings(0.0, 1.0, 2));
        for (int i = 0; i < 1_000; i++) {
            assertEquals(1, single.roll(random).size());
            assertTrue(never.roll(random).isEmpty());
        }
    }

    @Test
    void withTheDefaultsFillerIsRare() {
        RellenoLoot loot = new RellenoLoot(RellenoSettings.defaults());
        Random random = new Random(11);
        int chests = 100_000;
        int withFiller = 0;
        int withTwo = 0;
        for (int i = 0; i < chests; i++) {
            int size = loot.roll(random).size();
            assertTrue(size <= 2);
            withFiller += size > 0 ? 1 : 0;
            withTwo += size == 2 ? 1 : 0;
        }
        assertTrue(withFiller > chests * 0.05 && withFiller < chests * 0.07, "with filler: " + withFiller);
        assertTrue(withTwo > chests * 0.008 && withTwo < chests * 0.016, "with two: " + withTwo);
    }

    @Test
    void everyItemCanComeOut() {
        RellenoLoot loot = new RellenoLoot(new RellenoSettings(1.0, 1.0, 2));
        Random random = new Random(5);
        HashSet<RellenoItem> seen = new HashSet<>();
        for (int i = 0; i < 2_000; i++) {
            seen.addAll(loot.roll(random));
        }
        assertEquals(RellenoItem.values().length, seen.size());
    }

    @Test
    void settingsCannotGoAboveTwoPerChest() {
        assertEquals(2, new RellenoSettings(0.5, 0.5, 9).maxPerChest());
        assertEquals(0, new RellenoSettings(0.5, 0.5, -3).maxPerChest());
        assertEquals(1.0, new RellenoSettings(4.0, Double.NaN, 2).chestChance());
        assertEquals(0.0, new RellenoSettings(4.0, Double.NaN, 2).secondChance());
    }
}
