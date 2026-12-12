package dev.linqfy.bigCasares.modules.worldpacks;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldPackLootGuardTest {

    @Test
    void blocksProgressionItemsWithoutTouchingNormalLoot() {
        assertTrue(WorldPackLootGuard.restricted(Material.NETHERITE_CHESTPLATE));
        assertTrue(WorldPackLootGuard.restricted(Material.NETHERITE_INGOT));
        assertTrue(WorldPackLootGuard.restricted(Material.ANCIENT_DEBRIS));
        assertTrue(WorldPackLootGuard.restricted(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE));
        assertTrue(WorldPackLootGuard.restricted(Material.ENCHANTED_GOLDEN_APPLE));
        assertTrue(WorldPackLootGuard.restricted(Material.ELYTRA));
        assertFalse(WorldPackLootGuard.restricted(Material.DIAMOND_CHESTPLATE));
        assertFalse(WorldPackLootGuard.restricted(Material.GOLDEN_APPLE));
        assertFalse(WorldPackLootGuard.restricted(Material.AIR));
        assertFalse(WorldPackLootGuard.restricted(null));
    }
}
