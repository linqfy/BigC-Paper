package dev.linqfy.bigCasares.module.runtime;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryCoreTest {
    @Test
    void reportsInventoryBeforeReplacementAndStopsReportingWhenUnregistered() throws Exception {
        TestInventory inventory = new TestInventory();
        inventory.contents[0] = new ItemStack(Material.GOLD_INGOT, 3);
        List<Integer> recordedAmounts = new ArrayList<>();

        try (var history = InventoryCore.observeReplacements((player, replacement) ->
            recordedAmounts.add(InventoryCore.snapshot(player)[0].getAmount()))) {
            ItemStack[] replacement = new ItemStack[43];
            replacement[0] = new ItemStack(Material.DIAMOND, 5);
            InventoryCore.restore(inventory.player, replacement);
            InventoryCore.clear(inventory.player);
        }
        InventoryCore.clear(inventory.player);

        assertEquals(List.of(3, 5), recordedAmounts);
    }

    @Test
    void capturesAndRestoresAbsoluteSlotsAndKeepsTheSnapshotIndependent() {
        TestInventory inventory = new TestInventory();
        inventory.contents[0] = new ItemStack(Material.STONE, 7);
        inventory.contents[39] = new ItemStack(Material.IRON_HELMET);
        inventory.contents[40] = new ItemStack(Material.SHIELD);
        inventory.contents[42] = new ItemStack(Material.SADDLE);

        ItemStack[] saved = InventoryCore.snapshot(inventory.player);
        inventory.contents[0].setAmount(1);
        InventoryCore.clear(inventory.player);
        InventoryCore.restore(inventory.player, saved);

        assertEquals(7, inventory.contents[0].getAmount());
        assertEquals(Material.IRON_HELMET, inventory.contents[39].getType());
        assertEquals(Material.SHIELD, inventory.contents[40].getType());
        assertEquals(Material.SADDLE, inventory.contents[42].getType());
        assertNull(inventory.contents[1]);
        inventory.contents[0].setAmount(2);
        assertEquals(7, saved[0].getAmount());
    }

    @Test
    void checkpointRestoresCursorAndSelectedSlotForTheSamePlayerOnly() {
        TestInventory inventory = new TestInventory();
        inventory.contents[5] = new ItemStack(Material.DIAMOND);
        inventory.cursor = new ItemStack(Material.APPLE, 3);
        inventory.selected = 5;
        InventoryCore.Checkpoint saved = InventoryCore.checkpoint(inventory.player);
        TestInventory other = new TestInventory();
        InventoryCore.clear(inventory.player);
        assertFalse(saved.matches(inventory.player));
        assertEquals(3, inventory.cursor.getAmount());
        inventory.cursor.setAmount(1);
        InventoryCore.setHeldItemSlot(inventory.player, 1);
        assertThrows(IllegalArgumentException.class, () -> InventoryCore.restore(other.player, saved));
        assertNull(other.contents[5]);

        InventoryCore.restore(inventory.player, saved);
        assertEquals(Material.DIAMOND, inventory.contents[5].getType());
        assertEquals(3, inventory.cursor.getAmount());
        assertEquals(5, inventory.selected);
    }

    @Test
    void delayedReplacementRejectsAChangeInSlotsOrCursor() {
        TestInventory inventory = new TestInventory();
        InventoryCore.Checkpoint saved = InventoryCore.checkpoint(inventory.player);
        assertTrue(saved.matches(inventory.player));

        inventory.contents[4] = new ItemStack(Material.STONE);
        assertFalse(saved.matches(inventory.player));
        inventory.contents[4] = null;
        inventory.cursor = new ItemStack(Material.APPLE);
        assertFalse(saved.matches(inventory.player));
    }

    @Test
    void deliveryReportsOverflowWithoutMutatingTheOfferedStack() {
        TestInventory inventory = new TestInventory();
        ItemStack offered = new ItemStack(Material.STONE, 7);
        var overflow = InventoryCore.addItem(inventory.player, offered);

        assertEquals(4, inventory.contents[0].getAmount());
        assertEquals(3, overflow.get(0).getAmount());
        assertEquals(7, offered.getAmount());
    }

    @Test
    void canFitChecksStorageSlotsWithoutMutatingInventory() {
        TestInventory inventory = new TestInventory();
        for (int i = 0; i < 36; i++) {
            inventory.contents[i] = new ItemStack(Material.DIRT, 64);
        }
        inventory.contents[0] = new ItemStack(Material.DIAMOND, 60);

        assertTrue(InventoryCore.canFit(inventory.player, new ItemStack(Material.DIAMOND, 4)));
        assertFalse(InventoryCore.canFit(inventory.player, new ItemStack(Material.DIAMOND, 5)));
        assertFalse(InventoryCore.canFit(inventory.player, new ItemStack(Material.EMERALD, 1)));
    }

    private static final class TestInventory {
        private final UUID id = UUID.randomUUID();
        private ItemStack[] contents = new ItemStack[43];
        private ItemStack cursor;
        private int selected;

        private final PlayerInventory inventory = proxy(PlayerInventory.class, (target, method, args) ->
            switch (method.getName()) {
                case "getContents" -> contents.clone();
                case "getStorageContents" -> java.util.Arrays.copyOf(contents, 36);
                case "setContents" -> {
                    contents = ((ItemStack[]) args[0]).clone();
                    yield null;
                }
                case "clear" -> {
                    contents = new ItemStack[contents.length];
                    yield null;
                }
                case "getHeldItemSlot" -> selected;
                case "setHeldItemSlot" -> {
                    selected = (int) args[0];
                    yield null;
                }
                case "addItem" -> {
                    ItemStack offered = ((ItemStack[]) args[0])[0];
                    contents[0] = new ItemStack(offered.getType(), 4);
                    offered.setAmount(3);
                    yield new HashMap<>(Map.of(0, offered));
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });

        private final Player player = proxy(Player.class, (target, method, args) -> switch (method.getName()) {
            case "getInventory" -> inventory;
            case "getUniqueId" -> id;
            case "getItemOnCursor" -> cursor;
            case "setItemOnCursor" -> {
                cursor = (ItemStack) args[0];
                yield null;
            }
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}
