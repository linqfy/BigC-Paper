package dev.linqfy.bigCasares.modules.auth;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

public final class AuthSensitiveItems {

    static final NamespacedKey QR_MAP = new NamespacedKey("bigcasares", "auth_qr_map");

    private AuthSensitiveItems() {
    }

    public static boolean isQrMap(ItemStack item) {
        return item != null && item.getType() != Material.AIR && item.hasItemMeta()
            && item.getItemMeta().getPersistentDataContainer().has(QR_MAP, PersistentDataType.BYTE);
    }
}
