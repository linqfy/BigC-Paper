package dev.linqfy.bigCasares.modules.worldpacks;

import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.LootGenerateEvent;

import java.util.Set;

/**
 * Runtime loot guard for packs that must stay byte-identical (all-rights-reserved packs).
 * It removes progression-breaking items after the loot table generated them, so no pack
 * file is modified.
 */
final class WorldPackLootGuard implements Listener {

    private static final Set<Material> RESTRICTED = Set.of(
        Material.NETHERITE_HELMET,
        Material.NETHERITE_CHESTPLATE,
        Material.NETHERITE_LEGGINGS,
        Material.NETHERITE_BOOTS,
        Material.NETHERITE_SWORD,
        Material.NETHERITE_AXE,
        Material.NETHERITE_PICKAXE,
        Material.NETHERITE_SHOVEL,
        Material.NETHERITE_HOE,
        Material.NETHERITE_INGOT,
        Material.NETHERITE_SCRAP,
        Material.NETHERITE_BLOCK,
        Material.ANCIENT_DEBRIS,
        Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE,
        Material.ENCHANTED_GOLDEN_APPLE,
        Material.ELYTRA
    );

    static boolean restricted(Material material) {
        return material != null && RESTRICTED.contains(material);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onLoot(LootGenerateEvent event) {
        event.getLoot().removeIf(stack -> stack != null && restricted(stack.getType()));
    }
}
