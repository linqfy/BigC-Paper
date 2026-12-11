package dev.linqfy.bigCasares.modules.inventoryhistory;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

public final class InventoryHistoryPreview implements Listener, AutoCloseable {
    private static final int SIZE = 54;
    private static final int LEGEND_SLOT = 45;
    private static final int CURSOR_SLOT = 53;
    private final Server server;

    public InventoryHistoryPreview(Server server) {
        this.server = server;
    }

    boolean open(Player viewer, InventoryHistoryService.Snapshot snapshot) {
        ItemStack[] contents = snapshot.contents();
        if (contents.length > LEGEND_SLOT) {
            return false;
        }
        PreviewHolder holder = new PreviewHolder(this);
        String title = "Historial de " + snapshot.metadata().playerName();
        Inventory preview = server.createInventory(holder, SIZE, Component.text(title));
        holder.inventory = preview;
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            if (item != null && !item.getType().isAir()) {
                preview.setItem(slot, item.clone());
            }
        }
        ItemStack cursor = snapshot.cursor();
        if (cursor != null && !cursor.getType().isAir()) {
            preview.setItem(CURSOR_SLOT, cursor.clone());
        }
        ItemStack legend = new ItemStack(Material.BOOK);
        ItemMeta meta = legend.getItemMeta();
        meta.displayName(Component.text("Distribución del inventario guardado"));
        meta.lore(List.of(
            Component.text("Copia: " + snapshot.metadata().id()),
            Component.text("Fecha (UTC): " + snapshot.metadata().createdAt()),
            Component.text("Fila 1: barra rápida. Selección guardada: " + (snapshot.heldSlot() + 1)),
            Component.text("Filas 2 a 4: almacenamiento"),
            Component.text("Fila 5: botas, pantalones, pechera, casco y mano secundaria"),
            Component.text("La fila 5 también muestra los espacios de cuerpo y montura"),
            Component.text("Última casilla: objeto que estaba en el cursor")
        ));
        legend.setItemMeta(meta);
        preview.setItem(LEGEND_SLOT, legend);
        return viewer.openInventory(preview) != null;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent event) {
        if (isHistoryPreview(event.getView().getTopInventory())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent event) {
        if (isHistoryPreview(event.getView().getTopInventory())) {
            event.setCancelled(true);
        }
    }

    @Override
    public void close() {
        for (Player player : server.getOnlinePlayers()) {
            if (isPreview(player.getOpenInventory().getTopInventory())) {
                player.closeInventory();
            }
        }
    }

    public static boolean isHistoryPreview(Inventory inventory) {
        return inventory.getHolder() instanceof PreviewHolder;
    }

    private boolean isPreview(Inventory inventory) {
        return inventory.getHolder() instanceof PreviewHolder holder && holder.owner == this;
    }

    private static final class PreviewHolder implements InventoryHolder {
        private final InventoryHistoryPreview owner;
        private Inventory inventory;

        private PreviewHolder(InventoryHistoryPreview owner) {
            this.owner = owner;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
