package dev.linqfy.bigCasares.modules.inventoryhistory;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import dev.linqfy.bigCasares.modules.inventoryhistory.InventoryHistoryStore.Entry;
import dev.linqfy.bigCasares.modules.inventoryhistory.InventoryHistoryStore.Metadata;
import dev.linqfy.bigCasares.modules.inventoryhistory.InventoryHistoryStore.Reason;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

final class InventoryHistoryService implements InventoryCustody {
    private static final int PAYLOAD_VERSION = 1;
    private static final int MAX_SLOTS = 128;

    private final InventoryHistoryStore store;
    private final Clock clock;
    private final Logger logger;
    private final Predicate<Player> inventoryAvailable;
    private final NamespacedKey receiptKey;
    private final AsyncPersistence persistence;
    private final Executor mainThread;
    private final Set<UUID> activeRestores = ConcurrentHashMap.newKeySet();

    InventoryHistoryService(
        InventoryHistoryStore store,
        Clock clock,
        Logger logger,
        Predicate<Player> inventoryAvailable,
        NamespacedKey receiptKey
    ) {
        this(store, clock, logger, inventoryAvailable, receiptKey, AsyncPersistence.direct(), Runnable::run);
    }

    InventoryHistoryService(
        InventoryHistoryStore store,
        Clock clock,
        Logger logger,
        Predicate<Player> inventoryAvailable,
        NamespacedKey receiptKey,
        AsyncPersistence persistence,
        Executor mainThread
    ) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.inventoryAvailable = Objects.requireNonNull(inventoryAvailable, "inventoryAvailable");
        this.receiptKey = Objects.requireNonNull(receiptKey, "receiptKey");
        this.persistence = Objects.requireNonNull(persistence, "persistence");
        this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
    }

    @Override
    public boolean ownsInventory(UUID playerId) {
        return activeRestores.contains(playerId);
    }

    List<Metadata> list(UUID playerId, LocalDate date) throws IOException {
        return awaitIo(listAsync(playerId, date));
    }

    CompletableFuture<List<Metadata>> listAsync(UUID playerId, LocalDate date) {
        return persistence.submit(playerId, () -> store.list(playerId, date));
    }

    Optional<Snapshot> load(UUID playerId, UUID id) throws IOException {
        return awaitIo(loadAsync(playerId, id));
    }

    CompletableFuture<Optional<Snapshot>> loadAsync(UUID playerId, UUID id) {
        return persistence.submit(playerId, () -> store.load(playerId, id))
            .thenApplyAsync(entry -> {
                if (entry.isEmpty()) {
                    return Optional.<Snapshot>empty();
                }
                try {
                    return Optional.of(decode(entry.get()));
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }, mainThread);
    }

    void record(Player player, Reason reason) {
        UUID playerId = player.getUniqueId();
        Entry entry;
        try {
            ItemStack[] contents = InventoryCore.snapshot(player);
            ItemStack cursor = InventoryCore.cursor(player);
            if (reason != Reason.PRE_DEATH && !present(cursor)
                && Arrays.stream(contents).noneMatch(InventoryHistoryService::present)) {
                return;
            }
            entry = encodeEntry(player, reason, contents, cursor, InventoryCore.heldItemSlot(player));
        } catch (IOException | RuntimeException failure) {
            logger.log(Level.SEVERE, "No se pudo guardar el historial de inventario de " + playerId, failure);
            return;
        }
        persistence.run(playerId, () -> store.save(entry)).whenComplete((ignored, failure) -> {
            if (failure != null) {
                logger.log(Level.SEVERE, "No se pudo guardar el historial de inventario de " + playerId, unwrap(failure));
            }
        });
    }

    boolean restore(Player player, Snapshot snapshot, String actor) throws IOException {
        return awaitIo(restoreAsync(player, snapshot, actor));
    }

    CompletableFuture<Boolean> restoreAsync(Player player, Snapshot snapshot, String actor) {
        UUID playerId = player.getUniqueId();
        if (!snapshot.metadata().playerId().equals(playerId) || !canRestore(player)
            || activeRestores.contains(playerId)) {
            return CompletableFuture.completedFuture(false);
        }
        ItemStack[] contents;
        InventoryCore.Checkpoint replacement;
        try {
            contents = fit(snapshot.contents(), InventoryCore.size(player));
            replacement = InventoryCore.checkpoint(playerId, contents, snapshot.cursor(), snapshot.heldSlot());
        } catch (IOException | RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        player.closeInventory();
        if (!canRestore(player) || !activeRestores.add(playerId)) {
            return CompletableFuture.completedFuture(false);
        }

        InventoryCore.Checkpoint before;
        Entry backupEntry;
        try {
            before = InventoryCore.checkpoint(player);
            backupEntry = encodeEntry(player, Reason.BEFORE_ADMIN_RESTORE, before.contents(), before.cursor(),
                before.heldItemSlot());
        } catch (IOException | RuntimeException failure) {
            activeRestores.remove(playerId);
            return CompletableFuture.failedFuture(failure);
        }

        Metadata backup = backupEntry.metadata();
        CompletableFuture<Boolean> outcome = new CompletableFuture<>();
        persistence.run(playerId, () -> store.save(backupEntry)).whenCompleteAsync((ignored, backupFailure) -> {
            if (backupFailure != null) {
                activeRestores.remove(playerId);
                outcome.completeExceptionally(unwrap(backupFailure));
                return;
            }
            if (!canRestore(player) || !before.matches(player)) {
                activeRestores.remove(playerId);
                outcome.complete(false);
                return;
            }
            PlayerDataCheckpoint.PendingSave pendingSave;
            try {
                InventoryCore.restore(player, replacement);
                pendingSave = PlayerDataCheckpoint.prepareSave(player, receiptKey, backup.id().toString());
            } catch (RuntimeException applyFailure) {
                rollbackRestore(player, playerId, before, backup, applyFailure, outcome);
                return;
            }
            PlayerDataCheckpoint.confirmAsync(pendingSave, persistence).whenCompleteAsync((confirmed, saveFailure) -> {
                if (saveFailure != null) {
                    rollbackRestore(player, playerId, before, backup, unwrap(saveFailure), outcome);
                    return;
                }
                activeRestores.remove(playerId);
                logger.info(() -> "Inventario de " + player.getName() + " restaurado por " + actor
                    + " desde " + snapshot.metadata().id() + ". Respaldo previo: " + backup.id());
                outcome.complete(true);
            }, mainThread);
        }, mainThread);
        return outcome;
    }

    private void rollbackRestore(Player player, UUID playerId, InventoryCore.Checkpoint before, Metadata backup,
                                 Throwable failure, CompletableFuture<Boolean> outcome) {
        if (!player.isOnline()) {
            activeRestores.remove(playerId);
            outcome.completeExceptionally(new IOException("Falló la restauración. Respaldo previo: " + backup.id(), failure));
            return;
        }
        try {
            InventoryCore.restore(player, before);
        } catch (RuntimeException rollbackFailure) {
            failure.addSuppressed(rollbackFailure);
            activeRestores.remove(playerId);
            outcome.completeExceptionally(new IOException("Falló la restauración. Respaldo previo: " + backup.id(), failure));
            return;
        }
        PlayerDataCheckpoint.saveAsync(player, receiptKey, "rollback-" + backup.id(), persistence)
            .whenCompleteAsync((ignored, rollbackFailure) -> {
                if (rollbackFailure != null) {
                    failure.addSuppressed(unwrap(rollbackFailure));
                }
                activeRestores.remove(playerId);
                outcome.completeExceptionally(
                    new IOException("Falló la restauración. Respaldo previo: " + backup.id(), failure));
            }, mainThread);
    }

    private boolean canRestore(Player player) {
        return player.isOnline() && !player.isDead() && inventoryAvailable.test(player);
    }

    private ItemStack[] fit(ItemStack[] contents, int size) throws IOException {
        for (int slot = size; slot < contents.length; slot++) {
            if (present(contents[slot])) {
                throw new IOException("La captura contiene objetos en ranuras que este servidor no admite.");
            }
        }
        return Arrays.copyOf(contents, size);
    }

    private Entry encodeEntry(Player player, Reason reason, ItemStack[] contents, ItemStack cursor, int heldSlot)
        throws IOException {
        if (contents.length == 0 || contents.length > MAX_SLOTS || heldSlot < 0 || heldSlot > 8) {
            throw new IOException("Formato de inventario inválido.");
        }
        Metadata metadata = new Metadata(UUID.randomUUID(), player.getUniqueId(), player.getName(),
            clock.instant(), reason);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeByte(PAYLOAD_VERSION);
            output.writeByte(heldSlot);
            output.writeShort(contents.length);
            for (ItemStack stack : contents) {
                writeItem(output, stack);
            }
            writeItem(output, cursor);
        }
        return new Entry(metadata, bytes.toByteArray());
    }

    private Snapshot decode(Entry entry) throws IOException {
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(entry.contents()))) {
            int version = input.readUnsignedByte();
            int heldSlot = input.readUnsignedByte();
            int slots = input.readUnsignedShort();
            if (version != PAYLOAD_VERSION || heldSlot > 8 || slots == 0 || slots > MAX_SLOTS) {
                throw new IOException("Formato de inventario inválido.");
            }
            ItemStack[] contents = new ItemStack[slots];
            for (int slot = 0; slot < slots; slot++) {
                contents[slot] = readItem(input);
            }
            ItemStack cursor = readItem(input);
            if (input.read() != -1) {
                throw new IOException("La captura contiene datos extra.");
            }
            return new Snapshot(entry.metadata(), contents, cursor, heldSlot);
        } catch (RuntimeException failure) {
            throw new IOException("No se pudieron leer los objetos de la captura.", failure);
        }
    }

    private void writeItem(DataOutputStream output, ItemStack stack) throws IOException {
        if (!present(stack)) {
            output.writeInt(0);
            return;
        }
        byte[] item = stack.serializeAsBytes();
        output.writeInt(item.length);
        output.write(item);
    }

    private static ItemStack readItem(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > input.available()) {
            throw new IOException("Tamaño de objeto inválido.");
        }
        return length == 0 ? null : ItemStack.deserializeBytes(input.readNBytes(length));
    }

    private static boolean present(ItemStack stack) {
        return stack != null && stack.getAmount() > 0 && !stack.getType().isAir();
    }

    private static <T> T awaitIo(CompletableFuture<T> future) throws IOException {
        try {
            return future.join();
        } catch (CompletionException failure) {
            Throwable cause = unwrap(failure);
            if (cause instanceof IOException io) {
                throw io;
            }
            if (cause instanceof UncheckedIOException unchecked && unchecked.getCause() != null) {
                throw unchecked.getCause();
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IOException(cause);
        }
    }

    private static Throwable unwrap(Throwable throwable) {
        Throwable current = throwable;
        while ((current instanceof CompletionException || current instanceof UncheckedIOException)
            && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    record Snapshot(Metadata metadata, ItemStack[] contents, ItemStack cursor, int heldSlot) {
    }
}
