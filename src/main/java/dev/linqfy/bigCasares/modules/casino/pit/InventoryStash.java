package dev.linqfy.bigCasares.modules.casino.pit;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryCustody;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import dev.linqfy.bigCasares.modules.casino.CasinoFiles;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Keeps a fighter's inventory on disk while they use the house's wooden sword. The file is durably written
 * before the inventory is cleared and deleted only after {@link PlayerDataCheckpoint} confirms the restored
 * player file, so crashes return everything without duplication.
 */
public final class InventoryStash implements InventoryCustody {

    private static final NamespacedKey RESTORED_REVISION = new NamespacedKey("bigcasares", "casino_pit_restored");
    private static final NamespacedKey RESTORE_CHECKPOINT = new NamespacedKey("bigcasares", "casino_pit_checkpoint");

    private final File folder;
    private final Logger logger;
    private final AsyncPersistence persistence;
    private final Executor mainThread;
    private final Set<UUID> activeFighters = ConcurrentHashMap.newKeySet();
    private final Set<UUID> preparingFighters = ConcurrentHashMap.newKeySet();
    private final Set<UUID> restoringFighters = ConcurrentHashMap.newKeySet();
    private final Map<UUID, StashHeader> knownStashes = new ConcurrentHashMap<>();

    public InventoryStash(File folder, Logger logger) {
        this(folder, logger, AsyncPersistence.direct(), Runnable::run);
    }

    public InventoryStash(File folder, Logger logger, AsyncPersistence persistence, Executor mainThread) {
        this.folder = folder;
        this.logger = logger;
        this.persistence = persistence;
        this.mainThread = mainThread;
        preload();
    }

    private void preload() {
        File[] files = folder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (!file.isFile()) {
                continue;
            }
            String raw = file.getName().substring(0, file.getName().length() - 4);
            UUID id;
            try {
                id = UUID.fromString(raw);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            YamlConfiguration yaml = new YamlConfiguration();
            try {
                yaml.load(file);
                knownStashes.put(id, new StashHeader(yaml.getString("revision"), yaml.getBoolean("recovery-pending", false)));
            } catch (IOException | InvalidConfigurationException failure) {
                logger.log(Level.SEVERE, "[Casino] Could not inspect fight pit stash for " + id + "; held for review", failure);
                knownStashes.put(id, new StashHeader(null, true));
            }
        }
    }

    public boolean has(UUID player) {
        return knownStashes.containsKey(player);
    }

    @Override
    public boolean ownsInventory(UUID playerId) {
        return activeFighters.contains(playerId)
            || preparingFighters.contains(playerId)
            || restoringFighters.contains(playerId);
    }

    public void releaseCustody(UUID playerId) {
        activeFighters.remove(playerId);
        preparingFighters.remove(playerId);
        restoringFighters.remove(playerId);
    }

    public void releaseTransientHolds() {
        preparingFighters.clear();
        restoringFighters.clear();
    }

    /** Saves and clears the inventory. Returns false (and leaves the inventory alone) when saving failed. */
    public boolean stash(Player player) {
        PreparedStash prepared = captureStash(player);
        if (prepared == null) {
            return false;
        }
        try {
            CasinoFiles.durableSave(prepared.yaml(), file(prepared.playerId()));
            knownStashes.put(prepared.playerId(), new StashHeader(prepared.revision(), false));
        } catch (IOException failure) {
            logger.log(Level.SEVERE, "[Casino] Could not stash the inventory of " + player.getName(), failure);
            return false;
        }
        activeFighters.add(prepared.playerId());
        InventoryCore.clear(player);
        return true;
    }

    /**
     * Asynchronously writes the fighter's stash to disk and clears their live inventory only once the save succeeds.
     */
    public CompletableFuture<Boolean> stashAsync(Player player, BooleanSupplier stillValid) {
        UUID playerId = player.getUniqueId();
        if (has(playerId) || preparingFighters.contains(playerId)) {
            return CompletableFuture.completedFuture(false);
        }
        PreparedStash prepared = captureStash(player);
        if (prepared == null) {
            return CompletableFuture.completedFuture(false);
        }
        preparingFighters.add(playerId);
        return persistence.submit(playerId, () -> {
            CasinoFiles.durableSave(prepared.yaml(), file(playerId));
            knownStashes.put(playerId, new StashHeader(prepared.revision(), false));
            return Boolean.TRUE;
        }).handleAsync((saved, error) -> {
            preparingFighters.remove(playerId);
            if (error != null || !Boolean.TRUE.equals(saved)) {
                if (error != null) {
                    logger.log(Level.SEVERE, "[Casino] Could not stash the inventory of " + prepared.playerName(), error);
                }
                return false;
            }
            if (!player.isOnline() || !stillValid.getAsBoolean() || !prepared.inventory().matches(player)) {
                deleteIfRevisionAsync(playerId, prepared.revision());
                return false;
            }
            activeFighters.add(playerId);
            InventoryCore.clear(player);
            return true;
        }, mainThread);
    }

    public CompletableFuture<Boolean> deleteIfRevisionAsync(UUID playerId, String expectedRevision) {
        return persistence.submit(playerId, () -> {
            StashHeader header = knownStashes.get(playerId);
            if (header == null || header.recoveryPending() || !expectedRevision.equals(header.revision())) {
                return false;
            }
            deleteFile(playerId);
            knownStashes.remove(playerId, header);
            return true;
        });
    }

    private PreparedStash captureStash(Player player) {
        YamlConfiguration yaml = new YamlConfiguration();
        List<String> items = new ArrayList<>();
        InventoryCore.Checkpoint inventory = InventoryCore.checkpoint(player);
        for (ItemStack item : inventory.contents()) {
            items.add(item == null || item.getType().isAir() ? "" : Base64.getEncoder().encodeToString(item.serializeAsBytes()));
        }
        String revision = UUID.randomUUID().toString();
        yaml.set("revision", revision);
        yaml.set("recovery-pending", false);
        yaml.set("items", items);
        yaml.set("level", player.getLevel());
        yaml.set("exp", (double) player.getExp());
        yaml.set("return", player.getLocation());
        return new PreparedStash(player.getUniqueId(), player.getName(), revision, yaml, inventory);
    }

    /** Returns a result only after the entire saved inventory was restored. */
    public Restored restore(Player player) {
        UUID playerId = player.getUniqueId();
        File file = file(playerId);
        if (!file.isFile()) {
            knownStashes.remove(playerId);
            releaseCustody(playerId);
            return null;
        }
        LoadedRaw raw;
        try {
            raw = readRaw(file);
        } catch (IOException | InvalidConfigurationException | RuntimeException invalid) {
            logger.log(Level.WARNING, "[Casino] Could not read the inventory stash of " + player.getName(), invalid);
            return null;
        }
        SavedInventory saved;
        try {
            saved = decodeItems(raw);
        } catch (RuntimeException invalid) {
            logger.log(Level.WARNING, "[Casino] Could not decode the inventory stash of " + player.getName(), invalid);
            return null;
        }
        if (raw.revision() != null) {
            String marker = player.getPersistentDataContainer().get(RESTORED_REVISION, PersistentDataType.STRING);
            if (raw.revision().equals(marker)) {
                try {
                    deleteFile(playerId);
                    knownStashes.remove(playerId);
                } catch (IOException failure) {
                    logger.warning("[Casino] Could not delete the already-restored inventory stash of " + player.getName());
                }
                releaseCustody(playerId);
                return new Restored(saved.location());
            }
        }
        if (raw.recoveryPending()) {
            knownStashes.put(playerId, new StashHeader(raw.revision(), true));
            logger.severe("[Casino] Fight pit stash of " + player.getName() + " is uncertain; keeping file for staff review.");
            return null;
        }
        String revision = raw.revision() != null ? raw.revision() : UUID.randomUUID().toString();
        raw.yaml().set("revision", revision);
        raw.yaml().set("recovery-pending", true);
        try {
            CasinoFiles.durableSave(raw.yaml(), file);
            knownStashes.put(playerId, new StashHeader(revision, true));
        } catch (IOException failure) {
            logger.log(Level.SEVERE, "[Casino] Could not record pending fight pit restore for " + player.getName(), failure);
            return null;
        }
        applySavedInventory(player, saved);
        String previousRevision = player.getPersistentDataContainer().get(RESTORED_REVISION, PersistentDataType.STRING);
        player.getPersistentDataContainer().set(RESTORED_REVISION, PersistentDataType.STRING, revision);
        try {
            PlayerDataCheckpoint.save(player, RESTORE_CHECKPOINT, UUID.randomUUID().toString());
        } catch (IOException | RuntimeException failure) {
            rollbackRevision(player, previousRevision);
            logger.log(Level.SEVERE, "[Casino] Could not checkpoint fight pit restore for " + player.getName(), failure);
            return null;
        }
        try {
            deleteFile(playerId);
            knownStashes.remove(playerId);
        } catch (IOException failure) {
            logger.warning("[Casino] Could not delete the inventory stash of " + player.getName());
        }
        releaseCustody(playerId);
        return new Restored(saved.location());
    }

    /** Asynchronously loads, checkpoints, and deletes the fighter's stash off the server main thread. */
    public CompletableFuture<Restored> restoreAsync(Player player, Consumer<Player> beforeCheckpoint) {
        UUID playerId = player.getUniqueId();
        if (!knownStashes.containsKey(playerId) || restoringFighters.contains(playerId)) {
            return CompletableFuture.completedFuture(null);
        }
        restoringFighters.add(playerId);
        String playerName = player.getName();
        return persistence.submit(playerId, () -> {
            File file = file(playerId);
            if (!file.isFile()) {
                knownStashes.remove(playerId);
                return null;
            }
            return readRaw(file);
        }).thenComposeAsync(raw -> {
            if (raw == null) {
                releaseCustody(playerId);
                return CompletableFuture.completedFuture(null);
            }
            if (!player.isOnline()) {
                restoringFighters.remove(playerId);
                return CompletableFuture.completedFuture(null);
            }
            SavedInventory saved;
            try {
                saved = decodeItems(raw);
            } catch (RuntimeException invalid) {
                restoringFighters.remove(playerId);
                logger.log(Level.WARNING, "[Casino] Could not decode the inventory stash of " + playerName, invalid);
                return CompletableFuture.completedFuture(null);
            }
            if (raw.revision() != null) {
                String marker = player.getPersistentDataContainer().get(RESTORED_REVISION, PersistentDataType.STRING);
                if (raw.revision().equals(marker)) {
                    return persistence.submit(playerId, () -> {
                        deleteFile(playerId);
                        knownStashes.remove(playerId);
                        return new Restored(saved.location());
                    }).whenCompleteAsync((ignored, err) -> releaseCustody(playerId), mainThread);
                }
            }
            if (raw.recoveryPending()) {
                knownStashes.put(playerId, new StashHeader(raw.revision(), true));
                restoringFighters.remove(playerId);
                logger.severe("[Casino] Fight pit stash of " + playerName + " is uncertain; keeping file for staff review.");
                return CompletableFuture.completedFuture(null);
            }
            String revision = raw.revision() != null ? raw.revision() : UUID.randomUUID().toString();
            raw.yaml().set("revision", revision);
            raw.yaml().set("recovery-pending", true);
            return persistence.submit(playerId, () -> {
                CasinoFiles.durableSave(raw.yaml(), file(playerId));
                knownStashes.put(playerId, new StashHeader(revision, true));
                return Boolean.TRUE;
            }).thenComposeAsync(marked -> {
                if (!player.isOnline()) {
                    raw.yaml().set("recovery-pending", false);
                    return persistence.submit(playerId, () -> {
                        CasinoFiles.durableSave(raw.yaml(), file(playerId));
                        knownStashes.put(playerId, new StashHeader(revision, false));
                        return (Restored) null;
                    }).whenCompleteAsync((ignored, err) -> restoringFighters.remove(playerId), mainThread);
                }
                applySavedInventory(player, saved);
                if (beforeCheckpoint != null) {
                    beforeCheckpoint.accept(player);
                }
                Location target = saved.location();
                if (target != null && target.getWorld() != null) {
                    player.teleport(target);
                }
                String previousRevision = player.getPersistentDataContainer().get(RESTORED_REVISION, PersistentDataType.STRING);
                player.getPersistentDataContainer().set(RESTORED_REVISION, PersistentDataType.STRING, revision);
                PlayerDataCheckpoint.PendingSave pending;
                try {
                    pending = PlayerDataCheckpoint.prepareSave(player, RESTORE_CHECKPOINT, UUID.randomUUID().toString());
                } catch (RuntimeException failure) {
                    rollbackRevision(player, previousRevision);
                    restoringFighters.remove(playerId);
                    logger.log(Level.SEVERE, "[Casino] Could not prepare checkpoint for " + playerName, failure);
                    return CompletableFuture.completedFuture(null);
                }
                return PlayerDataCheckpoint.confirmAsync(pending, persistence).thenCompose(confirmed ->
                    persistence.submit(playerId, () -> {
                        deleteFile(playerId);
                        knownStashes.remove(playerId);
                        return new Restored(target);
                    })
                ).handleAsync((restored, error) -> {
                    if (error != null) {
                        if (player.isOnline()) {
                            rollbackRevision(player, previousRevision);
                        }
                        logger.log(Level.SEVERE, "[Casino] Could not confirm fight pit restore for " + playerName, error);
                        restoringFighters.remove(playerId);
                        return null;
                    }
                    releaseCustody(playerId);
                    return restored;
                }, mainThread);
            }, mainThread);
        }, mainThread).exceptionally(error -> {
            mainThread.execute(() -> restoringFighters.remove(playerId));
            logger.log(Level.WARNING, "[Casino] Could not restore the inventory stash of " + playerName, error);
            return null;
        });
    }

    private void applySavedInventory(Player player, SavedInventory saved) {
        ItemStack[] contents = new ItemStack[InventoryCore.size(player)];
        System.arraycopy(saved.items(), 0, contents, 0, Math.min(saved.items().length, contents.length));
        InventoryCore.restore(player, contents);
        for (int slot = contents.length; slot < saved.items().length; slot++) {
            ItemStack item = saved.items()[slot];
            if (item != null) {
                InventoryCore.addItem(player, item).values()
                    .forEach(left -> player.getWorld().dropItem(player.getLocation(), left));
            }
        }
        if (saved.level() != null) {
            player.setLevel(saved.level());
        }
        if (saved.exp() != null) {
            player.setExp(saved.exp());
        }
    }

    private static void rollbackRevision(Player player, String previousRevision) {
        if (previousRevision == null) {
            player.getPersistentDataContainer().remove(RESTORED_REVISION);
        } else {
            player.getPersistentDataContainer().set(RESTORED_REVISION, PersistentDataType.STRING, previousRevision);
        }
    }

    private void deleteFile(UUID playerId) throws IOException {
        Path path = file(playerId).toPath();
        if (Files.deleteIfExists(path)) {
            PlayerDataCheckpoint.forceDirectory(path.toAbsolutePath().getParent());
        }
    }

    private static LoadedRaw readRaw(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(file);
        List<?> encodedItems = yaml.getList("items");
        if (encodedItems == null || encodedItems.isEmpty()) {
            throw new IllegalArgumentException("Missing saved inventory slots");
        }
        List<String> encodedStrings = new ArrayList<>(encodedItems.size());
        for (int slot = 0; slot < encodedItems.size(); slot++) {
            if (!(encodedItems.get(slot) instanceof String encoded)) {
                throw new IllegalArgumentException("Invalid inventory entry at slot " + slot);
            }
            encodedStrings.add(encoded);
        }
        Object level = yaml.get("level");
        Object exp = yaml.get("exp");
        Object location = yaml.get("return");
        if (level != null && (!(level instanceof Integer value) || value < 0)) {
            throw new IllegalArgumentException("Invalid saved level");
        }
        if (exp != null && (!(exp instanceof Number value) || !Double.isFinite(value.doubleValue())
            || value.doubleValue() < 0 || value.doubleValue() > 1)) {
            throw new IllegalArgumentException("Invalid saved experience");
        }
        if (location != null && !(location instanceof Location)) {
            throw new IllegalArgumentException("Invalid saved return location");
        }
        if (location instanceof Location back) {
            back.checkFinite();
        }
        return new LoadedRaw(
            yaml,
            yaml.getString("revision"),
            yaml.getBoolean("recovery-pending", false),
            encodedStrings,
            (Integer) level,
            exp == null ? null : ((Number) exp).floatValue(),
            (Location) location
        );
    }

    private static SavedInventory decodeItems(LoadedRaw raw) {
        ItemStack[] items = new ItemStack[raw.encodedItems().size()];
        for (int slot = 0; slot < items.length; slot++) {
            String encoded = raw.encodedItems().get(slot);
            if (!encoded.isEmpty()) {
                items[slot] = ItemStack.deserializeBytes(Base64.getDecoder().decode(encoded));
            }
        }
        return new SavedInventory(items, raw.level(), raw.exp(), raw.location());
    }

    private File file(UUID player) {
        return new File(folder, player + ".yml");
    }

    public record Restored(Location location) {
    }

    private record StashHeader(String revision, boolean recoveryPending) {
    }

    private record PreparedStash(UUID playerId, String playerName, String revision, YamlConfiguration yaml,
                                 InventoryCore.Checkpoint inventory) {
    }

    private record LoadedRaw(YamlConfiguration yaml, String revision, boolean recoveryPending,
                             List<String> encodedItems, Integer level, Float exp, Location location) {
    }

    private record SavedInventory(ItemStack[] items, Integer level, Float exp, Location location) {
    }
}
