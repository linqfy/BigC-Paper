package dev.linqfy.bigCasares.modules.wheelchair;

import dev.linqfy.bigCasares.items.CatalogBackedCustomItem;
import dev.linqfy.bigCasares.items.CustomItemRegistry;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public final class WheelchairItem extends CatalogBackedCustomItem {

    public static final String ID = "wheelchair";
    public static final int MODEL_DATA = 1025;

    public WheelchairItem(CustomItemRegistry registry, NamespacedKey legacyItemKey) {
        super(registry, ID, MODEL_DATA, legacyItemKey);
    }

    @Override
    public void onConsume(Player player, ItemStack consumedItem) {
        // No se come: se coloca en el piso.
    }
}
