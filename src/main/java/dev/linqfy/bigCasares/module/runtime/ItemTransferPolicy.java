package dev.linqfy.bigCasares.module.runtime;

import dev.linqfy.bigCasares.modules.auth.AuthSensitiveItems;
import dev.linqfy.bigCasares.modules.netheritequest.BossSoulItem;
import dev.linqfy.bigCasares.modules.netheritequest.SoulboundArmor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Container;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.persistence.PersistentDataType;

public final class ItemTransferPolicy {

    private static final NamespacedKey TEMPORARY_KIT = new NamespacedKey("bigcasares", "temporary_kit");
    private static final int MAX_CONTAINER_DEPTH = 16;

    private ItemTransferPolicy() {
    }

    public static ItemStack temporaryKit(ItemStack item) {
        var meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(TEMPORARY_KIT, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    public static boolean canTrade(ItemStack item) {
        return canTrade(item, 0);
    }

    private static boolean canTrade(ItemStack item, int depth) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) {
            return true;
        }
        var meta = item.getItemMeta();
        if (depth >= MAX_CONTAINER_DEPTH || AuthSensitiveItems.isQrMap(item) || BossSoulItem.isSoul(item)
            || SoulboundArmor.isSoulbound(item)
            || meta.getPersistentDataContainer().has(TEMPORARY_KIT, PersistentDataType.BYTE)) {
            return false;
        }
        if (meta instanceof BundleMeta bundle) {
            for (ItemStack nested : bundle.getItems()) {
                if (!canTrade(nested, depth + 1)) {
                    return false;
                }
            }
        } else if (meta instanceof BlockStateMeta block && block.hasBlockState()
            && block.getBlockState() instanceof Container container) {
            for (ItemStack nested : container.getSnapshotInventory().getContents()) {
                if (!canTrade(nested, depth + 1)) {
                    return false;
                }
            }
        }
        return true;
    }
}
