package dev.linqfy.bigCasares.modules.auctionhouse;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.InventoryPayloadLimit;
import dev.linqfy.bigCasares.module.runtime.ItemTransferPolicy;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import dev.linqfy.bigCasares.modules.auth.AuthReadiness;
import dev.linqfy.bigCasares.modules.inventorylimit.InventoryLimitModule;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.logging.Level;

/** Player-facing actions of the auction house shared by the command and the menus. */
final class AuctionHouseController {

    private final Plugin plugin;
    private final Server server;
    private final AuctionHouseService<ItemStack> service;
    private final AuctionMenus menus;
    private final NamespacedKey receiptKey;
    private final NamespacedKey listingReceiptKey;
    private final AsyncPersistence persistence;
    private final Executor mainThread;
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();
    private final InventoryCustody custody = inFlight::contains;
    /** The full-screen panels, when the tideframe-ui module offers them; the chest menus otherwise. */
    private AuctionPanels panels;

    AuctionHouseController(Plugin plugin, Server server, AuctionHouseService<ItemStack> service, AuctionMenus menus) {
        this(plugin, server, service, menus, AsyncPersistence.direct(), Runnable::run);
    }

    AuctionHouseController(Plugin plugin, Server server, AuctionHouseService<ItemStack> service, AuctionMenus menus,
                           AsyncPersistence persistence, Executor mainThread) {
        this.plugin = plugin;
        this.server = server;
        this.service = service;
        this.menus = menus;
        this.persistence = persistence;
        this.mainThread = mainThread;
        this.receiptKey = new NamespacedKey(plugin, "auction_claim_receipt");
        this.listingReceiptKey = new NamespacedKey(plugin, "auction_listing_receipt");
    }

    InventoryCustody custody() {
        return custody;
    }

    void shutdown() {
        persistence.drain(Duration.ofSeconds(10));
        inFlight.clear();
    }

    AuctionHouseService<ItemStack> service() {
        return service;
    }

    AuctionMenus menus() {
        return menus;
    }

    AuctionPanels panels() {
        return panels;
    }

    void panels(AuctionPanels panels) {
        this.panels = panels;
    }

    /** The browse screen: the panel for a Java player with the pack, otherwise the chest menu. */
    void openBrowse(Player player) {
        if (panels == null || !panels.openBrowse(player)) menus.openBrowse(player, 0);
    }

    void openMine(Player player) {
        if (panels == null || !panels.openMine(player)) menus.openMine(player);
    }

    void sell(Player player, long price) {
        if (!AuthReadiness.requireReady(plugin, player, custody)) {
            return;
        }
        UUID playerId = player.getUniqueId();
        if (inFlight.contains(playerId)) {
            player.sendMessage("§eTenés una operación en curso en la casa de subastas.");
            return;
        }
        ItemStack item = InventoryCore.mainHand(player);
        if (item == null || item.getType().isAir() || item.getAmount() <= 0) {
            player.sendMessage("§cTenés que tener en la mano el item que querés vender.");
            return;
        }
        if (!ItemTransferPolicy.canTrade(item)) {
            player.sendMessage("§cEse item no se puede subastar.");
            return;
        }
        if (service.pendingListing(playerId).isPresent()) {
            player.sendMessage("§cTenés una publicación pendiente de revisión. Contactá a un administrador.");
            return;
        }
        String before = checkedInventorySnapshot(player);
        if (before == null) {
            return;
        }
        try {
            InventoryPayloadLimit.requireSize(item.serializeAsBytes(), InventoryPayloadLimit.ITEM_BYTES);
        } catch (IllegalStateException oversized) {
            player.sendMessage("§cEse item supera el tamaño permitido para una subasta.");
            return;
        }
        AuctionHouseService.ListingPreparation prepared = service.prepareListing(
            playerId, player.getName(), item, price, before);
        switch (prepared.status()) {
            case LISTED -> {
                if (!inFlight.add(playerId)) {
                    player.sendMessage("§eTenés una operación en curso en la casa de subastas.");
                    return;
                }
                PlayerDataCheckpoint.PendingSave pendingSave;
                try {
                    InventoryCore.setItemInMainHand(player, null);
                    service.recordListingOutcome(prepared.id(), inventorySnapshot(player));
                    String receipt = service.pendingListing(playerId).orElseThrow().getValue().receiptId();
                    pendingSave = PlayerDataCheckpoint.prepareSave(player, listingReceiptKey, receipt);
                } catch (RuntimeException failure) {
                    inFlight.remove(playerId);
                    server.getLogger().log(Level.SEVERE,
                        "[AuctionHouse] Listing deposit needs review for " + playerId, failure);
                    player.sendMessage("§cTu publicación quedó pendiente de revisión. Contactá a un administrador.");
                    return;
                }
                PlayerDataCheckpoint.confirmAsync(pendingSave, persistence).whenCompleteAsync((ignored, error) -> {
                    inFlight.remove(playerId);
                    if (error != null) {
                        server.getLogger().log(Level.SEVERE,
                            "[AuctionHouse] Listing deposit needs review for " + playerId, error);
                        if (player.isOnline()) {
                            player.sendMessage("§cTu publicación quedó pendiente de revisión. Contactá a un administrador.");
                        }
                        return;
                    }
                    service.finishListing(prepared.id());
                    if (player.isOnline()) {
                        long tax = service.settings().taxOf(price);
                        player.sendMessage("§aPublicaste §f" + item.getAmount() + "x " + describe(item)
                            + " §apor §f" + AuctionFormat.money(price) + "§a."
                            + (tax > 0 ? " §7(Impuesto al vender: " + AuctionFormat.money(tax) + ")" : ""));
                    }
                }, mainThread);
            }
            case PRICE_TOO_LOW -> player.sendMessage("§cEl precio mínimo es "
                + AuctionFormat.money(service.settings().minPrice()) + ".");
            case PRICE_TOO_HIGH -> player.sendMessage("§cEl precio máximo es "
                + AuctionFormat.money(service.settings().maxPrice()) + ".");
            case TOO_MANY_LISTINGS -> player.sendMessage("§cYa tenés "
                + service.settings().maxListingsPerPlayer() + " publicaciones. Retirá alguna con /ah mis.");
        }
    }

    AuctionHouseService.BuyStatus buy(Player player, long listingId) {
        if (!AuthReadiness.requireReady(plugin, player, custody)) {
            return AuctionHouseService.BuyStatus.BLOCKED;
        }
        if (service.find(listingId).filter(listing -> !ItemTransferPolicy.canTrade(listing.item())).isPresent()) {
            player.sendMessage("§cEse item está reservado para que lo retire su dueño.");
            return AuctionHouseService.BuyStatus.BLOCKED;
        }
        AuctionHouseService.BuyResult<ItemStack> result = service.buy(player.getUniqueId(), listingId);
        AuctionListing<ItemStack> listing = result.listing();
        switch (result.status()) {
            case BOUGHT -> {
                player.sendMessage("§aCompraste §f" + listing.item().getAmount() + "x " + describe(listing.item())
                    + " §apor §f" + AuctionFormat.money(listing.price()) + "§a.");
                claim(player);
                Player seller = server.getPlayer(listing.seller());
                if (seller != null) {
                    long payout = listing.price() - service.settings().taxOf(listing.price());
                    seller.sendMessage("§a" + player.getName() + " compró tu " + describe(listing.item())
                        + ". Recibiste §f" + AuctionFormat.money(payout) + "§a.");
                }
            }
            case NOT_FOUND -> player.sendMessage("§cEsa publicación ya no está disponible.");
            case OWN_LISTING -> player.sendMessage("§cNo podés comprar tu propia publicación.");
            case INSUFFICIENT_FUNDS -> player.sendMessage("§cNo tenés suficiente dinero. Cuesta "
                + AuctionFormat.money(listing.price()) + ".");
            case PAYMENT_PENDING -> player.sendMessage("§cEl pago quedó pendiente de revisión. Contactá a un administrador.");
            case PAYMENT_FAILED -> player.sendMessage("§cNo se pudo completar el pago. Intentá de nuevo.");
        }
        return result.status();
    }

    void cancel(Player player, long listingId) {
        Optional<ItemStack> item = service.cancel(player.getUniqueId(), listingId);
        if (item.isEmpty()) {
            player.sendMessage("§cEsa publicación ya no está disponible.");
            return;
        }
        player.sendMessage("§eRetiraste " + describe(item.get()) + " del mercado.");
        claim(player);
    }

    void claim(Player player) {
        if (!AuthReadiness.requireReady(plugin, player, custody)) {
            return;
        }
        UUID playerId = player.getUniqueId();
        if (inFlight.contains(playerId)) {
            player.sendMessage("§eTenés una operación en curso en la casa de subastas.");
            return;
        }
        if (service.hasPendingClaim(playerId)) {
            player.sendMessage("§cTu entrega quedó pendiente de revisión. Contactá a un administrador.");
            return;
        }
        String before = checkedInventorySnapshot(player);
        if (before == null) {
            return;
        }
        List<ItemStack> items = service.takeClaims(playerId, before);
        if (items.isEmpty()) {
            player.sendMessage("§7No tenés items pendientes para reclamar.");
            return;
        }
        if (!inFlight.add(playerId)) {
            player.sendMessage("§eTenés una operación en curso en la casa de subastas.");
            return;
        }
        List<ItemStack> leftovers = new ArrayList<>();
        PlayerDataCheckpoint.PendingSave pendingSave;
        try {
            for (ItemStack item : items) {
                if (InventoryLimitModule.allowsDelivery(plugin, player, item)) {
                    leftovers.addAll(InventoryCore.addItem(player, item).values());
                } else {
                    leftovers.add(item);
                }
            }
            service.recordClaimOutcome(playerId, inventorySnapshot(player), leftovers);
            String receipt = service.pendingClaim(playerId).orElseThrow().receiptId();
            pendingSave = PlayerDataCheckpoint.prepareSave(player, receiptKey, receipt);
        } catch (RuntimeException failure) {
            inFlight.remove(playerId);
            player.sendMessage("§cTu entrega quedó pendiente de revisión. Contactá a un administrador.");
            server.getLogger().log(Level.SEVERE,
                "[AuctionHouse] Item handoff needs review for " + playerId, failure);
            return;
        }
        int delivered = items.size() - leftovers.size();
        int remainingLeftovers = leftovers.size();
        PlayerDataCheckpoint.confirmAsync(pendingSave, persistence).whenCompleteAsync((ignored, error) -> {
            inFlight.remove(playerId);
            if (error != null) {
                if (player.isOnline()) {
                    player.sendMessage("§cTu entrega quedó pendiente de revisión. Contactá a un administrador.");
                }
                server.getLogger().log(Level.SEVERE,
                    "[AuctionHouse] Item handoff needs review for " + playerId, error);
                return;
            }
            service.finishClaim(playerId);
            if (player.isOnline()) {
                player.sendMessage(remainingLeftovers == 0
                    ? "§aReclamaste " + delivered + " item(s)."
                    : "§eReclamaste " + delivered + " item(s); " + remainingLeftovers + " siguen pendientes por espacio o límite de inventario.");
            }
        }, mainThread);
    }

    void recoverClaim(Player player) {
        UUID playerId = player.getUniqueId();
        service.pendingClaim(playerId).ifPresent(receipt -> {
            if (receipt.inventoryAfter() == null) {
                player.sendMessage("§cTenés una entrega pendiente de revisión. Contactá a un administrador.");
                return;
            }
            if (!inFlight.add(playerId)) {
                return;
            }
            PlayerDataCheckpoint.containsAsync(player, receiptKey, receipt.receiptId(), persistence)
                .thenCompose(present -> {
                    if (!Boolean.TRUE.equals(present)) {
                        return CompletableFuture.completedFuture(false);
                    }
                    return PlayerDataCheckpoint.confirmAsync(player, receiptKey, receipt.receiptId(), persistence)
                        .thenApply(ignored -> true);
                })
                .whenCompleteAsync((confirmed, error) -> {
                    inFlight.remove(playerId);
                    if (error != null) {
                        server.getLogger().log(Level.SEVERE,
                            "[AuctionHouse] Could not verify pending claim for " + playerId, error);
                        if (player.isOnline()) {
                            player.sendMessage("§cTenés una entrega pendiente de revisión. Contactá a un administrador.");
                        }
                        return;
                    }
                    if (Boolean.TRUE.equals(confirmed)) {
                        service.finishClaim(playerId);
                        if (player.isOnline()) {
                            player.sendMessage("§aSe confirmó tu entrega pendiente del mercado.");
                        }
                    } else if (player.isOnline()) {
                        player.sendMessage("§cTenés una entrega pendiente de revisión. Contactá a un administrador.");
                    }
                }, mainThread);
        });
    }

    void recoverListing(Player player) {
        UUID playerId = player.getUniqueId();
        service.pendingListing(playerId).ifPresent(pending -> {
            AuctionListingHold hold = pending.getValue();
            if (hold.inventoryAfter() == null) {
                player.sendMessage("§cTenés una publicación pendiente de revisión. Contactá a un administrador.");
                return;
            }
            if (!inFlight.add(playerId)) {
                return;
            }
            PlayerDataCheckpoint.containsAsync(player, listingReceiptKey, hold.receiptId(), persistence)
                .thenCompose(present -> {
                    if (!Boolean.TRUE.equals(present)) {
                        return CompletableFuture.completedFuture(false);
                    }
                    return PlayerDataCheckpoint.confirmAsync(player, listingReceiptKey, hold.receiptId(), persistence)
                        .thenApply(ignored -> true);
                })
                .whenCompleteAsync((confirmed, error) -> {
                    inFlight.remove(playerId);
                    if (error != null) {
                        server.getLogger().log(Level.SEVERE,
                            "[AuctionHouse] Could not verify listing deposit for " + playerId, error);
                        if (player.isOnline()) {
                            player.sendMessage("§cTenés una publicación pendiente de revisión. Contactá a un administrador.");
                        }
                        return;
                    }
                    if (Boolean.TRUE.equals(confirmed)) {
                        service.finishListing(pending.getKey());
                        if (player.isOnline()) {
                            player.sendMessage("§aSe confirmó tu publicación pendiente en el mercado.");
                        }
                    } else if (player.isOnline()) {
                        player.sendMessage("§cTenés una publicación pendiente de revisión. Contactá a un administrador.");
                    }
                }, mainThread);
        });
    }

    private static String checkedInventorySnapshot(Player player) {
        try {
            return inventorySnapshot(player);
        } catch (IllegalStateException oversized) {
            player.sendMessage("§cTu inventario supera el tamaño permitido para la transacción.");
            return null;
        }
    }

    private static String inventorySnapshot(Player player) {
        ItemStack[] items = InventoryCore.snapshot(player);
        for (int slot = 0; slot < items.length; slot++) {
            if (items[slot] == null) items[slot] = ItemStack.empty();
        }
        return InventoryPayloadLimit.encode(ItemStack.serializeItemsAsBytes(items), InventoryPayloadLimit.INVENTORY_BYTES);
    }

    static String describe(ItemStack item) {
        if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
            return item.getItemMeta().getDisplayName();
        }
        return item.getType().getKey().getKey().replace('_', ' ');
    }
}
