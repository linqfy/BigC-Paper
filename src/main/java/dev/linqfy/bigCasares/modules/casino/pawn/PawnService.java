package dev.linqfy.bigCasares.modules.casino.pawn;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.InventoryPayloadLimit;
import dev.linqfy.bigCasares.module.runtime.ItemTransferPolicy;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import dev.linqfy.bigCasares.modules.casino.CasinoBank;
import dev.linqfy.bigCasares.modules.casino.CasinoFiles;
import dev.linqfy.bigCasares.modules.casino.CasinoServices;
import dev.linqfy.bigCasares.modules.casino.CasinoSettings;
import dev.linqfy.bigCasares.modules.inventorylimit.InventoryLimitModule;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Pawn tickets, the shop window and item appraisal, persisted in {@code casino/pawn.yml}. */
public final class PawnService implements CasinoServices {

    private static final NamespacedKey TAKE_RECEIPT = new NamespacedKey("bigcasares", "pawn_take_receipt");
    private static final NamespacedKey DELIVERY_RECEIPT = new NamespacedKey("bigcasares", "pawn_delivery_receipt");

    private final CasinoBank bank;
    private final Appraiser appraiser;
    private final PawnLedger ledger;
    private final File file;
    private final Logger logger;
    private final LongSupplier clock;
    private final AsyncPersistence persistence;
    private final Executor mainThread;
    private final Map<UUID, PawnTransaction> pending = new LinkedHashMap<>();
    private final Set<UUID> inFlight = new LinkedHashSet<>();
    private final InventoryCustody custody = this::ownsInventory;
    private boolean storageFaulted;
    private boolean closing;

    public PawnService(CasinoSettings.Pawn settings, CasinoBank bank, File file, Logger logger, LongSupplier clock) {
        this(settings, bank, file, logger, clock, AsyncPersistence.direct(), Runnable::run);
    }

    public PawnService(
        CasinoSettings.Pawn settings,
        CasinoBank bank,
        File file,
        Logger logger,
        LongSupplier clock,
        AsyncPersistence persistence,
        Executor mainThread
    ) {
        this.bank = bank;
        this.appraiser = new Appraiser(settings.prices());
        this.ledger = new PawnLedger(settings.loanRatio(), settings.redeemRatio(), settings.saleRatio(),
            settings.holdHours() * 3_600_000L);
        this.file = file;
        this.logger = logger;
        this.clock = clock;
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
        load();
    }

    public InventoryCustody custody() {
        return custody;
    }

    public boolean ownsInventory(UUID playerId) {
        if (inFlight.contains(playerId)) {
            return true;
        }
        PawnTransaction tx = pending.get(playerId);
        return tx != null && tx.claimsCustody();
    }

    public boolean storageFaulted() {
        return storageFaulted;
    }

    public boolean hasPending(UUID playerId) {
        return pending.containsKey(playerId) || inFlight.contains(playerId);
    }

    public Optional<PawnTransaction> pendingTransaction(UUID playerId) {
        return Optional.ofNullable(pending.get(playerId));
    }

    public List<PawnTransaction> pendingTransactions() {
        return List.copyOf(pending.values());
    }

    public boolean isTicketReserved(String ticketId) {
        if (ticketId == null) {
            return false;
        }
        for (PawnTransaction tx : pending.values()) {
            if (tx.reservesTicket(ticketId)) {
                return true;
            }
        }
        return false;
    }

    public void beginShutdown() {
        closing = true;
    }

    @Override
    public long appraise(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return 0;
        }
        ItemMeta meta = item.getItemMeta();
        int damage = meta instanceof Damageable damageable ? damageable.getDamage() : 0;
        int levels = 0;
        if (meta != null) {
            levels += meta.getEnchants().values().stream().mapToInt(Integer::intValue).sum();
            if (meta instanceof EnchantmentStorageMeta stored) {
                levels += stored.getStoredEnchants().values().stream().mapToInt(Integer::intValue).sum();
            }
        }
        return appraiser.appraise(new AppraisalInput(item.getType().name(), item.getAmount(),
            item.getType().getMaxDurability(), damage, levels)).orElse(0);
    }

    @Override
    public void consign(ItemStack item, long appraisal) {
        if (storageFaulted) {
            throw new IllegalStateException("La casa de empeños está bloqueada por un error de guardado.");
        }
        PawnTicket ticket = ledger.consign(encode(item), nameOf(item), appraisal, clock.getAsLong());
        try {
            saveRequired();
        } catch (RuntimeException failure) {
            ledger.removeTicket(ticket.id());
            throw failure;
        }
    }

    public long offerFor(ItemStack item) {
        long value = appraise(item);
        return value <= 0 ? 0 : ledger.offerFor(value);
    }

    /** Takes the item, pays the loan and returns the ticket. Caller removes the item from the player. */
    public PawnTicket pawn(UUID owner, ItemStack item) {
        requireWritable(owner);
        long value = appraise(item);
        if (value <= 0) {
            throw new IllegalStateException("Eso no lo compramos");
        }
        PawnTicket ticket = ledger.pawn(owner, encode(item), nameOf(item), value, clock.getAsLong());
        if (!bank.deposit(owner, ticket.loan())) {
            ledger.redeem(ticket.id(), owner, clock.getAsLong());
            throw new IllegalStateException("La caja está trabada, volvé en un rato");
        }
        saveRequired();
        return ticket;
    }

    public ItemStack redeem(UUID owner, String ticketId) {
        requireWritable(owner);
        if (isTicketReserved(ticketId)) {
            throw new IllegalStateException("Esa boleta tiene una operación en curso");
        }
        PawnTicket ticket = ledger.find(ticketId).orElseThrow(() -> new IllegalStateException("Esa boleta no existe"));
        if (!owner.equals(ticket.owner())) {
            throw new IllegalStateException("Esa boleta no es tuya");
        }
        if (!bank.withdraw(owner, ticket.redeemPrice())) {
            throw new IllegalStateException("Necesitás " + bank.format(ticket.redeemPrice()));
        }
        try {
            ledger.redeem(ticketId, owner, clock.getAsLong());
        } catch (IllegalStateException expired) {
            bank.deposit(owner, ticket.redeemPrice());
            throw expired;
        }
        saveRequired();
        return decode(ticket.itemData());
    }

    public ItemStack buy(UUID buyer, String ticketId) {
        requireWritable(buyer);
        if (isTicketReserved(ticketId)) {
            throw new IllegalStateException("Esa boleta tiene una operación en curso");
        }
        PawnTicket ticket = ledger.find(ticketId).orElseThrow(() -> new IllegalStateException("Alguien ya se lo llevó"));
        if (!bank.withdraw(buyer, ticket.salePrice())) {
            throw new IllegalStateException("Necesitás " + bank.format(ticket.salePrice()));
        }
        try {
            ledger.buy(ticketId);
        } catch (IllegalStateException gone) {
            bank.deposit(buyer, ticket.salePrice());
            throw gone;
        }
        saveRequired();
        return decode(ticket.itemData());
    }

    // --- Synchronous durable WAL state-machine operations ------------------------------------

    public PawnTransaction beginPawn(UUID owner, String itemData, String itemName, long appraisal, String inventoryBefore) {
        requireWritable(owner);
        if (appraisal <= 0) {
            throw new IllegalStateException("Eso no lo compramos");
        }
        long now = clock.getAsLong();
        long loan = ledger.offerFor(appraisal);
        String ticketId = ledger.reserveTicketId(now);
        PawnTransaction tx = new PawnTransaction(
            UUID.randomUUID().toString(),
            owner,
            PawnTransaction.Kind.PAWN,
            PawnTransaction.Phase.TAKING_ITEMS,
            ticketId,
            itemData,
            itemName,
            appraisal,
            loan,
            now,
            now + ledger.holdMillis(),
            UUID.randomUUID().toString(),
            inventoryBefore,
            null
        );
        pending.put(owner, tx);
        try {
            saveRequired();
        } catch (RuntimeException failure) {
            pending.remove(owner);
            throw failure;
        }
        return tx;
    }

    public PawnTransaction recordPawnTaken(UUID owner, String txId, String inventoryAfter) {
        PawnTransaction tx = requirePending(owner, txId, PawnTransaction.Phase.TAKING_ITEMS);
        PawnTransaction updated = tx.withInventoryAfter(PawnTransaction.Phase.TAKING_ITEMS, inventoryAfter);
        pending.put(owner, updated);
        saveRequired();
        return updated;
    }

    public PawnTransaction markPayingLoan(UUID owner, String txId) {
        PawnTransaction tx = requirePending(owner, txId, PawnTransaction.Phase.TAKING_ITEMS);
        PawnTransaction updated = tx.withPhase(PawnTransaction.Phase.PAYING_LOAN);
        pending.put(owner, updated);
        saveRequired();
        return updated;
    }

    public Optional<PawnTicket> completePawnPayout(UUID owner, String txId) {
        PawnTransaction tx = requirePending(owner, txId, PawnTransaction.Phase.PAYING_LOAN);
        boolean paid;
        try {
            paid = bank.deposit(owner, tx.amount());
        } catch (RuntimeException failure) {
            pending.put(owner, tx.withPhase(PawnTransaction.Phase.PAYOUT_UNCERTAIN));
            saveRequired();
            throw new IllegalStateException("El pago del empeño quedó pendiente de revisión.", failure);
        }
        if (!paid) {
            pending.put(owner, tx.withDeliveryReset(PawnTransaction.Phase.RETURNING_ITEMS, UUID.randomUUID().toString()));
            saveRequired();
            return Optional.empty();
        }
        PawnTicket ticket = ticketFromTransaction(tx);
        ledger.restore(ticket);
        pending.remove(owner);
        saveRequired();
        return Optional.of(ticket);
    }

    public PawnTransaction beginWithdraw(UUID playerId, PawnTransaction.Kind kind, String ticketId, String inventoryBefore) {
        requireWritable(playerId);
        if (kind != PawnTransaction.Kind.REDEEM && kind != PawnTransaction.Kind.BUY) {
            throw new IllegalArgumentException("Kind must be REDEEM or BUY");
        }
        if (isTicketReserved(ticketId)) {
            throw new IllegalStateException("Esa boleta tiene una operación en curso");
        }
        PawnTicket ticket = validateTicketForWithdraw(playerId, kind, ticketId);
        long amount = kind == PawnTransaction.Kind.REDEEM ? ticket.redeemPrice() : ticket.salePrice();
        PawnTransaction tx = new PawnTransaction(
            UUID.randomUUID().toString(),
            playerId,
            kind,
            PawnTransaction.Phase.WITHDRAWING,
            ticket.id(),
            ticket.itemData(),
            ticket.itemName(),
            ticket.loan(),
            amount,
            ticket.createdAtMillis(),
            ticket.expiresAtMillis(),
            UUID.randomUUID().toString(),
            inventoryBefore,
            null
        );
        pending.put(playerId, tx);
        try {
            saveRequired();
        } catch (RuntimeException failure) {
            pending.remove(playerId);
            throw failure;
        }
        return tx;
    }

    public Optional<PawnTransaction> executeWithdraw(UUID playerId, String txId) {
        PawnTransaction tx = requirePending(playerId, txId, PawnTransaction.Phase.WITHDRAWING);
        try {
            validateTicketForWithdraw(playerId, tx.kind(), tx.ticketId());
        } catch (IllegalStateException expiredOrGone) {
            pending.remove(playerId);
            saveRequired();
            throw expiredOrGone;
        }
        boolean charged;
        try {
            charged = bank.withdraw(playerId, tx.amount());
        } catch (RuntimeException failure) {
            pending.put(playerId, tx.withPhase(PawnTransaction.Phase.PAYMENT_UNCERTAIN));
            saveRequired();
            throw new IllegalStateException("El cobro quedó pendiente de revisión.", failure);
        }
        if (!charged) {
            pending.remove(playerId);
            saveRequired();
            return Optional.empty();
        }
        ledger.removeTicket(tx.ticketId());
        PawnTransaction delivering = tx.withPhase(PawnTransaction.Phase.DELIVERING_ITEMS);
        pending.put(playerId, delivering);
        saveRequired();
        return Optional.of(delivering);
    }

    public PawnTransaction recordDelivery(UUID playerId, String txId, String inventoryAfter) {
        PawnTransaction tx = pending.get(playerId);
        if (tx == null || !tx.id().equals(txId)
            || (tx.phase() != PawnTransaction.Phase.DELIVERING_ITEMS
                && tx.phase() != PawnTransaction.Phase.RETURNING_ITEMS)) {
            throw new IllegalStateException("No hay entrega activa para registrar.");
        }
        PawnTransaction updated = tx.withInventoryAfter(tx.phase(), inventoryAfter);
        pending.put(playerId, updated);
        saveRequired();
        return updated;
    }

    public void finishDelivery(UUID playerId, String txId) {
        PawnTransaction tx = pending.get(playerId);
        if (tx == null || !tx.id().equals(txId)) {
            return;
        }
        pending.remove(playerId);
        saveRequired();
    }

    public boolean cancelUnapplied(UUID playerId, String txId) {
        PawnTransaction tx = pending.get(playerId);
        if (tx == null || !tx.id().equals(txId)) {
            return false;
        }
        if (tx.phase() == PawnTransaction.Phase.TAKING_ITEMS && tx.inventoryAfter() == null) {
            pending.remove(playerId);
            saveRequired();
            return true;
        }
        if (tx.phase() == PawnTransaction.Phase.WITHDRAWING) {
            pending.remove(playerId);
            saveRequired();
            return true;
        }
        return false;
    }

    public void markTakeUncertain(UUID playerId, String txId) {
        PawnTransaction tx = pending.get(playerId);
        if (tx != null && tx.id().equals(txId)) {
            pending.put(playerId, tx.withPhase(PawnTransaction.Phase.TAKE_UNCERTAIN));
            saveRequired();
        }
    }

    public void markDeliveryUncertain(UUID playerId, String txId) {
        PawnTransaction tx = pending.get(playerId);
        if (tx != null && tx.id().equals(txId)) {
            pending.put(playerId, tx.withPhase(PawnTransaction.Phase.DELIVERY_UNCERTAIN));
            saveRequired();
        }
    }

    /**
     * Resolves an interrupted/uncertain transaction after staff verification against player inventory and economy logs.
     */
    public boolean resolveTransaction(UUID playerId, boolean confirmed) {
        if (storageFaulted || inFlight.contains(playerId)) {
            return false;
        }
        PawnTransaction tx = pending.get(playerId);
        if (tx == null) {
            return false;
        }
        PawnTransaction previousTx = tx;
        PawnTicket removedTicket = null;
        PawnTicket addedTicket = null;
        switch (tx.phase()) {
            case TAKING_ITEMS, TAKE_UNCERTAIN -> {
                if (!confirmed) {
                    pending.remove(playerId);
                } else {
                    pending.put(playerId, tx.withPhase(PawnTransaction.Phase.PAYING_LOAN));
                    try {
                        saveRequired();
                    } catch (RuntimeException failure) {
                        pending.put(playerId, previousTx);
                        throw failure;
                    }
                    completePawnPayout(playerId, tx.id());
                    return true;
                }
            }
            case PAYING_LOAN, PAYOUT_UNCERTAIN -> {
                if (confirmed) {
                    addedTicket = ticketFromTransaction(tx);
                    ledger.restore(addedTicket);
                    pending.remove(playerId);
                } else {
                    pending.put(playerId, tx.withDeliveryReset(PawnTransaction.Phase.RETURNING_ITEMS,
                        UUID.randomUUID().toString()));
                }
            }
            case WITHDRAWING, PAYMENT_UNCERTAIN -> {
                if (confirmed) {
                    removedTicket = ledger.removeTicket(tx.ticketId());
                    pending.put(playerId, tx.withDeliveryReset(PawnTransaction.Phase.DELIVERING_ITEMS,
                        UUID.randomUUID().toString()));
                } else {
                    pending.remove(playerId);
                }
            }
            case DELIVERING_ITEMS, RETURNING_ITEMS, DELIVERY_UNCERTAIN -> {
                if (confirmed) {
                    if (tx.kind() == PawnTransaction.Kind.REDEEM || tx.kind() == PawnTransaction.Kind.BUY) {
                        removedTicket = ledger.removeTicket(tx.ticketId());
                    }
                    pending.remove(playerId);
                } else {
                    PawnTransaction.Phase deliveryPhase = tx.kind() == PawnTransaction.Kind.PAWN
                        ? PawnTransaction.Phase.RETURNING_ITEMS
                        : PawnTransaction.Phase.DELIVERING_ITEMS;
                    pending.put(playerId, tx.withDeliveryReset(deliveryPhase, UUID.randomUUID().toString()));
                }
            }
        }
        try {
            saveRequired();
            return true;
        } catch (RuntimeException failure) {
            pending.put(playerId, previousTx);
            if (addedTicket != null) {
                ledger.removeTicket(addedTicket.id());
            }
            if (removedTicket != null) {
                ledger.restore(removedTicket);
            }
            throw failure;
        }
    }

    // --- Asynchronous Bukkit flows ------------------------------------------------------------

    public void pawnAsync(Plugin plugin, Player player, ItemStack handSnapshot, long holdHours, Runnable onFinish) {
        UUID playerId = player.getUniqueId();
        if (closing || storageFaulted) {
            player.sendMessage("§6[El Turco] §cLa casa de empeños no puede guardar operaciones ahora.");
            return;
        }
        if (hasPending(playerId)) {
            player.sendMessage("§6[El Turco] §cTenés una operación de empeño pendiente de cierre o revisión.");
            return;
        }
        if (InventoryCore.ownedByOther(plugin.getServer(), playerId, custody)) {
            player.sendMessage("§cTu inventario está ocupado en otra operación.");
            return;
        }
        if (handSnapshot == null || handSnapshot.getType().isAir() || !ItemTransferPolicy.canTrade(handSnapshot)) {
            player.sendMessage("§6[El Turco] §cEse item no se puede empeñar.");
            return;
        }
        long value = appraise(handSnapshot);
        if (value <= 0) {
            player.sendMessage("§6[El Turco] §cEso no lo compramos.");
            return;
        }
        String itemData;
        String before;
        try {
            itemData = encode(handSnapshot);
            before = encodeInventorySnapshot(player);
        } catch (IllegalStateException oversized) {
            player.sendMessage("§cEl item o inventario supera el tamaño permitido para empeñar.");
            return;
        }
        long now = clock.getAsLong();
        long loan = ledger.offerFor(value);
        String ticketId = ledger.reserveTicketId(now);
        PawnTransaction tx = new PawnTransaction(
            UUID.randomUUID().toString(),
            playerId,
            PawnTransaction.Kind.PAWN,
            PawnTransaction.Phase.TAKING_ITEMS,
            ticketId,
            itemData,
            nameOf(handSnapshot),
            value,
            loan,
            now,
            now + ledger.holdMillis(),
            UUID.randomUUID().toString(),
            before,
            null
        );
        if (!inFlight.add(playerId)) {
            return;
        }
        pending.put(playerId, tx);
        saveSnapshotAsync().whenCompleteAsync((ignored, writeError) -> {
            if (writeError != null) {
                pending.remove(playerId);
                inFlight.remove(playerId);
                logger.log(Level.SEVERE, "[Casino] Could not persist initial pawn journal for " + playerId, writeError);
                if (player.isOnline()) {
                    player.sendMessage("§6[El Turco] §cNo se pudo guardar la operación. Intentá de nuevo.");
                }
                return;
            }
            if (closing || !player.isOnline() || InventoryCore.ownedByOther(plugin.getServer(), playerId, custody)
                || !handSnapshot.equals(InventoryCore.mainHand(player))) {
                cancelUnappliedAsync(playerId, tx.id(), () -> {
                    inFlight.remove(playerId);
                    if (player.isOnline() && !closing) {
                        player.sendMessage("§6[El Turco] §cEl item en tu mano cambió; intentá empeñarlo de nuevo.");
                    }
                });
                return;
            }
            InventoryCore.setItemInMainHand(player, null);
            String after = encodeInventorySnapshot(player);
            PlayerDataCheckpoint.PendingSave pendingSave = PlayerDataCheckpoint.prepareSave(
                player, TAKE_RECEIPT, tx.receiptId());
            PawnTransaction taken = tx.withInventoryAfter(PawnTransaction.Phase.TAKING_ITEMS, after);
            pending.put(playerId, taken);
            saveSnapshotAsync()
                .thenCompose(v -> PlayerDataCheckpoint.confirmAsync(pendingSave, persistence))
                .whenCompleteAsync((v, confirmError) -> {
                    if (confirmError != null) {
                        inFlight.remove(playerId);
                        logger.log(Level.SEVERE, "[Casino] Pawn take checkpoint failed for " + playerId, confirmError);
                        if (player.isOnline()) {
                            player.sendMessage("§6[El Turco] §cTu empeño quedó pendiente de revisión. Contactá a un administrador.");
                        }
                        if (closing) {
                            markTakeUncertainSafely(playerId, taken);
                        } else {
                            pending.put(playerId, taken.withPhase(PawnTransaction.Phase.TAKE_UNCERTAIN));
                            saveRequiredOrFault();
                        }
                        return;
                    }
                    if (closing) {
                        inFlight.remove(playerId);
                        return;
                    }
                    PawnTransaction paying = taken.withPhase(PawnTransaction.Phase.PAYING_LOAN);
                    pending.put(playerId, paying);
                    saveSnapshotAsync().whenCompleteAsync((v2, payJournalErr) -> {
                        if (payJournalErr != null) {
                            storageFaulted = true;
                            inFlight.remove(playerId);
                            logger.log(Level.SEVERE, "[Casino] Could not persist PAYING_LOAN for " + playerId, payJournalErr);
                            if (player.isOnline()) {
                                player.sendMessage("§6[El Turco] §cTu empeño quedó pendiente de revisión.");
                            }
                            return;
                        }
                        if (closing) {
                            inFlight.remove(playerId);
                            return;
                        }
                        finishPawnDeposit(plugin, player, paying, holdHours, onFinish);
                    }, mainThread);
                }, mainThread);
        }, mainThread);
    }

    private void finishPawnDeposit(Plugin plugin, Player player, PawnTransaction tx, long holdHours, Runnable onFinish) {
        UUID playerId = player.getUniqueId();
        boolean paid;
        try {
            paid = bank.deposit(playerId, tx.amount());
        } catch (RuntimeException failure) {
            pending.put(playerId, tx.withPhase(PawnTransaction.Phase.PAYOUT_UNCERTAIN));
            saveRequiredOrFault();
            inFlight.remove(playerId);
            logger.log(Level.SEVERE, "[Casino] Pawn loan payout uncertain for " + playerId, failure);
            if (player.isOnline()) {
                player.sendMessage("§6[El Turco] §cEl pago de tu empeño quedó pendiente de revisión. Contactá a un administrador.");
            }
            return;
        }
        if (!paid) {
            PawnTransaction returning = tx.withDeliveryReset(
                PawnTransaction.Phase.RETURNING_ITEMS, UUID.randomUUID().toString());
            pending.put(playerId, returning);
            saveSnapshotAsync().whenCompleteAsync((v, saveErr) -> {
                if (saveErr != null) {
                    storageFaulted = true;
                    inFlight.remove(playerId);
                    logger.log(Level.SEVERE, "[Casino] Could not persist pawn return for " + playerId, saveErr);
                    return;
                }
                deliverTransaction(plugin, player, returning,
                    "§6[El Turco] §cLa caja está trabada, te devolvemos tu " + tx.itemName() + ".", null);
            }, mainThread);
            return;
        }
        PawnTicket ticket = ticketFromTransaction(tx);
        ledger.restore(ticket);
        pending.remove(playerId);
        saveSnapshotAsync().whenCompleteAsync((v, saveErr) -> {
            inFlight.remove(playerId);
            if (saveErr != null) {
                storageFaulted = true;
                logger.log(Level.SEVERE, "[Casino] Failed saving issued pawn ticket " + ticket.id(), saveErr);
            }
            if (player.isOnline()) {
                player.sendMessage("§6[El Turco] §fTomá " + bank.format(ticket.loan()) + ". Boleta §e#" + ticket.id()
                    + "§f. Rescatalo por " + bank.format(ticket.redeemPrice()) + " antes de " + holdHours + " h.");
                player.playSound(player.getLocation(), Sound.BLOCK_CHAIN_PLACE, 0.8f, 1.2f);
            }
            if (onFinish != null) {
                onFinish.run();
            }
        }, mainThread);
    }

    public void redeemAsync(Plugin plugin, Player player, String ticketId, Runnable onFinish) {
        acquireTicketAsync(plugin, player, PawnTransaction.Kind.REDEEM, ticketId,
            "§6[El Turco] §aRescataste tu ", onFinish);
    }

    public void buyAsync(Plugin plugin, Player player, String ticketId, Runnable onFinish) {
        acquireTicketAsync(plugin, player, PawnTransaction.Kind.BUY, ticketId,
            "§6[El Turco] §aCompraste ", onFinish);
    }

    private void acquireTicketAsync(
        Plugin plugin,
        Player player,
        PawnTransaction.Kind kind,
        String ticketId,
        String successPrefix,
        Runnable onFinish
    ) {
        UUID playerId = player.getUniqueId();
        if (closing || storageFaulted) {
            player.sendMessage("§6[El Turco] §cLa casa de empeños no puede guardar operaciones ahora.");
            return;
        }
        if (hasPending(playerId)) {
            player.sendMessage("§6[El Turco] §cTenés una operación pendiente de entrega o revisión.");
            return;
        }
        if (InventoryCore.ownedByOther(plugin.getServer(), playerId, custody)) {
            player.sendMessage("§cTu inventario está ocupado en otra operación.");
            return;
        }
        if (isTicketReserved(ticketId)) {
            player.sendMessage("§6[El Turco] §cEsa boleta ya tiene una operación en curso.");
            return;
        }
        PawnTicket ticket;
        ItemStack previewItem;
        try {
            ticket = validateTicketForWithdraw(playerId, kind, ticketId);
            previewItem = decode(ticket.itemData());
        } catch (RuntimeException refused) {
            player.sendMessage("§6[El Turco] §c" + refused.getMessage());
            return;
        }
        if (kind == PawnTransaction.Kind.BUY && !ItemTransferPolicy.canTrade(previewItem)) {
            player.sendMessage("§cEse item requiere revisión del staff.");
            return;
        }
        if (!InventoryLimitModule.allowsDelivery(plugin, player, previewItem)
            || !InventoryCore.canFit(player, previewItem)) {
            player.sendMessage("§cLiberá espacio en tu inventario antes de retirar este item.");
            return;
        }
        long price = kind == PawnTransaction.Kind.REDEEM ? ticket.redeemPrice() : ticket.salePrice();
        if (bank.balance(playerId) < price) {
            player.sendMessage("§6[El Turco] §cNecesitás " + bank.format(price));
            return;
        }
        String before;
        try {
            before = encodeInventorySnapshot(player);
        } catch (IllegalStateException oversized) {
            player.sendMessage("§cTu inventario supera el tamaño permitido para la transacción.");
            return;
        }
        PawnTransaction tx = new PawnTransaction(
            UUID.randomUUID().toString(),
            playerId,
            kind,
            PawnTransaction.Phase.WITHDRAWING,
            ticket.id(),
            ticket.itemData(),
            ticket.itemName(),
            ticket.loan(),
            price,
            ticket.createdAtMillis(),
            ticket.expiresAtMillis(),
            UUID.randomUUID().toString(),
            before,
            null
        );
        if (!inFlight.add(playerId)) {
            return;
        }
        pending.put(playerId, tx);
        saveSnapshotAsync().whenCompleteAsync((v, writeErr) -> {
            if (writeErr != null) {
                pending.remove(playerId);
                inFlight.remove(playerId);
                logger.log(Level.SEVERE, "[Casino] Could not persist WITHDRAWING journal for " + playerId, writeErr);
                if (player.isOnline()) {
                    player.sendMessage("§6[El Turco] §cNo se pudo guardar la operación. Intentá de nuevo.");
                }
                return;
            }
            if (closing || !player.isOnline()) {
                cancelUnappliedAsync(playerId, tx.id(), () -> inFlight.remove(playerId));
                return;
            }
            try {
                validateTicketForWithdraw(playerId, kind, ticketId);
            } catch (IllegalStateException expiredOrGone) {
                cancelUnappliedAsync(playerId, tx.id(), () -> {
                    inFlight.remove(playerId);
                    if (player.isOnline()) {
                        player.sendMessage("§6[El Turco] §c" + expiredOrGone.getMessage());
                    }
                });
                return;
            }
            if (!InventoryLimitModule.allowsDelivery(plugin, player, previewItem)
                || !InventoryCore.canFit(player, previewItem)
                || InventoryCore.ownedByOther(plugin.getServer(), playerId, custody)) {
                cancelUnappliedAsync(playerId, tx.id(), () -> {
                    inFlight.remove(playerId);
                    if (player.isOnline()) {
                        player.sendMessage("§cLiberá espacio en tu inventario antes de retirar este item.");
                    }
                });
                return;
            }
            boolean charged;
            try {
                charged = bank.withdraw(playerId, tx.amount());
            } catch (RuntimeException failure) {
                pending.put(playerId, tx.withPhase(PawnTransaction.Phase.PAYMENT_UNCERTAIN));
                saveRequiredOrFault();
                inFlight.remove(playerId);
                logger.log(Level.SEVERE, "[Casino] Pawn payment uncertain for " + playerId, failure);
                if (player.isOnline()) {
                    player.sendMessage("§6[El Turco] §cEl cobro quedó pendiente de revisión. Contactá a un administrador.");
                }
                return;
            }
            if (!charged) {
                cancelUnappliedAsync(playerId, tx.id(), () -> {
                    inFlight.remove(playerId);
                    if (player.isOnline()) {
                        player.sendMessage("§6[El Turco] §cNecesitás " + bank.format(tx.amount()));
                    }
                });
                return;
            }
            ledger.removeTicket(ticket.id());
            PawnTransaction delivering = tx.withPhase(PawnTransaction.Phase.DELIVERING_ITEMS);
            pending.put(playerId, delivering);
            saveSnapshotAsync().whenCompleteAsync((v2, delivJournalErr) -> {
                if (delivJournalErr != null) {
                    storageFaulted = true;
                    inFlight.remove(playerId);
                    logger.log(Level.SEVERE, "[Casino] Could not persist DELIVERING_ITEMS for " + playerId, delivJournalErr);
                    if (player.isOnline()) {
                        player.sendMessage("§6[El Turco] §cTu entrega quedó pendiente de revisión.");
                    }
                    return;
                }
                deliverTransaction(plugin, player, delivering, successPrefix + ticket.itemName() + ".", onFinish);
            }, mainThread);
        }, mainThread);
    }

    /** Delivers an already-paid or returned item transaction while {@code inFlight} is held for the player. */
    private void deliverTransaction(
        Plugin plugin,
        Player player,
        PawnTransaction tx,
        String successMessage,
        Runnable onFinish
    ) {
        UUID playerId = player.getUniqueId();
        if (closing || !player.isOnline() || InventoryCore.ownedByOther(plugin.getServer(), playerId, custody)) {
            inFlight.remove(playerId);
            return;
        }
        ItemStack item;
        try {
            item = decode(tx.itemData());
        } catch (RuntimeException corrupt) {
            pending.put(playerId, tx.withPhase(PawnTransaction.Phase.DELIVERY_UNCERTAIN));
            saveRequiredOrFault();
            inFlight.remove(playerId);
            logger.log(Level.SEVERE, "[Casino] Corrupt pawn item for delivery " + tx.id(), corrupt);
            if (player.isOnline()) {
                player.sendMessage("§6[El Turco] §cTu entrega quedó pendiente de revisión.");
            }
            return;
        }
        if (!InventoryLimitModule.allowsDelivery(plugin, player, item) || !InventoryCore.canFit(player, item)) {
            inFlight.remove(playerId);
            player.sendMessage("§6[El Turco] §eLiberá espacio en tu inventario para recibir " + tx.itemName()
                + ". Te lo entregamos al volver a entrar o liberar lugar.");
            return;
        }
        Map<Integer, ItemStack> leftovers = InventoryCore.addItem(player, item);
        if (!leftovers.isEmpty()) {
            pending.put(playerId, tx.withPhase(PawnTransaction.Phase.DELIVERY_UNCERTAIN));
            saveRequiredOrFault();
            inFlight.remove(playerId);
            logger.log(Level.SEVERE, "[Casino] Pawn delivery produced unexpected leftovers for " + playerId);
            player.sendMessage("§6[El Turco] §cTu entrega quedó pendiente de revisión. Contactá a un administrador.");
            return;
        }
        String after = encodeInventorySnapshot(player);
        PlayerDataCheckpoint.PendingSave pendingSave = PlayerDataCheckpoint.prepareSave(
            player, DELIVERY_RECEIPT, tx.receiptId());
        PawnTransaction recorded = tx.withInventoryAfter(tx.phase(), after);
        pending.put(playerId, recorded);
        saveSnapshotAsync()
            .thenCompose(v -> PlayerDataCheckpoint.confirmAsync(pendingSave, persistence))
            .whenCompleteAsync((v, error) -> {
                if (error != null) {
                    inFlight.remove(playerId);
                    logger.log(Level.SEVERE, "[Casino] Pawn delivery checkpoint failed for " + playerId, error);
                    if (player.isOnline()) {
                        player.sendMessage("§6[El Turco] §cTu entrega quedó pendiente de revisión. Contactá a un administrador.");
                    }
                    if (closing) {
                        markDeliveryUncertainSafely(playerId, recorded);
                    } else {
                        pending.put(playerId, recorded.withPhase(PawnTransaction.Phase.DELIVERY_UNCERTAIN));
                        saveRequiredOrFault();
                    }
                    return;
                }
                pending.remove(playerId);
                saveSnapshotAsync().whenCompleteAsync((v2, finishErr) -> {
                    inFlight.remove(playerId);
                    if (finishErr != null) {
                        storageFaulted = true;
                        logger.log(Level.SEVERE, "[Casino] Failed clearing finished pawn delivery " + tx.id(), finishErr);
                    }
                    if (player.isOnline()) {
                        player.sendMessage(successMessage);
                        if (tx.kind() == PawnTransaction.Kind.BUY) {
                            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_YES, 0.8f, 1f);
                        }
                    }
                    if (onFinish != null) {
                        onFinish.run();
                    }
                }, mainThread);
            }, mainThread);
    }

    public void recover(Plugin plugin, Player player, long holdHours) {
        if (closing || storageFaulted || !player.isOnline()) {
            return;
        }
        UUID playerId = player.getUniqueId();
        PawnTransaction tx = pending.get(playerId);
        if (tx == null || !inFlight.add(playerId)) {
            return;
        }
        switch (tx.phase()) {
            case TAKE_UNCERTAIN, PAYOUT_UNCERTAIN, PAYMENT_UNCERTAIN, DELIVERY_UNCERTAIN,
                 PAYING_LOAN, WITHDRAWING -> {
                inFlight.remove(playerId);
                player.sendMessage("§6[El Turco] §cTenés una operación de empeño pendiente de revisión. Contactá a un administrador.");
            }
            case TAKING_ITEMS -> recoverTakingItems(plugin, player, tx, holdHours);
            case DELIVERING_ITEMS, RETURNING_ITEMS -> recoverDelivery(plugin, player, tx);
        }
    }

    private void recoverTakingItems(Plugin plugin, Player player, PawnTransaction tx, long holdHours) {
        UUID playerId = player.getUniqueId();
        PlayerDataCheckpoint.containsAsync(player, TAKE_RECEIPT, tx.receiptId(), persistence)
            .whenCompleteAsync((present, error) -> {
                if (error != null) {
                    inFlight.remove(playerId);
                    logger.log(Level.SEVERE, "[Casino] Failed checking pawn take receipt for " + playerId, error);
                    if (player.isOnline()) {
                        player.sendMessage("§6[El Turco] §cTu empeño quedó pendiente de revisión. Contactá a un administrador.");
                    }
                    return;
                }
                if (Boolean.TRUE.equals(present)) {
                    PlayerDataCheckpoint.confirmAsync(player, TAKE_RECEIPT, tx.receiptId(), persistence)
                        .whenCompleteAsync((v, confirmErr) -> {
                            if (confirmErr != null) {
                                inFlight.remove(playerId);
                                logger.log(Level.SEVERE, "[Casino] Failed confirming pawn take receipt for " + playerId, confirmErr);
                                return;
                            }
                            if (closing) {
                                inFlight.remove(playerId);
                                return;
                            }
                            PawnTransaction paying = tx.withPhase(PawnTransaction.Phase.PAYING_LOAN);
                            pending.put(playerId, paying);
                            saveSnapshotAsync().whenCompleteAsync((v2, saveErr) -> {
                                if (saveErr != null) {
                                    storageFaulted = true;
                                    inFlight.remove(playerId);
                                    logger.log(Level.SEVERE, "[Casino] Failed persisting PAYING_LOAN on recovery for " + playerId, saveErr);
                                    return;
                                }
                                finishPawnDeposit(plugin, player, paying, holdHours, null);
                            }, mainThread);
                        }, mainThread);
                    return;
                }
                if (tx.inventoryAfter() == null) {
                    cancelUnappliedAsync(playerId, tx.id(), () -> {
                        inFlight.remove(playerId);
                        if (player.isOnline()) {
                            player.sendMessage("§6[El Turco] §7Tu empeño anterior se canceló antes de tomar el ítem.");
                        }
                    });
                } else {
                    pending.put(playerId, tx.withPhase(PawnTransaction.Phase.TAKE_UNCERTAIN));
                    saveSnapshotAsync().whenCompleteAsync((v, saveErr) -> {
                        inFlight.remove(playerId);
                        if (saveErr != null) {
                            storageFaulted = true;
                        }
                        if (player.isOnline()) {
                            player.sendMessage("§6[El Turco] §cTu empeño quedó pendiente de revisión. Contactá a un administrador.");
                        }
                    }, mainThread);
                }
            }, mainThread);
    }

    private void recoverDelivery(Plugin plugin, Player player, PawnTransaction tx) {
        UUID playerId = player.getUniqueId();
        PlayerDataCheckpoint.containsAsync(player, DELIVERY_RECEIPT, tx.receiptId(), persistence)
            .whenCompleteAsync((present, error) -> {
                if (error != null) {
                    inFlight.remove(playerId);
                    logger.log(Level.SEVERE, "[Casino] Failed checking pawn delivery receipt for " + playerId, error);
                    if (player.isOnline()) {
                        player.sendMessage("§6[El Turco] §cTu entrega quedó pendiente de revisión. Contactá a un administrador.");
                    }
                    return;
                }
                if (Boolean.TRUE.equals(present)) {
                    PlayerDataCheckpoint.confirmAsync(player, DELIVERY_RECEIPT, tx.receiptId(), persistence)
                        .whenCompleteAsync((v, confirmErr) -> {
                            if (confirmErr != null) {
                                inFlight.remove(playerId);
                                logger.log(Level.SEVERE, "[Casino] Failed confirming pawn delivery receipt for " + playerId, confirmErr);
                                return;
                            }
                            pending.remove(playerId);
                            saveSnapshotAsync().whenCompleteAsync((v2, saveErr) -> {
                                inFlight.remove(playerId);
                                if (saveErr != null) {
                                    storageFaulted = true;
                                }
                                if (player.isOnline()) {
                                    player.sendMessage("§6[El Turco] §aSe confirmó la entrega de tu " + tx.itemName() + ".");
                                }
                            }, mainThread);
                        }, mainThread);
                    return;
                }
                if (tx.inventoryAfter() == null) {
                    deliverTransaction(plugin, player, tx,
                        "§6[El Turco] §aRecibiste tu " + tx.itemName() + " pendiente.", null);
                } else {
                    pending.put(playerId, tx.withPhase(PawnTransaction.Phase.DELIVERY_UNCERTAIN));
                    saveSnapshotAsync().whenCompleteAsync((v, saveErr) -> {
                        inFlight.remove(playerId);
                        if (saveErr != null) {
                            storageFaulted = true;
                        }
                        if (player.isOnline()) {
                            player.sendMessage("§6[El Turco] §cTu entrega quedó pendiente de revisión. Contactá a un administrador.");
                        }
                    }, mainThread);
                }
            }, mainThread);
    }

    /** Moves expired tickets to the window. Returns how many moved. */
    public int expire() {
        if (storageFaulted) {
            return 0;
        }
        int moved = ledger.expire(clock.getAsLong(), this::isTicketReserved).size();
        if (moved > 0) {
            save();
        }
        return moved;
    }

    public List<PawnTicket> pawnedBy(UUID owner) {
        return ledger.pawnedBy(owner).stream().filter(t -> !isTicketReserved(t.id())).toList();
    }

    public List<PawnTicket> showcase() {
        return ledger.showcase().stream().filter(t -> !isTicketReserved(t.id())).toList();
    }

    public ItemStack preview(PawnTicket ticket) {
        return decode(ticket.itemData());
    }

    public long now() {
        return clock.getAsLong();
    }

    // --- Internal helpers ---------------------------------------------------------------------

    private void requireWritable(UUID playerId) {
        if (storageFaulted) {
            throw new IllegalStateException("La casa de empeños está bloqueada por un error de guardado.");
        }
        if (hasPending(playerId)) {
            throw new IllegalStateException("Tenés una operación de empeño pendiente de cierre o revisión.");
        }
    }

    private PawnTransaction requirePending(UUID playerId, String txId, PawnTransaction.Phase expectedPhase) {
        PawnTransaction tx = pending.get(playerId);
        if (tx == null || !tx.id().equals(txId) || tx.phase() != expectedPhase) {
            throw new IllegalStateException("La operación ya no está en el estado esperado.");
        }
        return tx;
    }

    private PawnTicket validateTicketForWithdraw(UUID playerId, PawnTransaction.Kind kind, String ticketId) {
        if (kind == PawnTransaction.Kind.REDEEM) {
            PawnTicket ticket = ledger.find(ticketId)
                .orElseThrow(() -> new IllegalStateException("Esa boleta no existe"));
            if (!playerId.equals(ticket.owner())) {
                throw new IllegalStateException("Esa boleta no es tuya");
            }
            if (ticket.state() != PawnTicket.State.PAWNED || clock.getAsLong() >= ticket.expiresAtMillis()) {
                throw new IllegalStateException("La boleta venció: el ítem pasó a la vitrina");
            }
            return ticket;
        }
        PawnTicket ticket = ledger.find(ticketId)
            .orElseThrow(() -> new IllegalStateException("Alguien ya se lo llevó"));
        if (ticket.state() != PawnTicket.State.SHOWCASE) {
            throw new IllegalStateException("Alguien ya se lo llevó");
        }
        return ticket;
    }

    private PawnTicket ticketFromTransaction(PawnTransaction tx) {
        long loan = tx.amount();
        return new PawnTicket(tx.ticketId(), tx.playerId(), tx.itemData(), tx.itemName(), loan,
            ledger.redeemPriceFor(loan), ledger.salePrice(tx.appraisal()), tx.createdAtMillis(), tx.expiresAtMillis(),
            PawnTicket.State.PAWNED);
    }

    private void cancelUnappliedAsync(UUID playerId, String txId, Runnable afterCancel) {
        PawnTransaction current = pending.get(playerId);
        if (current != null && current.id().equals(txId)
            && (current.phase() == PawnTransaction.Phase.WITHDRAWING
                || (current.phase() == PawnTransaction.Phase.TAKING_ITEMS && current.inventoryAfter() == null))) {
            pending.remove(playerId);
            saveSnapshotAsync().whenCompleteAsync((v, err) -> {
                if (err != null) {
                    storageFaulted = true;
                    logger.log(Level.SEVERE, "[Casino] Failed removing cancelled pawn journal " + txId, err);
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

    private static String encode(ItemStack item) {
        return InventoryPayloadLimit.encode(item.serializeAsBytes(), InventoryPayloadLimit.ITEM_BYTES);
    }

    private static String encodeInventorySnapshot(Player player) {
        ItemStack[] items = InventoryCore.snapshot(player);
        for (int slot = 0; slot < items.length; slot++) {
            if (items[slot] == null) {
                items[slot] = ItemStack.empty();
            }
        }
        return InventoryPayloadLimit.encodeInventory(items);
    }

    private static ItemStack decode(String data) {
        return ItemStack.deserializeBytes(Base64.getDecoder().decode(data));
    }

    private static String nameOf(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName() && meta.displayName() != null) {
            return PlainTextComponentSerializer.plainText().serialize(meta.displayName());
        }
        String raw = item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return (item.getAmount() > 1 ? item.getAmount() + "x " : "") + raw;
    }

    private YamlConfiguration serializeYaml() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (PawnTicket ticket : ledger.all()) {
            String path = "tickets." + ticket.id();
            yaml.set(path + ".owner", ticket.owner() == null ? null : ticket.owner().toString());
            yaml.set(path + ".item", ticket.itemData());
            yaml.set(path + ".name", ticket.itemName());
            yaml.set(path + ".loan", ticket.loan());
            yaml.set(path + ".redeem", ticket.redeemPrice());
            yaml.set(path + ".sale", ticket.salePrice());
            yaml.set(path + ".created", ticket.createdAtMillis());
            yaml.set(path + ".expires", ticket.expiresAtMillis());
            yaml.set(path + ".state", ticket.state().name());
        }
        for (PawnTransaction tx : pending.values()) {
            String path = "transactions." + tx.playerId();
            yaml.set(path + ".id", tx.id());
            yaml.set(path + ".kind", tx.kind().name());
            yaml.set(path + ".phase", tx.phase().name());
            yaml.set(path + ".ticket-id", tx.ticketId());
            yaml.set(path + ".item", tx.itemData());
            yaml.set(path + ".name", tx.itemName());
            yaml.set(path + ".appraisal", tx.appraisal());
            yaml.set(path + ".amount", tx.amount());
            yaml.set(path + ".created", tx.createdAtMillis());
            yaml.set(path + ".expires", tx.expiresAtMillis());
            yaml.set(path + ".receipt", tx.receiptId());
            yaml.set(path + ".inventory-before", tx.inventoryBefore());
            yaml.set(path + ".inventory-after", tx.inventoryAfter());
        }
        return yaml;
    }

    private CompletableFuture<Void> saveSnapshotAsync() {
        if (storageFaulted) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("La casa de empeños está bloqueada por un error de guardado."));
        }
        String serialized = serializeYaml().saveToString();
        return persistence.run("pawn", () -> CasinoFiles.durableSave(serialized, file));
    }

    private void save() {
        if (storageFaulted) {
            return;
        }
        String serialized = serializeYaml().saveToString();
        if (closing) {
            try {
                CasinoFiles.durableSave(serialized, file);
            } catch (IOException failure) {
                storageFaulted = true;
                logger.log(Level.SEVERE, "[Casino] Could not save the pawn shop", failure);
            }
            return;
        }
        persistence.run("pawn", () -> CasinoFiles.durableSave(serialized, file))
            .whenComplete((ignored, failure) -> {
                if (failure != null) {
                    storageFaulted = true;
                    logger.log(Level.SEVERE, "[Casino] Could not save the pawn shop", failure);
                }
            });
    }

    private void saveRequired() {
        if (storageFaulted) {
            throw new IllegalStateException("La casa de empeños está bloqueada por un error de guardado.");
        }
        try {
            CasinoFiles.durableSave(serializeYaml(), file);
        } catch (IOException failure) {
            storageFaulted = true;
            throw new IllegalStateException("Could not save the pawn shop", failure);
        }
    }

    private void saveRequiredOrFault() {
        try {
            saveRequired();
        } catch (RuntimeException failure) {
            logger.log(Level.SEVERE, "[Casino] Could not persist pawn transaction state", failure);
        }
    }

    private void markTakeUncertainSafely(UUID playerId, PawnTransaction tx) {
        pending.put(playerId, tx.withPhase(PawnTransaction.Phase.TAKE_UNCERTAIN));
        saveRequiredOrFault();
    }

    private void markDeliveryUncertainSafely(UUID playerId, PawnTransaction tx) {
        pending.put(playerId, tx.withPhase(PawnTransaction.Phase.DELIVERY_UNCERTAIN));
        saveRequiredOrFault();
    }

    private void load() {
        storageFaulted = false;
        if (!file.isFile()) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(Files.readString(file.toPath(), StandardCharsets.UTF_8));
        } catch (IOException | InvalidConfigurationException | RuntimeException failure) {
            storageFaulted = true;
            logger.log(Level.SEVERE, "[Casino] Could not load pawn.yml; pawn operations disabled until restart.", failure);
            return;
        }
        ConfigurationSection tickets = yaml.getConfigurationSection("tickets");
        if (tickets != null) {
            for (String id : tickets.getKeys(false)) {
                ConfigurationSection entry = tickets.getConfigurationSection(id);
                try {
                    if (entry == null) {
                        throw new IllegalArgumentException("Missing section for ticket " + id);
                    }
                    String owner = entry.getString("owner");
                    String itemData = Objects.requireNonNull(entry.getString("item"), "item");
                    ledger.restore(new PawnTicket(
                        id,
                        owner == null ? null : UUID.fromString(owner),
                        itemData,
                        entry.getString("name", "?"),
                        entry.getLong("loan"),
                        entry.getLong("redeem"),
                        entry.getLong("sale"),
                        entry.getLong("created"),
                        entry.getLong("expires"),
                        PawnTicket.State.valueOf(entry.getString("state", "SHOWCASE"))
                    ));
                } catch (RuntimeException invalid) {
                    storageFaulted = true;
                    logger.log(Level.SEVERE, "[Casino] Corrupt pawn ticket " + id + "; pawn operations disabled.", invalid);
                    return;
                }
            }
        }
        boolean needsResave = false;
        ConfigurationSection txSection = yaml.getConfigurationSection("transactions");
        if (txSection != null) {
            for (String key : txSection.getKeys(false)) {
                ConfigurationSection entry = txSection.getConfigurationSection(key);
                try {
                    if (entry == null) {
                        throw new IllegalArgumentException("Missing section for transaction " + key);
                    }
                    UUID playerId = UUID.fromString(key);
                    PawnTransaction.Phase phase = PawnTransaction.Phase.valueOf(entry.getString("phase", ""));
                    if (phase == PawnTransaction.Phase.PAYING_LOAN) {
                        phase = PawnTransaction.Phase.PAYOUT_UNCERTAIN;
                        needsResave = true;
                        logger.severe("[Casino] Pawn loan payout needs admin review for " + playerId);
                    } else if (phase == PawnTransaction.Phase.WITHDRAWING) {
                        phase = PawnTransaction.Phase.PAYMENT_UNCERTAIN;
                        needsResave = true;
                        logger.severe("[Casino] Pawn payment needs admin review for " + playerId);
                    }
                    PawnTransaction tx = new PawnTransaction(
                        Objects.requireNonNull(entry.getString("id"), "id"),
                        playerId,
                        PawnTransaction.Kind.valueOf(entry.getString("kind", "")),
                        phase,
                        Objects.requireNonNull(entry.getString("ticket-id"), "ticket-id"),
                        Objects.requireNonNull(entry.getString("item"), "item"),
                        entry.getString("name", "?"),
                        entry.getLong("appraisal"),
                        entry.getLong("amount"),
                        entry.getLong("created"),
                        entry.getLong("expires"),
                        Objects.requireNonNull(entry.getString("receipt"), "receipt"),
                        entry.getString("inventory-before"),
                        entry.getString("inventory-after")
                    );
                    ledger.observeTicketId(tx.ticketId());
                    pending.put(playerId, tx);
                } catch (RuntimeException invalid) {
                    storageFaulted = true;
                    logger.log(Level.SEVERE, "[Casino] Corrupt pawn transaction " + key + "; pawn operations disabled.", invalid);
                    return;
                }
            }
        }
        if (needsResave) {
            try {
                saveRequired();
            } catch (RuntimeException failure) {
                logger.log(Level.SEVERE, "[Casino] Failed persisting promoted pawn review state", failure);
            }
        }
    }
}
