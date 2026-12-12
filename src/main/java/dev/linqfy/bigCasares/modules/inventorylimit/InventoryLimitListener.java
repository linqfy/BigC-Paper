package dev.linqfy.bigCasares.modules.inventorylimit;

import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;

public final class InventoryLimitListener implements Listener {

    private final InventoryLimitModule module;
    private final InventoryLimitService service;

    public InventoryLimitListener(InventoryLimitModule module, InventoryLimitService service) {
        this.module = module;
        this.service = service;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        ItemStack stack = event.getItem().getItemStack();
        java.util.Map<Material, Integer> incoming = service.countLimitedItemsInStack(stack);
        for (java.util.Map.Entry<Material, Integer> entry : incoming.entrySet()) {
            if (!service.canAccept(player, entry.getKey(), entry.getValue())) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player
            && (!service.countLimitedItemsInStack(event.getCurrentItem()).isEmpty()
                || !service.countLimitedItemsInStack(event.getCursor()).isEmpty()
                || event.getHotbarButton() >= 0
                    && !service.countLimitedItemsInStack(InventoryCore.getItem(player, event.getHotbarButton())).isEmpty())) {
            module.enforceLater(player);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player
            && !service.countLimitedItemsInStack(event.getOldCursor()).isEmpty()) {
            module.enforceLater(player);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        boolean triggerEnforce = false;
        
        java.util.Map<Material, Integer> mainCounts = service.countLimitedItemsInStack(event.getMainHandItem());
        for (java.util.Map.Entry<Material, Integer> entry : mainCounts.entrySet()) {
            if (!service.canAccept(event.getPlayer(), entry.getKey(), 0)) {
                triggerEnforce = true;
                break;
            }
        }
        
        if (!triggerEnforce) {
            java.util.Map<Material, Integer> offCounts = service.countLimitedItemsInStack(event.getOffHandItem());
            for (java.util.Map.Entry<Material, Integer> entry : offCounts.entrySet()) {
                if (!service.canAccept(event.getPlayer(), entry.getKey(), 0)) {
                    triggerEnforce = true;
                    break;
                }
            }
        }
        
        if (triggerEnforce) {
            module.enforceLater(event.getPlayer());
        }
    }

    private Material typeOf(ItemStack stack) {
        return stack == null ? Material.AIR : stack.getType();
    }
}
