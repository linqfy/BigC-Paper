package dev.linqfy.bigCasares.modules.inventoryhistory;

import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryHistoryPreviewTest {
    @Test
    void blocksHotbarSwapsAndDragsInThePreviewView() throws ReflectiveOperationException {
        var preview = new InventoryHistoryPreview(null);
        var constructor = Class.forName(InventoryHistoryPreview.class.getName() + "$PreviewHolder")
            .getDeclaredConstructor(InventoryHistoryPreview.class);
        constructor.setAccessible(true);
        InventoryView view = view((InventoryHolder) constructor.newInstance(preview));
        ItemStack stack = new ItemStack(Material.STONE);

        InventoryClickEvent swap = new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER,
            0, ClickType.NUMBER_KEY, InventoryAction.HOTBAR_SWAP, 0);
        InventoryDragEvent drag = new InventoryDragEvent(view, null, stack, false, Map.of(0, stack, 54, stack));
        InventoryClickEvent ordinary = new InventoryClickEvent(view(null), InventoryType.SlotType.CONTAINER,
            0, ClickType.NUMBER_KEY, InventoryAction.HOTBAR_SWAP, 0);

        preview.onClick(swap);
        preview.onDrag(drag);
        preview.onClick(ordinary);

        assertTrue(swap.isCancelled());
        assertTrue(drag.isCancelled());
        assertFalse(ordinary.isCancelled());
    }

    private static InventoryView view(InventoryHolder holder) {
        Inventory inventory = proxy(Inventory.class, (target, method, args) -> switch (method.getName()) {
            case "getHolder" -> holder;
            default -> throw new UnsupportedOperationException(method.getName());
        });
        return proxy(InventoryView.class, (target, method, args) -> switch (method.getName()) {
            case "getTopInventory" -> inventory;
            case "convertSlot" -> (int) args[0] % 54;
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}
