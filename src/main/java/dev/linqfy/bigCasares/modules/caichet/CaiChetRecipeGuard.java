package dev.linqfy.bigCasares.modules.caichet;

import io.papermc.paper.event.player.PlayerTradeEvent;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.block.BlockState;
import org.bukkit.block.Crafter;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareInventoryResultEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;

import java.util.ArrayList;
import java.util.List;

/**
 * Los objetos del modulo van sobre materiales vanilla (papel, palo, reloj): sin esto, una receta comun los aceptaria
 * como si fueran el material y se gastarian (los Pantalones del Ojo o la Jarra de Memorias haciendo un libro o un mapa).
 * Un objeto del modulo solo entra en las recetas propias del modulo (las de clave {@code caichet:}).
 */
final class CaiChetRecipeGuard implements Listener {

    static final String NAMESPACE = "caichet";

    /** Se bloquea si hay algun objeto del modulo y la receta no es del modulo. */
    static boolean blocks(List<String> moduleItemIds, NamespacedKey recipeKey) {
        if (moduleItemIds.isEmpty()) {
            return false;
        }
        return recipeKey == null || !NAMESPACE.equals(recipeKey.getNamespace());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        if (blocks(moduleItems(event.getInventory().getMatrix()), keyOf(event.getRecipe()))) {
            event.getInventory().setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrafterCraft(CrafterCraftEvent event) {
        BlockState state = event.getBlock().getState(false);
        if (state instanceof Crafter crafter
            && blocks(moduleItems(crafter.getInventory().getContents()), keyOf(event.getRecipe()))) {
            event.setCancelled(true);
        }
    }

    /** La mesa de cartografia tambien gasta papel, y no pasa por las recetas. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareResult(PrepareInventoryResultEvent event) {
        if (event.getInventory().getType() == InventoryType.CARTOGRAPHY
            && !moduleItems(event.getInventory().getContents()).isEmpty()) {
            event.setResult(null);
        }
    }

    /** Los aldeanos compran papel y palos mirando solo el material. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTrade(PlayerTradeEvent event) {
        Inventory open = event.getPlayer().getOpenInventory().getTopInventory();
        if (open instanceof MerchantInventory merchant
            && !moduleItems(new ItemStack[] {merchant.getItem(0), merchant.getItem(1)}).isEmpty()) {
            event.setCancelled(true);
        }
    }

    private static List<String> moduleItems(ItemStack[] matrix) {
        List<String> ids = new ArrayList<>();
        for (ItemStack item : matrix) {
            String id = HotelLoot.idOf(item);
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static NamespacedKey keyOf(Recipe recipe) {
        return recipe instanceof Keyed keyed ? keyed.getKey() : null;
    }
}
