package dev.linqfy.bigCasares.modules.shop;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.InventoryPayloadLimit;
import dev.linqfy.bigCasares.module.runtime.ItemTransferPolicy;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import dev.linqfy.bigCasares.modules.auth.AuthReadiness;
import dev.linqfy.bigCasares.modules.inventorylimit.InventoryLimitModule;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class ShopService {

    // Material.isAir() needs the server registry; these are the only air materials.
    private static final Set<Material> AIR = EnumSet.of(Material.AIR, Material.CAVE_AIR, Material.VOID_AIR);

    private static final String OPEN_PERMISSION = "bigcasares.shop.open";
    private static final NamespacedKey TAKE_RECEIPT = new NamespacedKey("bigcasares", "shop_take_receipt");
    private static final NamespacedKey DELIVERY_RECEIPT = new NamespacedKey("bigcasares", "shop_delivery_receipt");

    private final Plugin plugin;
    private final ShopItemResolver resolver;
    private final ShopEconomyGateway economy;
    private final ToIntFunction<Player> postGrantEnforcer;
    private final ShopTransactionStore store;
    private final AsyncPersistence persistence;
    private final Executor mainThread;
    private final Logger logger;
    private final Set<UUID> inFlight = new LinkedHashSet<>();
    private final InventoryCustody custody;
    private boolean closing;

    public ShopService(ShopItemResolver resolver, ShopEconomyGateway economy) {
        this(resolver, economy, player -> 0);
    }

    public ShopService(ShopItemResolver resolver, ShopEconomyGateway economy, ToIntFunction<Player> postGrantEnforcer) {
        this(resolver, economy, postGrantEnforcer, null);
    }

    ShopService(ShopItemResolver resolver, ShopEconomyGateway economy, ToIntFunction<Player> postGrantEnforcer,
                Plugin plugin) {
        this(resolver, economy, postGrantEnforcer, plugin, null, AsyncPersistence.direct(), Runnable::run);
    }

    public ShopService(
        ShopItemResolver resolver,
        ShopEconomyGateway economy,
        ToIntFunction<Player> postGrantEnforcer,
        Plugin plugin,
        ShopTransactionStore store,
        AsyncPersistence persistence,
        Executor mainThread
    ) {
        this(resolver, economy, postGrantEnforcer, plugin, store, persistence, mainThread, null);
    }

    ShopService(
        ShopItemResolver resolver,
        ShopEconomyGateway economy,
        ToIntFunction<Player> postGrantEnforcer,
        Plugin plugin,
        ShopTransactionStore store,
        AsyncPersistence persistence,
        Executor mainThread,
        InventoryCustody registeredCustody
    ) {
        this.plugin = plugin;
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.economy = Objects.requireNonNull(economy, "economy");
        this.postGrantEnforcer = Objects.requireNonNull(postGrantEnforcer, "postGrantEnforcer");
        this.store = store;
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
        this.custody = registeredCustody == null ? this::ownsInventory : registeredCustody;
        this.logger = plugin != null ? plugin.getLogger() : Logger.getLogger(ShopService.class.getName());
    }

    public InventoryCustody custody() {
        return custody;
    }

    public boolean ownsInventory(UUID playerId) {
        if (inFlight.contains(playerId)) {
            return true;
        }
        return store != null && store.find(playerId).map(ShopTransaction::claimsCustody).orElse(false);
    }

    public boolean storageFaulted() {
        return store != null && store.storageFaulted();
    }

    public boolean hasPending(UUID playerId) {
        return inFlight.contains(playerId) || (store != null && store.find(playerId).isPresent());
    }

    public Optional<ShopTransaction> pendingTransaction(UUID playerId) {
        return store == null ? Optional.empty() : store.find(playerId);
    }

    public List<ShopTransaction> pendingTransactions() {
        return store == null ? List.of() : store.all();
    }

    public void beginShutdown() {
        closing = true;
    }

    // --- Legacy synchronous methods preserved for direct unit callers ------------------------

    /** Positive, finite prices only: a negative price would turn a withdrawal into a deposit. */
    static boolean tradable(double price) {
        return Double.isFinite(price) && price > 0;
    }

    static boolean valid(ShopEntry entry, boolean sell) {
        return entry != null && entry.amount() > 0 && tradable(sell ? entry.sellPrice() : entry.buyPrice());
    }

    public ShopTransactionResult buy(ShopEntry entry) {
        if (!valid(entry, false)) {
            return ShopTransactionResult.failure("Esta operación no está disponible.");
        }
        if (!economy.has(entry.buyPrice())) {
            return ShopTransactionResult.failure("Saldo insuficiente.");
        }
        if (!economy.withdraw(entry.buyPrice())) {
            return ShopTransactionResult.failure("No se pudo cobrar la compra.");
        }
        return ShopTransactionResult.success("Compra realizada.", resolver.createStack(entry));
    }

    public ShopTransactionResult sell(List<ItemStack> contents, ShopEntry entry) {
        if (!valid(entry, true)) {
            return ShopTransactionResult.failure("Esta operación no está disponible.");
        }
        int total = contents.stream()
            .filter(stack -> resolver.matches(stack, entry))
            .mapToInt(ItemStack::getAmount)
            .sum();

        if (total < entry.amount()) {
            return ShopTransactionResult.failure("No tenes suficientes items para vender.");
        }
        if (!economy.deposit(entry.sellPrice())) {
            return ShopTransactionResult.failure("No se pudo pagar la venta.");
        }
        return ShopTransactionResult.success("Venta realizada.", null);
    }

    /** Synchronous entry point: one trade for the offer the server re-read from the catalog. */
    ShopTransactionResult trade(Player player, ShopEntry entry, boolean sell) {
        if (player == null) {
            return ShopTransactionResult.failure("Esta operación no está disponible.");
        }
        return sell ? sell(player, entry) : buy(player, entry);
    }

    public ShopTransactionResult buy(Player player, ShopEntry entry) {
        if (player == null) {
            return ShopTransactionResult.success("Compra realizada.", resolver.createStack(entry), postGrantEnforcer.applyAsInt(null));
        }
        if (storageFaulted()) {
            return ShopTransactionResult.failure("La tienda no puede guardar operaciones ahora.");
        }
        if (hasPending(player.getUniqueId())) {
            return ShopTransactionResult.failure("Tenés una transacción pendiente en la tienda.");
        }
        ShopTransactionResult denied = checkAccess(player);
        if (denied != null) {
            return denied;
        }
        if (!valid(entry, false)) {
            return ShopTransactionResult.failure("Esta operación no está disponible.");
        }
        ItemStack purchased;
        try {
            purchased = resolver.createStack(entry);
        } catch (RuntimeException unavailable) {
            return ShopTransactionResult.failure("El producto no está disponible.");
        }
        if (purchased == null || AIR.contains(purchased.getType()) || purchased.getAmount() != entry.amount()) {
            return ShopTransactionResult.failure("El producto no está disponible.");
        }
        if (!economy.has(player, entry.buyPrice())) {
            return ShopTransactionResult.failure("Saldo insuficiente.");
        }
        if (plugin != null && (!InventoryLimitModule.allowsDelivery(plugin, player, purchased)
            || !InventoryCore.canFit(player, purchased))) {
            return ShopTransactionResult.failure("Liberá espacio en tu inventario antes de comprar.");
        }
        boolean charged;
        try {
            charged = economy.withdraw(player, entry.buyPrice());
        } catch (RuntimeException failure) {
            // The provider may or may not have applied it; nothing is delivered and nothing is retried.
            logger.log(Level.WARNING, "Shop withdrawal for " + player.getUniqueId() + " failed with an error; "
                + "the provider did not confirm whether " + entry.buyPrice() + " was charged.", failure);
            return ShopTransactionResult.failure("No se pudo cobrar la compra.");
        }
        if (!charged) {
            return ShopTransactionResult.failure("No se pudo cobrar la compra.");
        }

        // A refund is only safe while nothing of the purchase stays with the player: the inventory is put back
        // exactly as it was, and once any stack reached the world the sale stands (it cannot be taken back).
        ItemStack[] before = InventoryCore.storage(player);
        int dropped = 0;
        try {
            // A full inventory follows the existing policy: what does not fit drops at the player's feet.
            var leftovers = InventoryCore.addItem(player, purchased);
            for (ItemStack leftover : leftovers.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), leftover);
                dropped++;
            }
        } catch (RuntimeException deliveryFailed) {
            if (dropped > 0) {
                logger.log(Level.SEVERE, "Shop delivery for " + player.getUniqueId() + " failed after part of " + entry.id()
                    + " was dropped; the purchase stands without refund.", deliveryFailed);
                return ShopTransactionResult.failure("La compra se entregó en parte; avisale a un administrador.");
            }
            try {
                InventoryCore.setStorage(player, before);
            } catch (RuntimeException restoreFailed) {
                logger.log(Level.SEVERE, "Shop delivery for " + player.getUniqueId() + " failed and the inventory could not"
                    + " be restored; " + entry.id() + " is not refunded.", restoreFailed);
                return ShopTransactionResult.failure("No se pudo entregar la compra; avisale a un administrador.");
            }
            if (refund(player, entry)) {
                return ShopTransactionResult.failure("No se pudo entregar la compra; se devolvió el dinero.");
            }
            return ShopTransactionResult.failure("No se pudo entregar la compra ni devolver el dinero; avisale a un administrador.");
        }
        int overflowRemoved = postGrantEnforcer.applyAsInt(player);
        return ShopTransactionResult.success("Compraste " + entry.id() + " por " + economy.format(entry.buyPrice()) + ".", purchased, overflowRemoved);
    }

    /** True only when the provider confirmed the refund; a refused or ambiguous one is logged and never retried. */
    private boolean refund(Player player, ShopEntry entry) {
        try {
            if (economy.deposit(player, entry.buyPrice())) {
                return true;
            }
            logger.log(Level.SEVERE, "Shop refund refused for " + player.getUniqueId() + ": " + entry.buyPrice()
                + " for " + entry.id() + " was charged without delivery.");
        } catch (RuntimeException failure) {
            logger.log(Level.SEVERE, "Shop refund for " + player.getUniqueId() + " failed with an error; the provider did not"
                + " confirm whether " + entry.buyPrice() + " for " + entry.id() + " was given back.", failure);
        }
        return false;
    }

    public ShopTransactionResult sell(Player player, ShopEntry entry) {
        if (storageFaulted()) {
            return ShopTransactionResult.failure("La tienda no puede guardar operaciones ahora.");
        }
        if (hasPending(player.getUniqueId())) {
            return ShopTransactionResult.failure("Tenés una transacción pendiente en la tienda.");
        }
        ShopTransactionResult denied = checkAccess(player);
        if (denied != null) {
            return denied;
        }
        if (!valid(entry, true)) {
            return ShopTransactionResult.failure("Esta operación no está disponible.");
        }
        if (!resolver.available(entry)) {
            return ShopTransactionResult.failure("El producto no está disponible.");
        }
        ItemStack[] original = InventoryCore.storage(player);
        ItemStack[] contents = cloneContents(original);
        int total = countMatching(contents, entry);
        if (total < entry.amount()) {
            return ShopTransactionResult.failure("No tenes suficientes items para vender.");
        }

        // Take the items first, so a paid sale never leaves them in the inventory, and put back the exact
        // stacks only when the economy answers that it did not pay.
        removeMatching(contents, entry);
        InventoryCore.setStorage(player, contents);
        boolean paid;
        try {
            paid = economy.deposit(player, entry.sellPrice());
        } catch (RuntimeException failure) {
            // The provider may have paid before failing: giving the items back could leave the player with both,
            // so the sale stands and is logged for an administrator to check the balance.
            logger.log(Level.SEVERE, "Shop sale payment for " + player.getUniqueId() + " failed with an error; the provider"
                + " did not confirm whether " + entry.sellPrice() + " for " + entry.amount() + " " + entry.id()
                + " was paid. The items stay removed.", failure);
            return ShopTransactionResult.failure("No se confirmó el pago de la venta; avisale a un administrador.");
        }
        if (!paid) {
            InventoryCore.setStorage(player, original);
            return ShopTransactionResult.failure("No se pudo pagar la venta.");
        }
        return ShopTransactionResult.success("Vendiste " + entry.id() + " por " + economy.format(entry.sellPrice()) + ".", null);
    }

    // --- Synchronous durable WAL state-machine operations ------------------------------------

    public ShopTransaction beginBuy(
        UUID playerId,
        String entryId,
        String itemData,
        int amount,
        double price,
        String inventoryBefore
    ) {
        ShopTransactionStore journal = requireStoreWritable(playerId);
        ShopTransaction tx = new ShopTransaction(
            UUID.randomUUID().toString(),
            playerId,
            ShopTransaction.Kind.BUY,
            ShopTransaction.Phase.WITHDRAWING,
            entryId,
            itemData,
            amount,
            price,
            UUID.randomUUID().toString(),
            inventoryBefore,
            null
        );
        journal.put(tx);
        try {
            journal.saveRequired(persistence);
        } catch (RuntimeException failure) {
            journal.remove(playerId);
            throw failure;
        }
        return tx;
    }

    public Optional<ShopTransaction> executeBuyWithdraw(Player player, String txId) {
        ShopTransactionStore journal = requireStore();
        ShopTransaction tx = requirePending(journal, player.getUniqueId(), txId, ShopTransaction.Phase.WITHDRAWING);
        boolean charged;
        try {
            charged = economy.withdraw(player, tx.moneyAmount());
        } catch (RuntimeException failure) {
            journal.put(tx.withPhase(ShopTransaction.Phase.PAYMENT_UNCERTAIN));
            journal.saveRequired(persistence);
            throw new IllegalStateException("El cobro de la compra quedó pendiente de revisión.", failure);
        }
        if (!charged) {
            journal.remove(player.getUniqueId());
            journal.saveRequired(persistence);
            return Optional.empty();
        }
        ShopTransaction delivering = tx.withPhase(ShopTransaction.Phase.DELIVERING_ITEMS);
        journal.put(delivering);
        journal.saveRequired(persistence);
        return Optional.of(delivering);
    }

    public ShopTransaction beginSell(
        UUID playerId,
        String entryId,
        String itemData,
        int amount,
        double payout,
        String inventoryBefore
    ) {
        ShopTransactionStore journal = requireStoreWritable(playerId);
        ShopTransaction tx = new ShopTransaction(
            UUID.randomUUID().toString(),
            playerId,
            ShopTransaction.Kind.SELL,
            ShopTransaction.Phase.TAKING_ITEMS,
            entryId,
            itemData,
            amount,
            payout,
            UUID.randomUUID().toString(),
            inventoryBefore,
            null
        );
        journal.put(tx);
        try {
            journal.saveRequired(persistence);
        } catch (RuntimeException failure) {
            journal.remove(playerId);
            throw failure;
        }
        return tx;
    }

    public ShopTransaction recordSellTaken(UUID playerId, String txId, String itemData, String inventoryAfter) {
        ShopTransactionStore journal = requireStore();
        ShopTransaction tx = requirePending(journal, playerId, txId, ShopTransaction.Phase.TAKING_ITEMS);
        ShopTransaction updated = tx.withItemAndInventoryAfter(ShopTransaction.Phase.TAKING_ITEMS, itemData, inventoryAfter);
        journal.put(updated);
        journal.saveRequired(persistence);
        return updated;
    }

    public ShopTransaction markPayingSeller(UUID playerId, String txId) {
        ShopTransactionStore journal = requireStore();
        ShopTransaction tx = requirePending(journal, playerId, txId, ShopTransaction.Phase.TAKING_ITEMS);
        ShopTransaction updated = tx.withPhase(ShopTransaction.Phase.PAYING_SELLER);
        journal.put(updated);
        journal.saveRequired(persistence);
        return updated;
    }

    public boolean completeSellPayout(Player player, String txId) {
        ShopTransactionStore journal = requireStore();
        UUID playerId = player.getUniqueId();
        ShopTransaction tx = requirePending(journal, playerId, txId, ShopTransaction.Phase.PAYING_SELLER);
        boolean paid;
        try {
            paid = economy.deposit(player, tx.moneyAmount());
        } catch (RuntimeException failure) {
            journal.put(tx.withPhase(ShopTransaction.Phase.PAYOUT_UNCERTAIN));
            journal.saveRequired(persistence);
            throw new IllegalStateException("El pago de la venta quedó pendiente de revisión.", failure);
        }
        if (!paid) {
            journal.put(tx.withDeliveryReset(ShopTransaction.Phase.RETURNING_ITEMS, UUID.randomUUID().toString()));
            journal.saveRequired(persistence);
            return false;
        }
        journal.remove(playerId);
        journal.saveRequired(persistence);
        return true;
    }

    public ShopTransaction recordDelivery(UUID playerId, String txId, String inventoryAfter) {
        ShopTransactionStore journal = requireStore();
        ShopTransaction tx = journal.find(playerId).orElseThrow();
        if (!tx.id().equals(txId) || (tx.phase() != ShopTransaction.Phase.DELIVERING_ITEMS
            && tx.phase() != ShopTransaction.Phase.RETURNING_ITEMS)) {
            throw new IllegalStateException("No hay entrega activa de tienda para registrar.");
        }
        ShopTransaction updated = tx.withInventoryAfter(tx.phase(), inventoryAfter);
        journal.put(updated);
        journal.saveRequired(persistence);
        return updated;
    }

    public void finishDelivery(UUID playerId, String txId) {
        ShopTransactionStore journal = requireStore();
        ShopTransaction tx = journal.find(playerId).orElse(null);
        if (tx == null || !tx.id().equals(txId)) {
            return;
        }
        journal.remove(playerId);
        journal.saveRequired(persistence);
    }

    public boolean cancelUnapplied(UUID playerId, String txId) {
        ShopTransactionStore journal = requireStore();
        ShopTransaction tx = journal.find(playerId).orElse(null);
        if (tx == null || !tx.id().equals(txId)) {
            return false;
        }
        if (tx.phase() == ShopTransaction.Phase.WITHDRAWING
            || (tx.phase() == ShopTransaction.Phase.TAKING_ITEMS && tx.inventoryAfter() == null)) {
            journal.remove(playerId);
            journal.saveRequired(persistence);
            return true;
        }
        return false;
    }

    /**
     * Resolves an interrupted/uncertain shop transaction after staff verification against inventory and economy logs.
     */
    public boolean resolveTransaction(UUID playerId, boolean confirmed) {
        if (store == null || store.storageFaulted() || inFlight.contains(playerId)) {
            return false;
        }
        ShopTransaction tx = store.find(playerId).orElse(null);
        if (tx == null) {
            return false;
        }
        ShopTransaction previous = tx;
        switch (tx.phase()) {
            case WITHDRAWING, PAYMENT_UNCERTAIN -> {
                if (confirmed) {
                    store.put(tx.withDeliveryReset(ShopTransaction.Phase.DELIVERING_ITEMS, UUID.randomUUID().toString()));
                } else {
                    store.remove(playerId);
                }
            }
            case DELIVERING_ITEMS, RETURNING_ITEMS, DELIVERY_UNCERTAIN -> {
                if (confirmed) {
                    store.remove(playerId);
                } else {
                    ShopTransaction.Phase deliveryPhase = tx.kind() == ShopTransaction.Kind.BUY
                        ? ShopTransaction.Phase.DELIVERING_ITEMS
                        : ShopTransaction.Phase.RETURNING_ITEMS;
                    store.put(tx.withDeliveryReset(deliveryPhase, UUID.randomUUID().toString()));
                }
            }
            case TAKING_ITEMS, TAKE_UNCERTAIN -> {
                if (!confirmed) {
                    store.remove(playerId);
                } else {
                    Player online = plugin == null ? null : plugin.getServer().getPlayer(playerId);
                    if (online == null) {
                        store.put(tx.withPhase(ShopTransaction.Phase.PAYOUT_UNCERTAIN));
                    } else {
                        store.put(tx.withPhase(ShopTransaction.Phase.PAYING_SELLER));
                        store.saveRequired(persistence);
                        completeSellPayout(online, tx.id());
                        return true;
                    }
                }
            }
            case PAYING_SELLER, PAYOUT_UNCERTAIN -> {
                if (confirmed) {
                    store.remove(playerId);
                } else {
                    store.put(tx.withDeliveryReset(ShopTransaction.Phase.RETURNING_ITEMS, UUID.randomUUID().toString()));
                }
            }
        }
        try {
            store.saveRequired(persistence);
            return true;
        } catch (RuntimeException failure) {
            store.put(previous);
            throw failure;
        }
    }

    // --- Asynchronous Bukkit flows ------------------------------------------------------------

    public void buyAsync(Player player, ShopEntry entry, Consumer<ShopTransactionResult> callback) {
        if (!valid(entry, false)) {
            deliverCallback(callback, ShopTransactionResult.failure("Esta operación no está disponible."));
            return;
        }
        if (player == null || store == null) {
            deliverCallback(callback, buy(player, entry));
            return;
        }
        UUID playerId = player.getUniqueId();
        if (closing || store.storageFaulted()) {
            deliverCallback(callback, ShopTransactionResult.failure("La tienda no puede guardar operaciones ahora."));
            return;
        }
        ShopTransactionResult denied = checkAccess(player);
        if (denied != null) {
            deliverCallback(callback, denied);
            return;
        }
        if (hasPending(playerId)) {
            deliverCallback(callback, ShopTransactionResult.failure("Tenés una transacción pendiente de entrega o revisión."));
            return;
        }
        if (InventoryCore.ownedByOther(plugin.getServer(), playerId, custody)) {
            deliverCallback(callback, ShopTransactionResult.failure("Tu inventario está ocupado en otra operación."));
            return;
        }
        if (!economy.has(player, entry.buyPrice())) {
            deliverCallback(callback, ShopTransactionResult.failure("Saldo insuficiente."));
            return;
        }
        ItemStack purchased;
        try {
            purchased = resolver.createStack(entry);
        } catch (RuntimeException unavailable) {
            deliverCallback(callback, ShopTransactionResult.failure("El producto no está disponible."));
            return;
        }
        if (purchased == null || AIR.contains(purchased.getType()) || purchased.getAmount() != entry.amount()) {
            deliverCallback(callback, ShopTransactionResult.failure("El producto no está disponible."));
            return;
        }
        if (!InventoryLimitModule.allowsDelivery(plugin, player, purchased)
            || !InventoryCore.canFit(player, purchased)) {
            deliverCallback(callback, ShopTransactionResult.failure("Liberá espacio en tu inventario antes de comprar."));
            return;
        }
        String itemData;
        String before;
        try {
            itemData = encodeItems(new ItemStack[]{purchased});
            before = encodeInventorySnapshot(player);
        } catch (IllegalStateException oversized) {
            deliverCallback(callback, ShopTransactionResult.failure("El inventario supera el tamaño permitido para comprar."));
            return;
        }
        ShopTransaction tx = new ShopTransaction(
            UUID.randomUUID().toString(),
            playerId,
            ShopTransaction.Kind.BUY,
            ShopTransaction.Phase.WITHDRAWING,
            entry.id(),
            itemData,
            entry.amount(),
            entry.buyPrice(),
            UUID.randomUUID().toString(),
            before,
            null
        );
        if (!inFlight.add(playerId)) {
            deliverCallback(callback, ShopTransactionResult.failure("Ya hay una operación en curso en la tienda."));
            return;
        }
        store.put(tx);
        store.saveAsync(persistence).whenCompleteAsync((v, writeErr) -> {
            if (writeErr != null) {
                store.remove(playerId);
                inFlight.remove(playerId);
                logger.log(Level.SEVERE, "[Shop] Could not persist WITHDRAWING journal for " + playerId, writeErr);
                deliverCallback(callback, ShopTransactionResult.failure("No se pudo guardar la operación. Intentá de nuevo."));
                return;
            }
            if (closing || !player.isOnline()) {
                cancelUnappliedAsync(playerId, tx.id(), () -> inFlight.remove(playerId));
                return;
            }
            if (InventoryCore.ownedByOther(plugin.getServer(), playerId, custody)
                || !InventoryLimitModule.allowsDelivery(plugin, player, purchased)
                || !InventoryCore.canFit(player, purchased)) {
                cancelUnappliedAsync(playerId, tx.id(), () -> {
                    inFlight.remove(playerId);
                    deliverCallback(callback, ShopTransactionResult.failure("Liberá espacio en tu inventario antes de comprar."));
                });
                return;
            }
            boolean charged;
            try {
                charged = economy.withdraw(player, tx.moneyAmount());
            } catch (RuntimeException failure) {
                store.put(tx.withPhase(ShopTransaction.Phase.PAYMENT_UNCERTAIN));
                saveRequiredOrFault();
                inFlight.remove(playerId);
                logger.log(Level.SEVERE, "[Shop] Payment uncertain for " + playerId, failure);
                deliverCallback(callback, ShopTransactionResult.failure("El cobro quedó pendiente de revisión. Contactá a un administrador."));
                return;
            }
            if (!charged) {
                cancelUnappliedAsync(playerId, tx.id(), () -> {
                    inFlight.remove(playerId);
                    deliverCallback(callback, ShopTransactionResult.failure("No se pudo cobrar la compra."));
                });
                return;
            }
            ShopTransaction delivering = tx.withPhase(ShopTransaction.Phase.DELIVERING_ITEMS);
            store.put(delivering);
            store.saveAsync(persistence).whenCompleteAsync((v2, delivErr) -> {
                if (delivErr != null) {
                    store.markStorageFaulted();
                    inFlight.remove(playerId);
                    logger.log(Level.SEVERE, "[Shop] Could not persist DELIVERING_ITEMS for " + playerId, delivErr);
                    deliverCallback(callback, ShopTransactionResult.failure("Tu compra quedó pendiente de revisión."));
                    return;
                }
                deliverTransaction(player, delivering,
                    "Compraste " + entry.id() + " por " + economy.format(entry.buyPrice()) + ".",
                    purchased,
                    callback);
            }, mainThread);
        }, mainThread);
    }

    public void sellAsync(Player player, ShopEntry entry, Consumer<ShopTransactionResult> callback) {
        if (!valid(entry, true)) {
            deliverCallback(callback, ShopTransactionResult.failure("Esta operación no está disponible."));
            return;
        }
        if (!resolver.available(entry)) {
            deliverCallback(callback, ShopTransactionResult.failure("El producto no está disponible."));
            return;
        }
        if (player == null || store == null) {
            deliverCallback(callback, sell(player, entry));
            return;
        }
        UUID playerId = player.getUniqueId();
        if (closing || store.storageFaulted()) {
            deliverCallback(callback, ShopTransactionResult.failure("La tienda no puede guardar operaciones ahora."));
            return;
        }
        ShopTransactionResult denied = checkAccess(player);
        if (denied != null) {
            deliverCallback(callback, denied);
            return;
        }
        if (hasPending(playerId)) {
            deliverCallback(callback, ShopTransactionResult.failure("Tenés una transacción pendiente de entrega o revisión."));
            return;
        }
        if (InventoryCore.ownedByOther(plugin.getServer(), playerId, custody)) {
            deliverCallback(callback, ShopTransactionResult.failure("Tu inventario está ocupado en otra operación."));
            return;
        }
        ItemStack[] contents = InventoryCore.storage(player);
        if (countMatching(contents, entry) < entry.amount()) {
            deliverCallback(callback, ShopTransactionResult.failure("No tenes suficientes items para vender."));
            return;
        }
        String plannedItemData;
        String before;
        try {
            ItemStack[] plannedTaken = removeMatching(cloneContents(contents), entry);
            plannedItemData = encodeItems(plannedTaken);
            before = encodeInventorySnapshot(player);
        } catch (IllegalStateException oversized) {
            deliverCallback(callback, ShopTransactionResult.failure("El inventario supera el tamaño permitido para vender."));
            return;
        }
        ShopTransaction tx = new ShopTransaction(
            UUID.randomUUID().toString(),
            playerId,
            ShopTransaction.Kind.SELL,
            ShopTransaction.Phase.TAKING_ITEMS,
            entry.id(),
            plannedItemData,
            entry.amount(),
            entry.sellPrice(),
            UUID.randomUUID().toString(),
            before,
            null
        );
        if (!inFlight.add(playerId)) {
            deliverCallback(callback, ShopTransactionResult.failure("Ya hay una operación en curso en la tienda."));
            return;
        }
        store.put(tx);
        store.saveAsync(persistence).whenCompleteAsync((v, writeErr) -> {
            if (writeErr != null) {
                store.remove(playerId);
                inFlight.remove(playerId);
                logger.log(Level.SEVERE, "[Shop] Could not persist initial SELL journal for " + playerId, writeErr);
                deliverCallback(callback, ShopTransactionResult.failure("No se pudo guardar la operación. Intentá de nuevo."));
                return;
            }
            if (closing || !player.isOnline() || InventoryCore.ownedByOther(plugin.getServer(), playerId, custody)) {
                cancelUnappliedAsync(playerId, tx.id(), () -> inFlight.remove(playerId));
                return;
            }
            ItemStack[] currentStorage = InventoryCore.storage(player);
            if (countMatching(currentStorage, entry) < entry.amount()) {
                cancelUnappliedAsync(playerId, tx.id(), () -> {
                    inFlight.remove(playerId);
                    deliverCallback(callback, ShopTransactionResult.failure("No tenes suficientes items para vender."));
                });
                return;
            }
            ItemStack[] actualTaken = removeMatching(currentStorage, entry);
            String actualTakenData = encodeItems(actualTaken);
            InventoryCore.setStorage(player, currentStorage);
            String after = encodeInventorySnapshot(player);
            PlayerDataCheckpoint.PendingSave pendingSave = PlayerDataCheckpoint.prepareSave(
                player, TAKE_RECEIPT, tx.receiptId());
            ShopTransaction taken = tx.withItemAndInventoryAfter(ShopTransaction.Phase.TAKING_ITEMS, actualTakenData, after);
            store.put(taken);
            store.saveAsync(persistence)
                .thenCompose(ignored -> PlayerDataCheckpoint.confirmAsync(pendingSave, persistence))
                .whenCompleteAsync((ignored, confirmErr) -> {
                    if (confirmErr != null) {
                        inFlight.remove(playerId);
                        logger.log(Level.SEVERE, "[Shop] Sell take checkpoint failed for " + playerId, confirmErr);
                        store.put(taken.withPhase(ShopTransaction.Phase.TAKE_UNCERTAIN));
                        saveRequiredOrFault();
                        deliverCallback(callback, ShopTransactionResult.failure("Tu venta quedó pendiente de revisión. Contactá a un administrador."));
                        return;
                    }
                    if (closing) {
                        inFlight.remove(playerId);
                        return;
                    }
                    ShopTransaction paying = taken.withPhase(ShopTransaction.Phase.PAYING_SELLER);
                    store.put(paying);
                    store.saveAsync(persistence).whenCompleteAsync((ignored2, payErr) -> {
                        if (payErr != null) {
                            store.markStorageFaulted();
                            inFlight.remove(playerId);
                            logger.log(Level.SEVERE, "[Shop] Could not persist PAYING_SELLER for " + playerId, payErr);
                            deliverCallback(callback, ShopTransactionResult.failure("Tu venta quedó pendiente de revisión."));
                            return;
                        }
                        if (closing) {
                            inFlight.remove(playerId);
                            return;
                        }
                        finishSellDeposit(player, paying, callback);
                    }, mainThread);
                }, mainThread);
        }, mainThread);
    }

    private void finishSellDeposit(Player player, ShopTransaction tx, Consumer<ShopTransactionResult> callback) {
        UUID playerId = player.getUniqueId();
        boolean paid;
        try {
            paid = economy.deposit(player, tx.moneyAmount());
        } catch (RuntimeException failure) {
            store.put(tx.withPhase(ShopTransaction.Phase.PAYOUT_UNCERTAIN));
            saveRequiredOrFault();
            inFlight.remove(playerId);
            logger.log(Level.SEVERE, "[Shop] Sell payout uncertain for " + playerId, failure);
            deliverCallback(callback, ShopTransactionResult.failure("El pago de tu venta quedó pendiente de revisión. Contactá a un administrador."));
            return;
        }
        if (!paid) {
            ShopTransaction returning = tx.withDeliveryReset(
                ShopTransaction.Phase.RETURNING_ITEMS, UUID.randomUUID().toString());
            store.put(returning);
            store.saveAsync(persistence).whenCompleteAsync((v, saveErr) -> {
                if (saveErr != null) {
                    store.markStorageFaulted();
                    inFlight.remove(playerId);
                    logger.log(Level.SEVERE, "[Shop] Could not persist shop return for " + playerId, saveErr);
                    deliverCallback(callback, ShopTransactionResult.failure("No se pudo pagar la venta; avisá a un administrador."));
                    return;
                }
                deliverTransaction(player, returning,
                    "No se pudo acreditar el pago; te devolvimos los items de la venta.", null, callback);
            }, mainThread);
            return;
        }
        store.remove(playerId);
        store.saveAsync(persistence).whenCompleteAsync((v, saveErr) -> {
            inFlight.remove(playerId);
            if (saveErr != null) {
                store.markStorageFaulted();
                logger.log(Level.SEVERE, "[Shop] Failed clearing finished sell tx " + tx.id(), saveErr);
            }
            deliverCallback(callback, ShopTransactionResult.success(
                "Vendiste " + tx.entryId() + " por " + economy.format(tx.moneyAmount()) + ".", null));
        }, mainThread);
    }

    private void deliverTransaction(
        Player player,
        ShopTransaction tx,
        String successMessage,
        ItemStack displayStack,
        Consumer<ShopTransactionResult> callback
    ) {
        UUID playerId = player.getUniqueId();
        if (closing || !player.isOnline() || InventoryCore.ownedByOther(plugin.getServer(), playerId, custody)) {
            inFlight.remove(playerId);
            return;
        }
        ItemStack[] items;
        try {
            items = decodeItems(tx.itemData());
        } catch (RuntimeException corrupt) {
            store.put(tx.withPhase(ShopTransaction.Phase.DELIVERY_UNCERTAIN));
            saveRequiredOrFault();
            inFlight.remove(playerId);
            logger.log(Level.SEVERE, "[Shop] Corrupt item payload for delivery " + tx.id(), corrupt);
            deliverCallback(callback, ShopTransactionResult.failure("Tu entrega quedó pendiente de revisión."));
            return;
        }
        if (!canAcceptDelivery(player, items)) {
            inFlight.remove(playerId);
            deliverCallback(callback, ShopTransactionResult.failure(
                "Liberá espacio en tu inventario para recibir " + tx.entryId() + ". Se entregará al reingresar."));
            return;
        }
        for (ItemStack item : items) {
            if (item == null || item.getType().isAir()) {
                continue;
            }
            if (!InventoryCore.addItem(player, item).isEmpty()) {
                store.put(tx.withPhase(ShopTransaction.Phase.DELIVERY_UNCERTAIN));
                saveRequiredOrFault();
                inFlight.remove(playerId);
                logger.log(Level.SEVERE, "[Shop] Delivery produced unexpected leftovers for " + playerId);
                deliverCallback(callback, ShopTransactionResult.failure(
                    "Tu entrega quedó pendiente de revisión. Contactá a un administrador."));
                return;
            }
        }
        String after = encodeInventorySnapshot(player);
        PlayerDataCheckpoint.PendingSave pendingSave = PlayerDataCheckpoint.prepareSave(
            player, DELIVERY_RECEIPT, tx.receiptId());
        ShopTransaction recorded = tx.withInventoryAfter(tx.phase(), after);
        store.put(recorded);
        store.saveAsync(persistence)
            .thenCompose(ignored -> PlayerDataCheckpoint.confirmAsync(pendingSave, persistence))
            .whenCompleteAsync((ignored, error) -> {
                if (error != null) {
                    inFlight.remove(playerId);
                    logger.log(Level.SEVERE, "[Shop] Delivery checkpoint failed for " + playerId, error);
                    store.put(recorded.withPhase(ShopTransaction.Phase.DELIVERY_UNCERTAIN));
                    saveRequiredOrFault();
                    deliverCallback(callback, ShopTransactionResult.failure(
                        "Tu entrega quedó pendiente de revisión. Contactá a un administrador."));
                    return;
                }
                store.remove(playerId);
                store.saveAsync(persistence).whenCompleteAsync((v2, finishErr) -> {
                    inFlight.remove(playerId);
                    if (finishErr != null) {
                        store.markStorageFaulted();
                        logger.log(Level.SEVERE, "[Shop] Failed clearing finished delivery " + tx.id(), finishErr);
                    }
                    int overflow = player.isOnline() ? postGrantEnforcer.applyAsInt(player) : 0;
                    ItemStack resultStack = displayStack != null ? displayStack
                        : (items.length > 0 ? items[0] : null);
                    deliverCallback(callback, ShopTransactionResult.success(successMessage, resultStack, overflow));
                }, mainThread);
            }, mainThread);
    }

    public void recover(Player player) {
        if (closing || store == null || store.storageFaulted() || player == null || !player.isOnline()) {
            return;
        }
        if (plugin != null && (AuthReadiness.awaitingAuthentication(plugin, player)
            || InventoryCore.ownedByOther(plugin.getServer(), player.getUniqueId(), custody))) {
            return;
        }
        UUID playerId = player.getUniqueId();
        ShopTransaction tx = store.find(playerId).orElse(null);
        if (tx == null || !inFlight.add(playerId)) {
            return;
        }
        switch (tx.phase()) {
            case PAYMENT_UNCERTAIN, DELIVERY_UNCERTAIN, TAKE_UNCERTAIN, PAYOUT_UNCERTAIN,
                 WITHDRAWING, PAYING_SELLER -> {
                inFlight.remove(playerId);
                player.sendMessage("§c[Tienda] Tenés una transacción pendiente de revisión. Contactá a un administrador.");
            }
            case TAKING_ITEMS -> recoverTakingItems(player, tx);
            case DELIVERING_ITEMS, RETURNING_ITEMS -> recoverDelivery(player, tx);
        }
    }

    private void recoverTakingItems(Player player, ShopTransaction tx) {
        UUID playerId = player.getUniqueId();
        PlayerDataCheckpoint.containsAsync(player, TAKE_RECEIPT, tx.receiptId(), persistence)
            .whenCompleteAsync((present, error) -> {
                if (error != null) {
                    inFlight.remove(playerId);
                    logger.log(Level.SEVERE, "[Shop] Failed checking take receipt for " + playerId, error);
                    if (player.isOnline()) {
                        player.sendMessage("§c[Tienda] Tu venta quedó pendiente de revisión. Contactá a un administrador.");
                    }
                    return;
                }
                if (Boolean.TRUE.equals(present)) {
                    PlayerDataCheckpoint.confirmAsync(player, TAKE_RECEIPT, tx.receiptId(), persistence)
                        .whenCompleteAsync((v, confirmErr) -> {
                            if (confirmErr != null) {
                                inFlight.remove(playerId);
                                logger.log(Level.SEVERE, "[Shop] Failed confirming take receipt for " + playerId, confirmErr);
                                return;
                            }
                            if (closing || !player.isOnline()) {
                                inFlight.remove(playerId);
                                return;
                            }
                            ShopTransaction paying = tx.withPhase(ShopTransaction.Phase.PAYING_SELLER);
                            store.put(paying);
                            store.saveAsync(persistence).whenCompleteAsync((v2, saveErr) -> {
                                if (saveErr != null) {
                                    store.markStorageFaulted();
                                    inFlight.remove(playerId);
                                    logger.log(Level.SEVERE, "[Shop] Failed persisting PAYING_SELLER on recovery for " + playerId, saveErr);
                                    return;
                                }
                                finishSellDeposit(player, paying, result -> {
                                    if (player.isOnline()) {
                                        player.sendMessage((result.success() ? "§a" : "§c") + result.message());
                                    }
                                });
                            }, mainThread);
                        }, mainThread);
                    return;
                }
                if (tx.inventoryAfter() == null) {
                    cancelUnappliedAsync(playerId, tx.id(), () -> {
                        inFlight.remove(playerId);
                        if (player.isOnline()) {
                            player.sendMessage("§7[Tienda] Tu venta anterior se canceló antes de retirar los ítems.");
                        }
                    });
                } else {
                    store.put(tx.withPhase(ShopTransaction.Phase.TAKE_UNCERTAIN));
                    store.saveAsync(persistence).whenCompleteAsync((v, saveErr) -> {
                        inFlight.remove(playerId);
                        if (saveErr != null) {
                            store.markStorageFaulted();
                        }
                        if (player.isOnline()) {
                            player.sendMessage("§c[Tienda] Tu venta quedó pendiente de revisión. Contactá a un administrador.");
                        }
                    }, mainThread);
                }
            }, mainThread);
    }

    private void recoverDelivery(Player player, ShopTransaction tx) {
        UUID playerId = player.getUniqueId();
        PlayerDataCheckpoint.containsAsync(player, DELIVERY_RECEIPT, tx.receiptId(), persistence)
            .whenCompleteAsync((present, error) -> {
                if (error != null) {
                    inFlight.remove(playerId);
                    logger.log(Level.SEVERE, "[Shop] Failed checking delivery receipt for " + playerId, error);
                    if (player.isOnline()) {
                        player.sendMessage("§c[Tienda] Tu entrega quedó pendiente de revisión. Contactá a un administrador.");
                    }
                    return;
                }
                if (Boolean.TRUE.equals(present)) {
                    PlayerDataCheckpoint.confirmAsync(player, DELIVERY_RECEIPT, tx.receiptId(), persistence)
                        .whenCompleteAsync((v, confirmErr) -> {
                            if (confirmErr != null) {
                                inFlight.remove(playerId);
                                logger.log(Level.SEVERE, "[Shop] Failed confirming delivery receipt for " + playerId, confirmErr);
                                return;
                            }
                            store.remove(playerId);
                            store.saveAsync(persistence).whenCompleteAsync((v2, saveErr) -> {
                                inFlight.remove(playerId);
                                if (saveErr != null) {
                                    store.markStorageFaulted();
                                }
                                if (player.isOnline()) {
                                    player.sendMessage("§a[Tienda] Se confirmó la entrega pendiente de " + tx.entryId() + ".");
                                }
                            }, mainThread);
                        }, mainThread);
                    return;
                }
                if (tx.inventoryAfter() == null) {
                    String msg = tx.phase() == ShopTransaction.Phase.RETURNING_ITEMS
                        ? "No se pudo completar el pago; te devolvimos los ítems de " + tx.entryId() + "."
                        : "Recibiste tu compra pendiente de " + tx.entryId() + ".";
                    deliverTransaction(player, tx, msg, null, result -> {
                        if (player.isOnline()) {
                            player.sendMessage((result.success() ? "§a" : "§c") + result.message());
                        }
                    });
                } else {
                    store.put(tx.withPhase(ShopTransaction.Phase.DELIVERY_UNCERTAIN));
                    store.saveAsync(persistence).whenCompleteAsync((v, saveErr) -> {
                        inFlight.remove(playerId);
                        if (saveErr != null) {
                            store.markStorageFaulted();
                        }
                        if (player.isOnline()) {
                            player.sendMessage("§c[Tienda] Tu entrega quedó pendiente de revisión. Contactá a un administrador.");
                        }
                    }, mainThread);
                }
            }, mainThread);
    }

    // --- Access & helpers ---------------------------------------------------------------------

    private static boolean hasPermission(Player player) {
        return player.hasPermission(OPEN_PERMISSION);
    }

    static boolean canOpen(Plugin plugin, Player player) {
        if (!hasPermission(player)) {
            player.sendMessage("§cNo tenés permiso para usar la tienda.");
            return false;
        }
        return AuthReadiness.requireReady(plugin, player);
    }

    private ShopTransactionResult checkAccess(Player player) {
        if (plugin == null) {
            return null;
        }
        if (!hasPermission(player)) {
            return ShopTransactionResult.failure("No tenés permiso para usar la tienda.");
        }
        if (!AuthReadiness.ready(plugin, player, custody)) {
            return ShopTransactionResult.failure("Esperá a que tu inventario vuelva a estar disponible.");
        }
        return null;
    }

    private ShopTransactionStore requireStore() {
        if (store == null) {
            throw new IllegalStateException("El registro de transacciones no está configurado.");
        }
        return store;
    }

    private ShopTransactionStore requireStoreWritable(UUID playerId) {
        ShopTransactionStore journal = requireStore();
        if (journal.storageFaulted()) {
            throw new IllegalStateException("La tienda está bloqueada por un error de guardado.");
        }
        if (hasPending(playerId)) {
            throw new IllegalStateException("Tenés una transacción pendiente en la tienda.");
        }
        return journal;
    }

    private static ShopTransaction requirePending(
        ShopTransactionStore journal,
        UUID playerId,
        String txId,
        ShopTransaction.Phase expectedPhase
    ) {
        ShopTransaction tx = journal.find(playerId).orElse(null);
        if (tx == null || !tx.id().equals(txId) || tx.phase() != expectedPhase) {
            throw new IllegalStateException("La transacción ya no está en el estado esperado.");
        }
        return tx;
    }

    private void cancelUnappliedAsync(UUID playerId, String txId, Runnable afterCancel) {
        ShopTransaction current = store.find(playerId).orElse(null);
        if (current != null && current.id().equals(txId)
            && (current.phase() == ShopTransaction.Phase.WITHDRAWING
                || (current.phase() == ShopTransaction.Phase.TAKING_ITEMS && current.inventoryAfter() == null))) {
            store.remove(playerId);
            store.saveAsync(persistence).whenCompleteAsync((v, err) -> {
                if (err != null) {
                    store.markStorageFaulted();
                    logger.log(Level.SEVERE, "[Shop] Failed removing cancelled journal " + txId, err);
                }
                if (afterCancel != null) {
                    afterCancel.run();
                }
            }, mainThread);
            return;
        }
        if (afterCancel != null) {
            afterCancel.run();
        }
    }

    private void saveRequiredOrFault() {
        try {
            store.saveRequired(persistence);
        } catch (RuntimeException failure) {
            logger.log(Level.SEVERE, "[Shop] Could not persist shop transaction state", failure);
        }
    }

    private static void deliverCallback(Consumer<ShopTransactionResult> callback, ShopTransactionResult result) {
        if (callback != null) {
            callback.accept(result);
        }
    }

    private boolean canAcceptDelivery(Player player, ItemStack[] items) {
        int stacks = 0;
        for (ItemStack item : items) {
            if (item == null || item.getType().isAir()) {
                continue;
            }
            if (!InventoryLimitModule.allowsDelivery(plugin, player, item)) {
                return false;
            }
            stacks++;
        }
        if (stacks == 0) {
            return true;
        }
        if (stacks == 1) {
            for (ItemStack item : items) {
                if (item != null && !item.getType().isAir()) {
                    return InventoryCore.canFit(player, item);
                }
            }
        }
        int empty = 0;
        for (ItemStack slot : InventoryCore.storage(player)) {
            if (slot == null || slot.getType().isAir()) {
                empty++;
            }
        }
        return empty >= stacks;
    }

    private boolean matchesTradeable(ItemStack stack, ShopEntry entry) {
        return resolver.matches(stack, entry) && ItemTransferPolicy.canTrade(stack);
    }

    private int countMatching(ItemStack[] contents, ShopEntry entry) {
        int total = 0;
        for (ItemStack stack : contents) {
            if (matchesTradeable(stack, entry)) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    private ItemStack[] cloneContents(ItemStack[] contents) {
        ItemStack[] copy = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) {
            copy[i] = contents[i] == null ? null : contents[i].clone();
        }
        return copy;
    }

    private ItemStack[] removeMatching(ItemStack[] contents, ShopEntry entry) {
        List<ItemStack> takenStacks = new ArrayList<>();
        int remaining = entry.amount();
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack stack = contents[i];
            if (!matchesTradeable(stack, entry)) {
                continue;
            }

            int taken = Math.min(stack.getAmount(), remaining);
            ItemStack removed = stack.clone();
            removed.setAmount(taken);
            takenStacks.add(removed);
            int nextAmount = stack.getAmount() - taken;
            remaining -= taken;

            if (nextAmount <= 0) {
                contents[i] = null;
            } else {
                stack.setAmount(nextAmount);
                contents[i] = stack;
            }
        }
        return takenStacks.toArray(ItemStack[]::new);
    }

    private static String encodeItems(ItemStack[] items) {
        return InventoryPayloadLimit.encodeInventory(items);
    }

    private static ItemStack[] decodeItems(String data) {
        return ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(data));
    }

    private static String encodeInventorySnapshot(Player player) {
        return InventoryPayloadLimit.encodeInventory(InventoryCore.snapshot(player));
    }
}
