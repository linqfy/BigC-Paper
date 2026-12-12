package dev.linqfy.bigCasares.modules.netheritequest;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import dev.linqfy.bigCasares.modules.netheritequest.NetheriteQuestBook.Activation;
import dev.linqfy.bigCasares.modules.netheritequest.NetheriteQuestBook.ActiveQuest;
import dev.linqfy.bigCasares.modules.netheritequest.NetheriteQuestBook.PendingSoul;
import dev.linqfy.bigCasares.modules.netheritequest.NetheriteQuestBook.PlayerView;
import dev.linqfy.bigCasares.modules.netheritequest.NetheriteQuestBook.Progress;
import dev.linqfy.bigCasares.modules.netheritequest.NetheriteQuestBook.ProgressStatus;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Applies the quest rules to live players: inventories, XP levels, rewards and messages. */
final class NetheriteQuestRuntime {

    /** Blocks between walking progress notices. */
    private static final int WALK_NOTICE_BLOCKS = 500;

    private final Server server;
    private final Logger logger;
    private final NetheriteQuestBook book;
    private final NetheriteQuestStore store;
    private final BossSoulItem souls;
    private final LongSupplier clock;
    private final NamespacedKey armorReceiptKey;
    private final NamespacedKey activationReceiptKey;
    private final NamespacedKey soulReceiptKey;
    private final AsyncPersistence persistence;
    private final Executor mainThread;
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();
    private final InventoryCustody custody;
    private final Set<UUID> deferredForCustody = new LinkedHashSet<>();
    private boolean dirty;
    private boolean paused;
    private boolean closed;

    NetheriteQuestRuntime(Server server, Logger logger, NetheriteQuestBook book, NetheriteQuestStore store,
                          BossSoulItem souls, LongSupplier clock) {
        this(server, logger, book, store, souls, clock, null, null, null);
    }

    NetheriteQuestRuntime(Server server, Logger logger, NetheriteQuestBook book, NetheriteQuestStore store,
                          BossSoulItem souls, LongSupplier clock, NamespacedKey armorReceiptKey,
                          NamespacedKey activationReceiptKey, NamespacedKey soulReceiptKey) {
        this(server, logger, book, store, souls, clock, armorReceiptKey, activationReceiptKey, soulReceiptKey,
            AsyncPersistence.direct(), Runnable::run);
    }

    NetheriteQuestRuntime(Server server, Logger logger, NetheriteQuestBook book, NetheriteQuestStore store,
                          BossSoulItem souls, LongSupplier clock, NamespacedKey armorReceiptKey,
                          NamespacedKey activationReceiptKey, NamespacedKey soulReceiptKey,
                          AsyncPersistence persistence, Executor mainThread) {
        this.server = server;
        this.logger = logger;
        this.book = book;
        this.store = store;
        this.souls = souls;
        this.clock = clock;
        this.armorReceiptKey = armorReceiptKey;
        this.activationReceiptKey = activationReceiptKey;
        this.soulReceiptKey = soulReceiptKey;
        this.persistence = persistence;
        this.mainThread = mainThread;
        this.custody = playerId -> book.hasInventoryReceipt(playerId) || inFlight.contains(playerId);
    }

    NetheriteQuestBook book() {
        return book;
    }

    BossSoulItem souls() {
        return souls;
    }

    // ---------------------------------------------------------------- activation

    void activate(Player player, ArmorQuestPiece piece) {
        if (paused || closed) return;
        UUID playerId = player.getUniqueId();
        if (ownedElsewhere(playerId)) {
            player.sendMessage("§cTu inventario está ocupado; intentá activar la misión más tarde.");
            return;
        }
        if (inFlight.contains(playerId)) {
            player.sendMessage("§eTenés una operación de netherita en curso. Esperá un momento.");
            return;
        }
        if (book.activationPending(playerId)) {
            recoverActivation(player);
            if (paused || book.activationPending(playerId)) {
                player.sendMessage("§cTu activación anterior requiere revisión. Contactá a un administrador.");
                return;
            }
        }
        List<String> held = heldSoulBosses(player);
        int levelBefore = player.getLevel();
        Activation activation = book.activate(playerId, piece, held, levelBefore, clock.getAsLong());
        switch (activation.status()) {
            case PENDING_REVIEW -> player.sendMessage("§cTu activación anterior requiere revisión.");
            case ALREADY_ACTIVE -> player.sendMessage("§cYa tenés activa la misión del " + piece.displayName() + ".");
            case NO_SOUL -> player.sendMessage("§cNecesitás un §5Alma de Boss §cpara activar esta misión. "
                + "Se consigue quedando en el top 3 de daño de un boss.");
            case SOUL_ALREADY_USED -> player.sendMessage("§cTus almas son de bosses que ya usaste para otra pieza. "
                + "Cada pieza necesita el alma de un boss distinto.");
            case NOT_ENOUGH_LEVELS -> player.sendMessage("§cActivar esta misión cuesta §e" + activation.cost()
                + " niveles§c y tenés §e" + player.getLevel() + "§c.");
            case STARTED -> {
                if (!inFlight.add(playerId)) {
                    player.sendMessage("§eTenés una operación de netherita en curso. Esperá un momento.");
                    return;
                }
                try {
                    book.beginActivationReceipt(playerId, piece, activation.soulBoss(), activation.cost(),
                        inventorySnapshot(player), levelBefore, player.getExp(), player.getTotalExperience());
                } catch (RuntimeException failure) {
                    inFlight.remove(playerId);
                    if (!book.activationPending(playerId)) book.cancelActivation(playerId, piece);
                    paused = true;
                    logger.log(Level.SEVERE, "[Netherita] No se pudo preparar la activación de " + playerId, failure);
                    player.sendMessage("§cLa activación quedó pausada. Contactá a un administrador.");
                    return;
                }
                var receipt = book.activationReceipt(playerId).orElseThrow();
                saveCheckedAsync().whenCompleteAsync((saved, saveErr) -> {
                    if (saveErr != null || !Boolean.TRUE.equals(saved)) {
                        inFlight.remove(playerId);
                        if (player.isOnline()) {
                            player.sendMessage("§cNo se pudo guardar la activación. Contactá a un administrador.");
                        }
                        return;
                    }
                    if (closed || !player.isOnline() || ownedElsewhere(playerId)) {
                        book.cancelUnpaidActivation(playerId, receipt.receiptId());
                        saveCheckedAsync().whenComplete((ignored, err) -> mainThread.execute(() -> inFlight.remove(playerId)));
                        return;
                    }
                    PlayerDataCheckpoint.PendingSave pendingCheckpoint;
                    try {
                        if (!removeOneSoul(player, activation.soulBoss())) {
                            book.cancelUnpaidActivation(playerId, receipt.receiptId());
                            saveCheckedAsync().whenComplete((ignored, err) -> mainThread.execute(() -> inFlight.remove(playerId)));
                            player.sendMessage("§cNo se encontró el alma. Probá de nuevo.");
                            return;
                        }
                        if (activation.cost() > 0) player.giveExpLevels(-activation.cost());
                        book.recordActivationOutcome(playerId, inventorySnapshot(player), player.getLevel(), player.getExp(),
                            player.getTotalExperience());
                        pendingCheckpoint = PlayerDataCheckpoint.prepareSave(player, activationReceiptKey, receipt.receiptId());
                    } catch (RuntimeException failure) {
                        inFlight.remove(playerId);
                        logger.log(Level.SEVERE, "[Netherita] La activación requiere revisión para " + playerId, failure);
                        player.sendMessage("§cLa activación quedó pendiente de revisión. Contactá a un administrador.");
                        return;
                    }
                    CompletableFuture.allOf(
                        saveCheckedAsync().thenCompose(ok -> {
                            if (!Boolean.TRUE.equals(ok)) {
                                return CompletableFuture.failedFuture(new IllegalStateException("Quest store save failed"));
                            }
                            return PlayerDataCheckpoint.confirmAsync(pendingCheckpoint, persistence);
                        })
                    ).whenCompleteAsync((ignored, outcomeErr) -> {
                        if (outcomeErr != null) {
                            inFlight.remove(playerId);
                            logger.log(Level.SEVERE, "[Netherita] La activación requiere revisión para " + playerId, outcomeErr);
                            if (player.isOnline()) {
                                player.sendMessage("§cLa activación quedó pendiente de revisión. Contactá a un administrador.");
                            }
                            return;
                        }
                        if (!book.finishActivation(playerId, receipt.receiptId())) {
                            inFlight.remove(playerId);
                            logger.log(Level.SEVERE, "[Netherita] Activation receipt changed for " + playerId);
                            return;
                        }
                        saveCheckedAsync().whenCompleteAsync((done, finalErr) -> {
                            inFlight.remove(playerId);
                            if (finalErr != null || !Boolean.TRUE.equals(done)) {
                                logger.log(Level.SEVERE, "[Netherita] No se pudo finalizar la activación de " + playerId, finalErr);
                                return;
                            }
                            if (player.isOnline()) {
                                player.playSound(player.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.0f, 0.8f);
                                player.sendMessage("§6§lMisión activada: §e" + piece.displayName());
                                player.sendMessage("§7Objetivo: §f" + objective(piece) + "§7. Tenés §f"
                                    + book.settings().durationHours() + " horas§7.");
                                player.sendMessage("§7Costo: §e" + (activation.cost() == 0 ? "gratis" : activation.cost() + " niveles")
                                    + "§7. La próxima cuesta §e" + book.nextActivationCost(playerId) + " niveles§7.");
                            }
                        }, mainThread);
                    }, mainThread);
                }, mainThread);
            }
        }
    }

    // ---------------------------------------------------------------- progress

    void recordKill(Player killer, String entityKey) {
        if (paused) return;
        UUID playerId = killer.getUniqueId();
        for (ArmorQuestPiece piece : ArmorQuestPiece.values()) {
            if (paused) return;
            if (piece.killTarget().map(entityKey::equals).orElse(false)) {
                book.addProgress(playerId, piece, 1.0, clock.getAsLong())
                    .ifPresent(progress -> announce(killer, progress, true));
            }
        }
    }

    boolean walking(UUID playerId) {
        return !paused && book.hasActive(playerId, ArmorQuestPiece.BOOTS);
    }

    void recordWalk(Player player, double blocks) {
        if (paused) return;
        book.addProgress(player.getUniqueId(), ArmorQuestPiece.BOOTS, blocks, clock.getAsLong())
            .ifPresent(progress -> announce(player, progress,
                (int) (progress.current() / WALK_NOTICE_BLOCKS) > (int) (progress.previous() / WALK_NOTICE_BLOCKS)));
    }

    private void announce(Player player, Progress progress, boolean notice) {
        dirty = true;
        ArmorQuestPiece piece = progress.piece();
        switch (progress.status()) {
            case EXPIRED -> player.sendMessage("§cSe venció el tiempo de la misión del " + piece.displayName() + ".");
            case COMPLETED -> complete(player, piece);
            case ADVANCED -> {
                if (notice) {
                    player.sendActionBar("§6" + piece.displayName() + ": §e" + (long) progress.current()
                        + "§7/§e" + progress.target() + " §7" + piece.objectiveName());
                }
            }
        }
    }

    private void complete(Player player, ArmorQuestPiece piece) {
        saveCheckedAsync().whenCompleteAsync((saved, error) -> {
            if (error != null || !Boolean.TRUE.equals(saved)) {
                if (player.isOnline()) {
                    player.sendMessage("§cLa recompensa quedó pendiente de revisión por un error de guardado.");
                }
                return;
            }
            deliverArmor(player);
            if (player.isOnline()) {
                player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
                player.sendMessage("§6§l¡Misión completada! §eRecompensa: " + piece.displayName() + "§e.");
                server.broadcastMessage("§6" + player.getName() + " §7consiguió el §e" + piece.displayName() + "§7.");
            }
        }, mainThread);
    }

    void expireQuests() {
        if (paused || closed) return;
        long now = clock.getAsLong();
        for (NetheriteQuestBook.Expired expired : book.expireAll(now)) {
            notifyExpired(expired.playerId(), expired.piece());
        }
    }

    private void notifyExpired(UUID playerId, ArmorQuestPiece piece) {
        dirty = true;
        Player player = server.getPlayer(playerId);
        if (player != null) {
            player.sendMessage("§cSe venció el tiempo de la misión del " + piece.displayName() + ".");
        }
    }

    // ---------------------------------------------------------------- souls

    /** Gives one soul of {@code bossId} to each of the top damage dealers, or keeps it until they log in. */
    void awardBossSouls(String bossId, String bossName, List<UUID> topDamagers) {
        if (paused || closed) return;
        Set<UUID> winners = new LinkedHashSet<>(topDamagers);
        int placement = 0;
        for (UUID playerId : winners) {
            if (++placement > 3) {
                break;
            }
            book.addPendingSoul(playerId, bossId, bossName, 1);
            dirty = true;
        }
        saveCheckedAsync().whenCompleteAsync((saved, error) -> {
            if (error != null || !Boolean.TRUE.equals(saved) || closed) {
                return;
            }
            winners.stream().limit(3).forEach(playerId -> {
                Player player = server.getPlayer(playerId);
                if (player != null && player.isOnline()) {
                    deliverSouls(player);
                }
            });
        }, mainThread);
    }

    void deliverPending(Player player) {
        if (paused || closed) return;
        if (deferIfOwned(player.getUniqueId())) return;
        recoverActivation(player, () -> {
            if (paused || closed || !player.isOnline()) return;
            deliverArmor(player, () -> {
                if (!paused && !closed && player.isOnline()) {
                    deliverSouls(player);
                }
            });
        });
    }

    void claimRewards(Player player) {
        if (deferIfOwned(player.getUniqueId())) {
            player.sendMessage("§eTus recompensas siguen pendientes hasta que se libere tu inventario.");
            return;
        }
        recoverActivation(player, () -> {
            if (paused || closed || !player.isOnline()) return;
            deliverArmor(player, () -> {
                if (!paused && !closed && player.isOnline()) {
                    deliverSouls(player);
                }
            });
        });
    }

    private void deliverSouls(Player player) {
        if (paused || closed || soulReceiptKey == null) return;
        UUID id = player.getUniqueId();
        if (deferIfOwned(id) || !inFlight.add(id)) return;
        var existing = book.soulDelivery(id);
        if (existing.isPresent()) {
            var receipt = existing.get();
            if (receipt.inventoryAfter() == null) {
                inFlight.remove(id);
                player.sendMessage("§cTu entrega de alma requiere revisión. Contactá a un administrador.");
                return;
            }
            PlayerDataCheckpoint.containsAsync(player, soulReceiptKey, receipt.receiptId(), persistence)
                .thenCompose(present -> {
                    if (!Boolean.TRUE.equals(present)) {
                        return CompletableFuture.failedFuture(new IllegalStateException("Soul receipt not confirmed"));
                    }
                    return PlayerDataCheckpoint.confirmAsync(player, soulReceiptKey, receipt.receiptId(), persistence);
                })
                .thenCompose(ignored -> {
                    CompletableFuture<Boolean> resolved = new CompletableFuture<>();
                    mainThread.execute(() -> {
                        if (closed) {
                            resolved.complete(false);
                            return;
                        }
                        book.resolveSoulDelivery(id, receipt.receiptId(), true);
                        saveCheckedAsync().whenComplete((ok, err) -> {
                            if (err != null) resolved.completeExceptionally(err);
                            else resolved.complete(Boolean.TRUE.equals(ok));
                        });
                    });
                    return resolved;
                })
                .whenCompleteAsync((ok, error) -> {
                    inFlight.remove(id);
                    if (error != null) {
                        logger.log(Level.SEVERE, "[Netherita] No se pudo verificar la entrega de alma de " + id, error);
                        if (player.isOnline()) {
                            player.sendMessage("§cTu entrega de alma requiere revisión.");
                        }
                        return;
                    }
                    if (Boolean.TRUE.equals(ok) && player.isOnline() && !closed && !paused) {
                        deliverNextSoul(player);
                    }
                }, mainThread);
            return;
        }
        inFlight.remove(id);
        deliverNextSoul(player);
    }

    private void deliverNextSoul(Player player) {
        if (paused || closed || soulReceiptKey == null || !player.isOnline()) return;
        UUID id = player.getUniqueId();
        if (deferIfOwned(id) || book.soulDelivery(id).isPresent()) return;
        Map.Entry<String, PendingSoul> nextEntry = null;
        for (Map.Entry<String, PendingSoul> entry : book.view(id).pendingSouls().entrySet()) {
            if (entry.getValue().amount() > 0) {
                nextEntry = entry;
                break;
            }
        }
        if (nextEntry == null) return;
        if (InventoryCore.firstEmpty(player) < 0) {
            player.sendMessage("§eTu inventario está lleno. Usá /netherita reclamar cuando tengas espacio.");
            return;
        }
        if (!inFlight.add(id)) return;
        String bossKey = nextEntry.getKey();
        String bossName = nextEntry.getValue().bossName();
        int amount = Math.min(64, nextEntry.getValue().amount());
        ItemStack reward = souls.create(bossKey, bossName, amount);
        String receipt;
        try {
            receipt = book.beginSoulDelivery(id, bossKey, amount, inventorySnapshot(player)).orElseThrow();
        } catch (RuntimeException failure) {
            inFlight.remove(id);
            logger.log(Level.SEVERE, "[Netherita] La entrega de alma requiere revisión para " + id, failure);
            return;
        }
        saveCheckedAsync().whenCompleteAsync((saved, saveErr) -> {
            if (saveErr != null || !Boolean.TRUE.equals(saved)) {
                inFlight.remove(id);
                return;
            }
            if (closed || !player.isOnline() || deferIfOwned(id)) {
                book.resolveSoulDelivery(id, receipt, false);
                saveCheckedAsync().whenComplete((ignored, err) -> mainThread.execute(() -> inFlight.remove(id)));
                return;
            }
            if (InventoryCore.firstEmpty(player) < 0) {
                book.resolveSoulDelivery(id, receipt, false);
                saveCheckedAsync().whenCompleteAsync((ignored, err) -> {
                    inFlight.remove(id);
                    if (player.isOnline()) {
                        player.sendMessage("§eTu inventario está lleno. Usá /netherita reclamar cuando tengas espacio.");
                    }
                }, mainThread);
                return;
            }
            PlayerDataCheckpoint.PendingSave pendingCheckpoint;
            try {
                if (!InventoryCore.addItem(player, reward).isEmpty()) {
                    throw new IllegalStateException("Soul delivery did not fit");
                }
                book.recordSoulOutcome(id, inventorySnapshot(player));
                pendingCheckpoint = PlayerDataCheckpoint.prepareSave(player, soulReceiptKey, receipt);
            } catch (RuntimeException failure) {
                inFlight.remove(id);
                logger.log(Level.SEVERE, "[Netherita] La entrega de alma requiere revisión para " + id, failure);
                if (player.isOnline()) {
                    player.sendMessage("§cTu entrega de alma requiere revisión. Contactá a un administrador.");
                }
                return;
            }
            saveCheckedAsync().thenCompose(ok -> {
                if (!Boolean.TRUE.equals(ok)) {
                    return CompletableFuture.failedFuture(new IllegalStateException("Quest store save failed"));
                }
                return PlayerDataCheckpoint.confirmAsync(pendingCheckpoint, persistence);
            }).thenCompose(ignored -> {
                CompletableFuture<Boolean> finished = new CompletableFuture<>();
                mainThread.execute(() -> {
                    if (closed) {
                        finished.complete(false);
                        return;
                    }
                    book.resolveSoulDelivery(id, receipt, true);
                    saveCheckedAsync().whenComplete((done, err) -> {
                        if (err != null) finished.completeExceptionally(err);
                        else finished.complete(Boolean.TRUE.equals(done));
                    });
                });
                return finished;
            }).whenCompleteAsync((done, outcomeErr) -> {
                inFlight.remove(id);
                if (outcomeErr != null) {
                    logger.log(Level.SEVERE, "[Netherita] La entrega de alma requiere revisión para " + id, outcomeErr);
                    if (player.isOnline()) {
                        player.sendMessage("§cTu entrega de alma requiere revisión. Contactá a un administrador.");
                    }
                    return;
                }
                if (Boolean.TRUE.equals(done) && player.isOnline()) {
                    player.sendMessage("§5Recibiste §l" + amount + "x Alma de " + bossName + "§5.");
                    deliverNextSoul(player);
                }
            }, mainThread);
        }, mainThread);
    }

    private void recoverActivation(Player player) {
        recoverActivation(player, null);
    }

    private void recoverActivation(Player player, Runnable next) {
        UUID id = player.getUniqueId();
        if (deferIfOwned(id)) return;
        var pendingOpt = book.activationReceipt(id);
        if (pendingOpt.isEmpty()) {
            if (next != null) next.run();
            return;
        }
        var receipt = pendingOpt.get();
        if (receipt.inventoryAfter() == null || activationReceiptKey == null) {
            player.sendMessage("§cTu activación requiere revisión. Contactá a un administrador.");
            return;
        }
        if (!inFlight.add(id)) return;
        PlayerDataCheckpoint.containsAsync(player, activationReceiptKey, receipt.receiptId(), persistence)
            .thenCompose(present -> {
                if (!Boolean.TRUE.equals(present)) {
                    return CompletableFuture.completedFuture(false);
                }
                return PlayerDataCheckpoint.confirmAsync(player, activationReceiptKey, receipt.receiptId(), persistence)
                    .thenApply(ignored -> true);
            })
            .whenCompleteAsync((confirmed, error) -> {
                if (error != null) {
                    inFlight.remove(id);
                    logger.log(Level.SEVERE, "[Netherita] No se pudo verificar la activación de " + id, error);
                    if (player.isOnline()) {
                        player.sendMessage("§cTu activación requiere revisión. Contactá a un administrador.");
                    }
                    return;
                }
                if (!Boolean.TRUE.equals(confirmed) || closed) {
                    inFlight.remove(id);
                    if (!Boolean.TRUE.equals(confirmed) && player.isOnline()) {
                        player.sendMessage("§cTu activación requiere revisión. Contactá a un administrador.");
                    }
                    return;
                }
                if (!book.finishActivation(id, receipt.receiptId())) {
                    inFlight.remove(id);
                    logger.log(Level.SEVERE, "[Netherita] Activation receipt changed for " + id);
                    return;
                }
                saveCheckedAsync().whenCompleteAsync((saved, saveErr) -> {
                    inFlight.remove(id);
                    if (saveErr != null || !Boolean.TRUE.equals(saved)) {
                        return;
                    }
                    if (player.isOnline()) {
                        player.sendMessage("§aSe confirmó tu activación pendiente de netherita.");
                        if (next != null) next.run();
                    }
                }, mainThread);
            }, mainThread);
    }

    private static String inventorySnapshot(Player player) {
        ItemStack[] items = InventoryCore.snapshot(player);
        for (int slot = 0; slot < items.length; slot++) {
            if (items[slot] == null) items[slot] = ItemStack.empty();
        }
        return Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(items));
    }

    void deliverArmor(Player player) {
        deliverArmor(player, null);
    }

    private void deliverArmor(Player player, Runnable next) {
        if (paused || closed || armorReceiptKey == null) return;
        UUID id = player.getUniqueId();
        if (deferIfOwned(id) || !inFlight.add(id)) return;
        var existing = book.armorDelivery(id);
        if (existing.isPresent()) {
            var receipt = existing.get();
            if (receipt.inventoryAfter() == null) {
                inFlight.remove(id);
                player.sendMessage("§cTu recompensa de netherita está pendiente de revisión. Contactá a un administrador.");
                return;
            }
            PlayerDataCheckpoint.containsAsync(player, armorReceiptKey, receipt.receiptId(), persistence)
                .thenCompose(present -> {
                    if (!Boolean.TRUE.equals(present)) {
                        return CompletableFuture.failedFuture(new IllegalStateException("Armor receipt not confirmed"));
                    }
                    return PlayerDataCheckpoint.confirmAsync(player, armorReceiptKey, receipt.receiptId(), persistence);
                })
                .thenCompose(ignored -> {
                    CompletableFuture<Boolean> finished = new CompletableFuture<>();
                    mainThread.execute(() -> {
                        if (closed) {
                            finished.complete(false);
                            return;
                        }
                        book.finishArmorDelivery(id, receipt.receiptId());
                        saveCheckedAsync().whenComplete((done, err) -> {
                            if (err != null) finished.completeExceptionally(err);
                            else finished.complete(Boolean.TRUE.equals(done));
                        });
                    });
                    return finished;
                })
                .whenCompleteAsync((done, error) -> {
                    inFlight.remove(id);
                    if (error != null) {
                        logger.log(Level.SEVERE, "[Netherita] No se pudo verificar el recibo de armadura de " + id, error);
                        if (player.isOnline()) {
                            player.sendMessage("§cTu recompensa de netherita está pendiente de revisión.");
                        }
                        return;
                    }
                    if (Boolean.TRUE.equals(done) && player.isOnline() && !closed && !paused) {
                        deliverNextArmor(player, next);
                    }
                }, mainThread);
            return;
        }
        inFlight.remove(id);
        deliverNextArmor(player, next);
    }

    private void deliverNextArmor(Player player, Runnable next) {
        if (paused || closed || armorReceiptKey == null || !player.isOnline()) return;
        UUID id = player.getUniqueId();
        if (deferIfOwned(id) || book.armorDelivery(id).isPresent()) return;
        ArmorQuestPiece pieceToDeliver = null;
        for (ArmorQuestPiece piece : ArmorQuestPiece.values()) {
            if (book.pendingArmor(id).getOrDefault(piece, 0) > 0) {
                pieceToDeliver = piece;
                break;
            }
        }
        if (pieceToDeliver == null) {
            if (next != null) next.run();
            return;
        }
        if (InventoryCore.firstEmpty(player) < 0) {
            player.sendMessage("§eTu inventario está lleno. Usá /netherita reclamar cuando tengas espacio.");
            if (next != null) next.run();
            return;
        }
        if (!inFlight.add(id)) return;
        ArmorQuestPiece selectedPiece = pieceToDeliver;
        ItemStack reward = armor(selectedPiece, player.getUniqueId(), player.getName());
        NetheriteQuestBook.ArmorDelivery receipt;
        try {
            receipt = book.beginArmorDelivery(id, selectedPiece, inventorySnapshot(player)).orElseThrow();
        } catch (RuntimeException failure) {
            inFlight.remove(id);
            logger.log(Level.SEVERE, "[Netherita] La entrega de armadura requiere revisión para " + id, failure);
            return;
        }
        saveCheckedAsync().whenCompleteAsync((saved, saveErr) -> {
            if (saveErr != null || !Boolean.TRUE.equals(saved)) {
                inFlight.remove(id);
                return;
            }
            if (closed || !player.isOnline() || deferIfOwned(id)) {
                book.resolveArmorDelivery(id, receipt.receiptId(), false);
                saveCheckedAsync().whenComplete((ignored, err) -> mainThread.execute(() -> inFlight.remove(id)));
                return;
            }
            if (InventoryCore.firstEmpty(player) < 0) {
                book.resolveArmorDelivery(id, receipt.receiptId(), false);
                saveCheckedAsync().whenCompleteAsync((ignored, err) -> {
                    inFlight.remove(id);
                    if (player.isOnline()) {
                        player.sendMessage("§eTu inventario está lleno. Usá /netherita reclamar cuando tengas espacio.");
                    }
                    if (next != null && player.isOnline()) next.run();
                }, mainThread);
                return;
            }
            PlayerDataCheckpoint.PendingSave pendingCheckpoint;
            try {
                if (!InventoryCore.addItem(player, reward).isEmpty()) {
                    throw new IllegalStateException("Armor delivery did not fit");
                }
                book.recordArmorOutcome(id, inventorySnapshot(player));
                pendingCheckpoint = PlayerDataCheckpoint.prepareSave(player, armorReceiptKey, receipt.receiptId());
            } catch (RuntimeException failure) {
                inFlight.remove(id);
                logger.log(Level.SEVERE, "[Netherita] La entrega de armadura requiere revisión para " + id, failure);
                if (player.isOnline()) {
                    player.sendMessage("§cTu recompensa de netherita está pendiente de revisión. Contactá a un administrador.");
                }
                return;
            }
            saveCheckedAsync().thenCompose(ok -> {
                if (!Boolean.TRUE.equals(ok)) {
                    return CompletableFuture.failedFuture(new IllegalStateException("Quest store save failed"));
                }
                return PlayerDataCheckpoint.confirmAsync(pendingCheckpoint, persistence);
            }).thenCompose(ignored -> {
                CompletableFuture<Boolean> finished = new CompletableFuture<>();
                mainThread.execute(() -> {
                    if (closed) {
                        finished.complete(false);
                        return;
                    }
                    book.finishArmorDelivery(id, receipt.receiptId());
                    saveCheckedAsync().whenComplete((done, err) -> {
                        if (err != null) finished.completeExceptionally(err);
                        else finished.complete(Boolean.TRUE.equals(done));
                    });
                });
                return finished;
            }).whenCompleteAsync((done, outcomeErr) -> {
                inFlight.remove(id);
                if (outcomeErr != null) {
                    logger.log(Level.SEVERE, "[Netherita] La entrega de armadura requiere revisión para " + id, outcomeErr);
                    if (player.isOnline()) {
                        player.sendMessage("§cTu recompensa de netherita está pendiente de revisión. Contactá a un administrador.");
                    }
                    return;
                }
                if (Boolean.TRUE.equals(done) && player.isOnline()) {
                    player.sendMessage("§aRecibiste: " + selectedPiece.displayName() + ".");
                    deliverNextArmor(player, next);
                }
            }, mainThread);
        }, mainThread);
    }

    List<String> heldSoulBosses(Player player) {
        List<String> held = new ArrayList<>();
        for (ItemStack stack : InventoryCore.storage(player)) {
            souls.bossOf(stack).filter(boss -> !held.contains(boss)).ifPresent(held::add);
        }
        return held;
    }

    private boolean removeOneSoul(Player player, String bossId) {
        ItemStack[] contents = InventoryCore.storage(player);
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack stack = contents[slot];
            if (souls.bossOf(stack).map(bossId::equals).orElse(false)) {
                if (stack.getAmount() <= 1) {
                    contents[slot] = null;
                } else {
                    stack.setAmount(stack.getAmount() - 1);
                }
                InventoryCore.setStorage(player, contents);
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- status

    List<String> status(UUID playerId) {
        long now = clock.getAsLong();
        book.expireFor(playerId, now).forEach(piece -> notifyExpired(playerId, piece));
        PlayerView view = book.view(playerId);
        List<String> lines = new ArrayList<>();
        lines.add("§6§lMisiones de Netherita");
        for (ArmorQuestPiece piece : ArmorQuestPiece.values()) {
            ActiveQuest active = view.active().get(piece);
            String line;
            if (active != null) {
                line = "§e" + piece.displayName() + "§7: §f" + (long) active.progress() + "/"
                    + book.settings().target(piece) + " " + piece.objectiveName() + " §7(quedan §f"
                    + duration(book.remainingMillis(active, now)) + "§7)";
            } else if (view.souls().containsKey(piece)) {
                line = "§a" + piece.displayName() + "§7: completada §8(alma: " + view.souls().get(piece) + ")";
            } else {
                line = "§7" + piece.displayName() + ": §f" + objective(piece);
            }
            lines.add(line);
        }
        lines.add("§7Próxima activación: §e" + book.nextActivationCost(playerId) + " niveles§7 + 1 Alma de Boss.");
        lines.add("§7Usá §f/netherita activar <casco|peto|pantalones|botas>§7.");
        return lines;
    }

    String objective(ArmorQuestPiece piece) {
        int target = book.settings().target(piece);
        return piece.killTarget().isPresent()
            ? "matar " + target + " " + piece.objectiveName()
            : "caminar " + target + " bloques";
    }

    private static String duration(long millis) {
        long minutes = millis / 60_000L;
        return String.format(Locale.ROOT, "%dh %02dm", minutes / 60L, minutes % 60L);
    }

    // ---------------------------------------------------------------- items

    static ItemStack armor(ArmorQuestPiece piece, UUID owner, String ownerName) {
        Material material = switch (piece) {
            case HELMET -> Material.NETHERITE_HELMET;
            case CHESTPLATE -> Material.NETHERITE_CHESTPLATE;
            case LEGGINGS -> Material.NETHERITE_LEGGINGS;
            case BOOTS -> Material.NETHERITE_BOOTS;
        };
        Enchantment enchantment = switch (piece) {
            case HELMET -> Enchantment.RESPIRATION;
            case CHESTPLATE -> Enchantment.BLAST_PROTECTION;
            case LEGGINGS -> Enchantment.SWIFT_SNEAK;
            case BOOTS -> Enchantment.UNBREAKING;
        };
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.addEnchant(enchantment, piece.enchantmentLevel(), true);
        stack.setItemMeta(meta);
        return SoulboundArmor.bind(stack, "§5" + piece.cursedName(), owner, ownerName);
    }

    boolean queueAdminSoul(Player player, String bossId, int amount) {
        if (paused) return false;
        book.addPendingSoul(player.getUniqueId(), bossId, bossId, amount);
        dirty = true;
        if (!saveChecked()) return false;
        deliverSouls(player);
        return true;
    }

    InventoryCustody custodyProvider() { return custody; }

    private boolean ownedElsewhere(UUID playerId) {
        return InventoryCore.ownedByOther(server, playerId, custody);
    }

    private boolean deferIfOwned(UUID playerId) {
        if (!ownedElsewhere(playerId)) return false;
        deferredForCustody.add(playerId);
        return true;
    }

    void retryDeferred() {
        if (paused) return;
        for (UUID playerId : List.copyOf(deferredForCustody)) {
            Player player = server.getPlayer(playerId);
            if (player == null || !player.isOnline()) {
                deferredForCustody.remove(playerId);
            } else if (!ownedElsewhere(playerId)) {
                deferredForCustody.remove(playerId);
                deliverPending(player);
            }
        }
    }

    // ---------------------------------------------------------------- storage

    void saveIfDirty() {
        if (dirty && !paused && !closed) {
            saveCheckedAsync();
        }
    }

    void save() {
        if (paused) return;
        saveChecked();
    }

    void shutdown() {
        closed = true;
        persistence.drain(Duration.ofSeconds(10));
        inFlight.clear();
        if (!paused) {
            saveChecked();
        }
    }

    private CompletableFuture<Boolean> saveCheckedAsync() {
        return store.saveAsync(book, persistence).handleAsync((ignored, failure) -> {
            if (failure != null) {
                paused = true;
                logger.log(Level.SEVERE, "[Netherita] No se pudieron guardar las misiones.", failure);
                return false;
            }
            dirty = false;
            return true;
        }, mainThread);
    }

    private boolean saveChecked() {
        try {
            store.save(book);
            dirty = false;
            return true;
        } catch (IOException | RuntimeException failure) {
            paused = true;
            logger.log(Level.SEVERE, "[Netherita] No se pudieron guardar las misiones.", failure);
            return false;
        }
    }

    boolean paused() { return paused; }

    boolean resolveReceipt(UUID playerId, String receipt, String kind, boolean confirmed) {
        if (paused || closed || ownedElsewhere(playerId)) return false;
        boolean resolved = switch (kind) {
            case "activacion" -> book.resolveActivation(playerId, receipt, confirmed);
            case "armadura" -> book.resolveArmorDelivery(playerId, receipt, confirmed);
            case "alma" -> book.resolveSoulDelivery(playerId, receipt, confirmed);
            default -> false;
        };
        return resolved && saveChecked();
    }

    void markDirty() {
        dirty = true;
    }
}
