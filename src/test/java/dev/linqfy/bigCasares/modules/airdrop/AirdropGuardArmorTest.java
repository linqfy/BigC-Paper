package dev.linqfy.bigCasares.modules.airdrop;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AirdropGuardArmorTest {

    @Test
    void onlyTheTopQualityGuardWearsNetheriteArmor() {
        AirdropQualitySettings settings = AirdropQualitySettings.defaults();

        for (AirdropQuality quality : AirdropQuality.values()) {
            AirdropGuardLoadout loadout = AirdropGuardLoadout.forProfile(settings.profile(quality));
            boolean ghistic = quality == AirdropQuality.GHISTIC;

            assertEquals(ghistic, loadout.helmet() == Material.NETHERITE_HELMET, quality.name());
            assertEquals(ghistic, loadout.chestplate() == Material.NETHERITE_CHESTPLATE, quality.name());
            assertEquals(ghistic, loadout.leggings() == Material.NETHERITE_LEGGINGS, quality.name());
            assertEquals(ghistic, loadout.boots() == Material.NETHERITE_BOOTS, quality.name());
        }
    }

    @Test
    void netheriteArmorNeverDropsEvenWhenTheQualityChanceIsHigh() {
        for (Material armor : new Material[] {
            Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE,
            Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS
        }) {
            assertEquals(0.0, AirdropGuardEquipment.dropChance(armor, 1.0), armor.name());
            assertEquals(0.0, AirdropGuardEquipment.dropChance(armor, 0.01), armor.name());
        }

        assertEquals(1.0, AirdropGuardEquipment.dropChance(Material.DIAMOND_CHESTPLATE, 1.0));
        assertEquals(0.5, AirdropGuardEquipment.dropChance(Material.NETHERITE_SWORD, 0.5));
        assertTrue(AirdropGuardEquipment.isNetheriteArmor(Material.NETHERITE_CHESTPLATE));
        assertFalse(AirdropGuardEquipment.isNetheriteArmor(Material.DIAMOND_CHESTPLATE));
    }
}
