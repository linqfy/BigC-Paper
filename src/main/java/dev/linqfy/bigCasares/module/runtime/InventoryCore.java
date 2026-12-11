package dev.linqfy.bigCasares.module.runtime;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Shared boundary for BigCasares inventory writes and detached snapshots.
 * Call on the server thread. Features own their durable recovery records and
 * decide when to defer for another module's custody.
 */
public final class InventoryCore {
    private static ReplacementListener history;

    private InventoryCore() {
    }

    public static AutoCloseable observeReplacements(ReplacementListener listener) {
        Objects.requireNonNull(listener, "listener");
        if (history != null) {
            throw new IllegalStateException("Inventory history is already active");
        }
        history = listener;
        return () -> {
            if (history == listener) {
                history = null;
            }
        };
    }

    public static boolean ownedByOther(Server server, UUID playerId, InventoryCustody self) {
        return InventoryCustody.ownedByOther(server, playerId, self);
    }

    /** Captures numbered slots, including equipment and offhand, in Bukkit order. */
    public static ItemStack[] snapshot(Player player) {
        return copy(player.getInventory().getContents());
    }

    public static ItemStack[] storage(Player player) {
        return storage(player.getInventory());
    }

    public static ItemStack[] storage(Inventory inventory) {
        return copy(inventory.getStorageContents());
    }

    public static ItemStack[] armor(Player player) {
        return copy(player.getInventory().getArmorContents());
    }

    /** Also captures transient state for rollback during a live operation. */
    public static Checkpoint checkpoint(Player player) {
        return new Checkpoint(player.getUniqueId(), snapshot(player), cursor(player), heldItemSlot(player));
    }

    public static Checkpoint checkpoint(UUID playerId, ItemStack[] contents, ItemStack cursor, int heldItemSlot) {
        return new Checkpoint(playerId, copy(contents), copy(cursor), heldItemSlot);
    }

    /** Writes the numbered slots. The cursor and held slot belong to the calling workflow. */
    public static void restore(Player player, ItemStack[] contents) {
        ItemStack[] detached = copy(contents);
        beforeReplacement(player, Replacement.RESTORE);
        player.getInventory().setContents(detached);
    }

    /** Used for rollback and for history restores that have already saved a backup. */
    public static void restore(Player player, Checkpoint checkpoint) {
        if (!checkpoint.playerId.equals(player.getUniqueId())) {
            throw new IllegalArgumentException("Inventory checkpoint belongs to another player");
        }
        player.getInventory().setContents(copy(checkpoint.contents));
        setCursor(player, checkpoint.cursor);
        setHeldItemSlot(player, checkpoint.heldItemSlot);
    }

    /** Clears the numbered slots and leaves the cursor in place. */
    public static void clear(Player player) {
        beforeReplacement(player, Replacement.CLEAR);
        player.getInventory().clear();
    }

    private static void beforeReplacement(Player player, Replacement replacement) {
        if (history != null) {
            history.beforeReplacement(player, replacement);
        }
    }

    public static int size(Player player) {
        return player.getInventory().getSize();
    }

    public static int firstEmpty(Player player) {
        return player.getInventory().firstEmpty();
    }

    /** Returns true when the player's storage slots can accept the entire stack without leaving leftovers. */
    public static boolean canFit(Player player, ItemStack item) {
        if (item == null || isAir(item.getType()) || item.getAmount() <= 0) {
            return true;
        }
        boolean hasServer = org.bukkit.Bukkit.getServer() != null;
        int maxStack = hasServer ? Math.max(1, item.getMaxStackSize()) : 64;
        long free = 0L;
        for (ItemStack slot : storage(player)) {
            if (slot == null || isAir(slot.getType())) {
                free += maxStack;
            } else if (hasServer ? slot.isSimilar(item) : slot.getType() == item.getType()) {
                free += Math.max(0, maxStack - slot.getAmount());
            }
            if (free >= item.getAmount()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAir(org.bukkit.Material material) {
        return material == null
            || material == org.bukkit.Material.AIR
            || material == org.bukkit.Material.CAVE_AIR
            || material == org.bukkit.Material.VOID_AIR;
    }

    public static int heldItemSlot(Player player) {
        return player.getInventory().getHeldItemSlot();
    }

    public static ItemStack getItem(Player player, int slot) {
        return getItem(player.getInventory(), slot);
    }

    public static ItemStack getItem(Inventory inventory, int slot) {
        return copy(inventory.getItem(slot));
    }

    public static ItemStack getItem(Player player, EquipmentSlot slot) {
        return copy(player.getInventory().getItem(slot));
    }

    public static ItemStack mainHand(Player player) {
        return copy(player.getInventory().getItemInMainHand());
    }

    public static ItemStack offHand(Player player) {
        return copy(player.getInventory().getItemInOffHand());
    }

    public static ItemStack helmet(Player player) {
        return copy(player.getInventory().getHelmet());
    }

    public static ItemStack chestplate(Player player) {
        return copy(player.getInventory().getChestplate());
    }

    public static ItemStack leggings(Player player) {
        return copy(player.getInventory().getLeggings());
    }

    public static ItemStack boots(Player player) {
        return copy(player.getInventory().getBoots());
    }

    public static ItemStack cursor(Player player) {
        return copy(player.getItemOnCursor());
    }

    public static void setStorage(Player player, ItemStack[] contents) {
        setStorage(player.getInventory(), contents);
    }

    public static void setStorage(Inventory inventory, ItemStack[] contents) {
        inventory.setStorageContents(copy(contents));
    }

    public static void setArmor(Player player, ItemStack[] contents) {
        player.getInventory().setArmorContents(copy(contents));
    }

    public static void setItem(Player player, int slot, ItemStack item) {
        setItem(player.getInventory(), slot, item);
    }

    public static void setItem(Inventory inventory, int slot, ItemStack item) {
        inventory.setItem(slot, copy(item));
    }

    public static void setItem(Player player, EquipmentSlot slot, ItemStack item) {
        player.getInventory().setItem(slot, copy(item));
    }

    /** For synchronous event edits where vanilla still holds a reference to the same stack. */
    public static void editItem(Player player, EquipmentSlot slot, Consumer<ItemStack> edit) {
        edit.accept(player.getInventory().getItem(slot));
    }

    /** Synchronously edits existing stacks in place. Changing array entries does not replace inventory slots. */
    public static void editContents(Inventory inventory, Consumer<ItemStack[]> edit) {
        edit.accept(inventory.getContents());
    }

    /** Synchronously edits existing storage stacks. Changing array entries does not replace inventory slots. */
    public static void editStorage(Inventory inventory, Consumer<ItemStack[]> edit) {
        edit.accept(inventory.getStorageContents());
    }

    public static void setItemInMainHand(Player player, ItemStack item) {
        player.getInventory().setItemInMainHand(copy(item));
    }

    public static void setItemInOffHand(Player player, ItemStack item) {
        player.getInventory().setItemInOffHand(copy(item));
    }

    public static void setHelmet(Player player, ItemStack item) {
        player.getInventory().setHelmet(copy(item));
    }

    public static void setChestplate(Player player, ItemStack item) {
        player.getInventory().setChestplate(copy(item));
    }

    public static void setLeggings(Player player, ItemStack item) {
        player.getInventory().setLeggings(copy(item));
    }

    public static void setBoots(Player player, ItemStack item) {
        player.getInventory().setBoots(copy(item));
    }

    public static void setHeldItemSlot(Player player, int slot) {
        player.getInventory().setHeldItemSlot(slot);
    }

    public static void setCursor(Player player, ItemStack item) {
        player.setItemOnCursor(copy(item));
    }

    public static Map<Integer, ItemStack> addItem(Player player, ItemStack... items) {
        return addItem(player.getInventory(), items);
    }

    public static Map<Integer, ItemStack> addItem(Inventory inventory, ItemStack... items) {
        return inventory.addItem(copy(items));
    }

    public static Map<Integer, ItemStack> removeItem(Player player, ItemStack... items) {
        return player.getInventory().removeItem(copy(items));
    }

    public static void damageItem(Player player, EquipmentSlot slot, int amount) {
        player.damageItemStack(slot, amount);
    }

    private static ItemStack[] copy(ItemStack[] source) {
        ItemStack[] result = new ItemStack[source.length];
        for (int slot = 0; slot < source.length; slot++) {
            result[slot] = copy(source[slot]);
        }
        return result;
    }

    private static ItemStack copy(ItemStack stack) {
        return stack == null ? null : stack.clone();
    }

    public enum Replacement {
        CLEAR,
        RESTORE
    }

    @FunctionalInterface
    public interface ReplacementListener {
        void beforeReplacement(Player player, Replacement replacement);
    }

    public static final class Checkpoint {
        private final UUID playerId;
        private final ItemStack[] contents;
        private final ItemStack cursor;
        private final int heldItemSlot;

        private Checkpoint(UUID playerId, ItemStack[] contents, ItemStack cursor, int heldItemSlot) {
            if (heldItemSlot < 0 || heldItemSlot > 8) {
                throw new IllegalArgumentException("Invalid held slot: " + heldItemSlot);
            }
            this.playerId = Objects.requireNonNull(playerId, "playerId");
            this.contents = contents;
            this.cursor = cursor;
            this.heldItemSlot = heldItemSlot;
        }

        public ItemStack[] contents() {
            return copy(contents);
        }

        public ItemStack cursor() {
            return copy(cursor);
        }

        public int heldItemSlot() {
            return heldItemSlot;
        }

        /** Checks that a delayed inventory replacement still has the state it backed up. */
        public boolean matches(Player player) {
            return playerId.equals(player.getUniqueId())
                && Arrays.equals(contents, player.getInventory().getContents())
                && Objects.equals(cursor, player.getItemOnCursor());
        }
    }
}
