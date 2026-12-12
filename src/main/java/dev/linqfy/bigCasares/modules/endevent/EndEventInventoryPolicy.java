package dev.linqfy.bigCasares.modules.endevent;

import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import org.bukkit.Material;
import org.bukkit.block.Container;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.CrossbowMeta;

import java.util.ArrayList;
import java.util.List;

public final class EndEventInventoryPolicy {

    public int removeForbidden(Player player) {
        int removed = 0;
        ItemStack[] storage = InventoryCore.storage(player);
        for (int slot = 0; slot < storage.length; slot++) {
            Removal removal = clean(storage[slot]);
            storage[slot] = removal.item();
            removed += removal.removed();
        }
        InventoryCore.setStorage(player, storage);
        ItemStack[] armor = InventoryCore.armor(player);
        for (int slot = 0; slot < armor.length; slot++) {
            Removal removal = clean(armor[slot]);
            armor[slot] = removal.item();
            removed += removal.removed();
        }
        InventoryCore.setArmor(player, armor);
        Removal offhand = clean(InventoryCore.offHand(player));
        InventoryCore.setItemInOffHand(player, offhand.item());
        removed += offhand.removed();
        Removal cursor = clean(InventoryCore.cursor(player));
        InventoryCore.setCursor(player, cursor.item());
        return removed + cursor.removed();
    }

    private Removal clean(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return new Removal(item, 0);
        }
        if (EndEventPotionPolicy.isForbidden(item.getType())) {
            return new Removal(null, item.getAmount());
        }
        int removed = 0;
        if (item.getItemMeta() instanceof CrossbowMeta crossbow) {
            List<ItemStack> kept = new ArrayList<>();
            for (ItemStack projectile : crossbow.getChargedProjectiles()) {
                if (EndEventPotionPolicy.isForbidden(projectile.getType())) {
                    removed += projectile.getAmount();
                } else {
                    kept.add(projectile);
                }
            }
            if (removed > 0) {
                crossbow.setChargedProjectiles(kept);
                item.setItemMeta(crossbow);
            }
        } else if (item.getItemMeta() instanceof BundleMeta bundle) {
            List<ItemStack> cleaned = new ArrayList<>();
            for (ItemStack nested : bundle.getItems()) {
                Removal removal = clean(nested);
                removed += removal.removed();
                if (removal.item() != null) {
                    cleaned.add(removal.item());
                }
            }
            bundle.setItems(cleaned);
            item.setItemMeta(bundle);
        } else if (item.getItemMeta() instanceof BlockStateMeta meta
            && meta.hasBlockState() && meta.getBlockState() instanceof Container container) {
            var inventory = container.getSnapshotInventory();
            ItemStack[] contents = inventory.getContents();
            for (int slot = 0; slot < contents.length; slot++) {
                Removal removal = clean(contents[slot]);
                contents[slot] = removal.item();
                removed += removal.removed();
            }
            inventory.setContents(contents);
            meta.setBlockState(container);
            item.setItemMeta(meta);
        }
        return new Removal(item, removed);
    }

    private record Removal(ItemStack item, int removed) {
    }
}
