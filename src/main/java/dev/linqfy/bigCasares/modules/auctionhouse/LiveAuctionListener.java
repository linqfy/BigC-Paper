package dev.linqfy.bigCasares.modules.auctionhouse;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Clicks in the live auction's chest menu (nothing can be moved in or out) and players leaving the server. */
final class LiveAuctionListener implements Listener {

    private final LiveAuctionController controller;

    LiveAuctionListener(LiveAuctionController controller) {
        this.controller = controller;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof LiveAuctionMenus.Holder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        switch (event.getRawSlot()) {
            case LiveAuctionMenus.SLOT_BID -> { if (holder.minimum > 0) controller.bid(player, holder.minimum, holder.seen, holder.lot); }
            case LiveAuctionMenus.SLOT_RAISE -> { if (holder.raised > 0) controller.bid(player, holder.raised, holder.seen, holder.lot); }
            case LiveAuctionMenus.SLOT_TYPED -> {
                if (holder.minimum > 0) {
                    player.closeInventory();
                    player.sendMessage("§eEscribí §f/subastas pujar <monto> §e(mínimo " + AuctionFormat.money(holder.minimum) + ").");
                }
            }
            default -> { }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof LiveAuctionMenus.Holder) event.setCancelled(true);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        controller.recoverDeposits(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        controller.quit(event.getPlayer());
    }
}
