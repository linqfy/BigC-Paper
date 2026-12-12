package dev.linqfy.bigCasares.module.runtime;

import org.bukkit.inventory.ItemStack;

import java.util.Base64;

public final class InventoryPayloadLimit {

    public static final int ITEM_BYTES = 1024 * 1024;
    public static final int INVENTORY_BYTES = 4 * ITEM_BYTES;

    private InventoryPayloadLimit() {
    }

    public static int requireSize(byte[] serialized, int remainingBytes) {
        if (serialized.length > remainingBytes) {
            throw new IllegalStateException("El inventario supera el tamaño permitido para guardarlo.");
        }
        return serialized.length;
    }

    public static String encode(byte[] serialized, int maxBytes) {
        requireSize(serialized, maxBytes);
        return Base64.getEncoder().encodeToString(serialized);
    }

    public static String encodeInventory(ItemStack[] contents) {
        ItemStack[] normalized = new ItemStack[contents.length];
        for (int slot = 0; slot < contents.length; slot++) {
            normalized[slot] = contents[slot] == null ? ItemStack.empty() : contents[slot];
        }
        return encode(ItemStack.serializeItemsAsBytes(normalized), INVENTORY_BYTES);
    }
}
