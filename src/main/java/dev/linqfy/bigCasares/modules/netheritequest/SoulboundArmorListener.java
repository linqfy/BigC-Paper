package dev.linqfy.bigCasares.modules.netheritequest;

import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EnchantingInventory;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.SmithingInventory;

/**
 * Keeps soulbound quest armor with its owner: it cannot be dropped by hand, stored in containers, picked up by
 * anyone else, put on an armor stand or sold. Death drops are untouched.
 */
final class SoulboundArmorListener implements Listener {

    private static final String DROP_MESSAGE = "§cEsta armadura está vinculada a tu alma y no se puede tirar.";
    private static final String STORE_MESSAGE = "§cEsta armadura está vinculada a tu alma; no se puede guardar.";
    private static final String FOREIGN_MESSAGE = "§cEsa armadura está vinculada a otra alma.";

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onDrop(PlayerDropItemEvent event) {
        if (!SoulboundArmor.isSoulbound(event.getItemDrop().getItemStack())) {
            return;
        }
        event.setCancelled(true);
        event.getPlayer().sendMessage(DROP_MESSAGE);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onPickup(EntityPickupItemEvent event) {
        ItemStack stack = event.getItem().getItemStack();
        if (!SoulboundArmor.isSoulbound(stack)) {
            return;
        }
        if (!(event.getEntity() instanceof Player player)
            || !SoulboundArmor.belongsTo(stack, player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        ItemStack cursor = event.getCursor();
        ItemStack current = event.getCurrentItem();
        Inventory clicked = event.getClickedInventory();
        Inventory top = event.getView().getTopInventory();

        if (clicked == null) {
            if (SoulboundArmor.isSoulbound(cursor)) {
                event.setCancelled(true);
                player.sendMessage(DROP_MESSAGE);
            }
            return;
        }

        if (!(clicked instanceof PlayerInventory)) {
            if (isWorkstation(clicked)) {
                if (SoulboundArmor.isSoulbound(current)
                    && !SoulboundArmor.belongsTo(current, player.getUniqueId())) {
                    event.setCancelled(true);
                    player.sendMessage(FOREIGN_MESSAGE);
                }
                return;
            }
            if (SoulboundArmor.isSoulbound(cursor)) {
                event.setCancelled(true);
                player.sendMessage(STORE_MESSAGE);
                return;
            }
            if (SoulboundArmor.isSoulbound(current) && !SoulboundArmor.belongsTo(current, player.getUniqueId())) {
                event.setCancelled(true);
                player.sendMessage(FOREIGN_MESSAGE);
                return;
            }
            if (event.getAction() == InventoryAction.HOTBAR_SWAP && SoulboundArmor.isSoulbound(swapSource(event, player))) {
                event.setCancelled(true);
                player.sendMessage(STORE_MESSAGE);
            }
            return;
        }

        if (event.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY
            && !(top instanceof PlayerInventory)
            && !isWorkstation(top)
            && SoulboundArmor.isSoulbound(current)) {
            event.setCancelled(true);
            player.sendMessage(STORE_MESSAGE);
        }
    }

    private static ItemStack swapSource(InventoryClickEvent event, Player player) {
        if (event.getClick() == ClickType.SWAP_OFFHAND) {
            return InventoryCore.offHand(player);
        }
        int button = event.getHotbarButton();
        return button >= 0 ? player.getInventory().getItem(button) : null;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (top instanceof PlayerInventory || isWorkstation(top)) {
            return;
        }
        int topSize = top.getSize();
        boolean touchesTop = event.getRawSlots().stream().anyMatch(slot -> slot >= 0 && slot < topSize);
        boolean carriesBound = event.getNewItems().values().stream().anyMatch(SoulboundArmor::isSoulbound);
        if (!touchesTop || !carriesBound) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player) {
            player.sendMessage(STORE_MESSAGE);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onMove(InventoryMoveItemEvent event) {
        if (SoulboundArmor.isSoulbound(event.getItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof ArmorStand) && !(event.getRightClicked() instanceof ItemFrame)) {
            return;
        }
        if (event.getHand() == null) {
            return;
        }
        ItemStack hand = event.getPlayer().getInventory().getItem(event.getHand());
        if (SoulboundArmor.isSoulbound(hand)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(STORE_MESSAGE);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSmithing(PrepareSmithingEvent event) {
        if (event.getResult() == null) {
            return;
        }
        SmithingInventory inventory = event.getInventory();
        // Slot 1 is the equipment/base slot in every Bukkit smithing inventory.
        SoulboundArmor.copyOwner(inventory.getItem(1), event.getResult());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAnvil(PrepareAnvilEvent event) {
        if (event.getResult() == null) {
            return;
        }
        AnvilInventory inventory = event.getInventory();
        // Only the base item keeps its binding; the sacrifice must not bind the result.
        SoulboundArmor.copyOwner(inventory.getItem(0), event.getResult());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onGrindstone(PrepareGrindstoneEvent event) {
        if (event.getResult() == null) {
            return;
        }
        GrindstoneInventory inventory = event.getInventory();
        // The upper slot is the piece being ground; the lower one is only an optional sacrifice.
        SoulboundArmor.copyOwner(inventory.getItem(0), event.getResult());
    }

    /** Workstations transform the piece; they are not storage, so the armor may enter them. */
    private static boolean isWorkstation(Inventory inventory) {
        return inventory instanceof AnvilInventory
            || inventory instanceof SmithingInventory
            || inventory instanceof GrindstoneInventory
            || inventory instanceof EnchantingInventory
            || inventory instanceof CraftingInventory;
    }
}
