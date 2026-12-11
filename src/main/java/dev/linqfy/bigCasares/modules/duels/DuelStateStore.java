package dev.linqfy.bigCasares.modules.duels;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.module.runtime.InventoryPayloadLimit;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Saves everything a duel replaces (position, inventory, health, effects, game mode and the escrowed wager) to
 * one file per player before the fight, so players get it back even after a disconnect or a crash.
 */
final class DuelStateStore {

    private static final NamespacedKey RESTORED_REVISION = new NamespacedKey("bigcasares", "duel_restored_revision");
    private final File folder;
    private final Server server;
    private final Logger logger;
    private final Map<UUID, SnapshotMeta> metadata = new ConcurrentHashMap<>();

    DuelStateStore(File folder, Server server, Logger logger) {
        this.folder = folder;
        this.server = server;
        this.logger = logger;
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
                metadata.put(id, new SnapshotMeta(yaml.getString("revision"), yaml.getBoolean("recovery-pending", false)));
            } catch (IOException | InvalidConfigurationException failure) {
                logger.log(Level.SEVERE, "[Duelos] Estado guardado ilegible para " + id + "; queda bloqueado.", failure);
                metadata.put(id, new SnapshotMeta(null, true));
            }
        }
    }

    boolean has(UUID player) {
        return metadata.containsKey(player);
    }

    /** Writes the snapshot; returns false (and changes nothing in game) when it could not be stored. */
    boolean save(Player player, long escrow, BooleanSupplier available) {
        PreparedSnapshot prepared = prepareSave(player, escrow, available).orElse(null);
        if (prepared == null) {
            return false;
        }
        return writePrepared(prepared);
    }

    Optional<PreparedSnapshot> prepareSave(Player player, long escrow, BooleanSupplier available) {
        if (has(player.getUniqueId()) && !restoredInMemory(player)) {
            logger.warning("[Duelos] Hay un estado pendiente de " + player.getName() + "; no se reemplazará.");
            return Optional.empty();
        }
        // Return any item held on the cursor before taking the inventory snapshot.
        player.closeInventory();
        if (!available.getAsBoolean()) {
            return Optional.empty();
        }
        YamlConfiguration yaml = new YamlConfiguration();
        Location home = player.getLocation();
        yaml.set("location.world", home.getWorld().getUID().toString());
        yaml.set("location.x", home.getX());
        yaml.set("location.y", home.getY());
        yaml.set("location.z", home.getZ());
        yaml.set("location.yaw", home.getYaw());
        yaml.set("location.pitch", home.getPitch());
        InventoryCore.Checkpoint inventory = InventoryCore.checkpoint(player);
        ItemStack[] contents = inventory.contents();
        int remainingBytes = InventoryPayloadLimit.INVENTORY_BYTES;
        try {
            for (int slot = 0; slot < contents.length; slot++) {
                ItemStack item = contents[slot];
                if (item != null && !item.getType().isAir()) {
                    byte[] serialized = item.serializeAsBytes();
                    remainingBytes -= InventoryPayloadLimit.requireSize(serialized,
                        Math.min(remainingBytes, InventoryPayloadLimit.ITEM_BYTES));
                    yaml.set("inventory." + slot, Base64.getEncoder().encodeToString(serialized));
                }
            }
        } catch (IllegalStateException oversized) {
            player.sendMessage("§cTu inventario supera el tamaño permitido para un duelo.");
            return Optional.empty();
        }
        yaml.set("health", player.getHealth());
        yaml.set("food", player.getFoodLevel());
        yaml.set("saturation", player.getSaturation());
        yaml.set("exhaustion", player.getExhaustion());
        yaml.set("fire-ticks", player.getFireTicks());
        yaml.set("game-mode", player.getGameMode().name());
        yaml.set("allow-flight", player.getAllowFlight());
        yaml.set("effects", new ArrayList<>(player.getActivePotionEffects()));
        yaml.set("escrow", escrow);
        String revision = UUID.randomUUID().toString();
        yaml.set("revision", revision);
        return Optional.of(new PreparedSnapshot(player.getUniqueId(), player.getName(), revision, yaml.saveToString(), inventory));
    }

    CompletableFuture<Boolean> writePreparedAsync(PreparedSnapshot prepared, AsyncPersistence persistence) {
        return persistence.submit(prepared.playerId(), () -> writePrepared(prepared));
    }

    private boolean writePrepared(PreparedSnapshot prepared) {
        try {
            saveSnapshotText(file(prepared.playerId()), prepared.yamlText());
            metadata.put(prepared.playerId(), new SnapshotMeta(prepared.revision(), false));
            return true;
        } catch (IOException failure) {
            logger.log(Level.SEVERE, "[Duelos] No se pudo guardar el estado de " + prepared.playerName(), failure);
            return false;
        }
    }

    void deleteUnappliedAsync(UUID playerId, String expectedRevision, AsyncPersistence persistence) {
        persistence.run(playerId, () -> deleteUnappliedSync(playerId, expectedRevision)).exceptionally(error -> {
            logger.log(Level.WARNING, "[Duelos] No se pudo limpiar el estado no aplicado de " + playerId, error);
            return null;
        });
    }

    void deleteUnappliedSync(UUID playerId, String expectedRevision) {
        SnapshotMeta current = metadata.get(playerId);
        if (current == null || current.recoveryPending() || !expectedRevision.equals(current.revision())) {
            return;
        }
        try {
            Path target = file(playerId).toPath();
            if (Files.deleteIfExists(target)) {
                PlayerDataCheckpoint.forceDirectory(target.toAbsolutePath().getParent());
            }
            metadata.remove(playerId, current);
        } catch (IOException error) {
            logger.log(Level.WARNING, "[Duelos] No se pudo limpiar el estado no aplicado de " + playerId, error);
        }
    }

    boolean restoredInMemory(Player player) {
        SnapshotMeta meta = metadata.get(player.getUniqueId());
        if (meta == null) {
            return false;
        }
        String marker = player.getPersistentDataContainer().get(RESTORED_REVISION, PersistentDataType.STRING);
        return DuelSnapshotCodec.mayReplace(meta.revision(), marker);
    }

    void retireOnJoin(Player player) {
        String marker = player.getPersistentDataContainer().get(RESTORED_REVISION, PersistentDataType.STRING);
        retire(player.getUniqueId(), player.getName(), marker);
    }

    CompletableFuture<Void> retireOnJoinAsync(Player player, AsyncPersistence persistence) {
        UUID playerId = player.getUniqueId();
        SnapshotMeta meta = metadata.get(playerId);
        if (meta == null) {
            return CompletableFuture.completedFuture(null);
        }
        String marker = player.getPersistentDataContainer().get(RESTORED_REVISION, PersistentDataType.STRING);
        if (!DuelSnapshotCodec.mayRetire(meta.revision(), marker, true)) {
            return CompletableFuture.completedFuture(null);
        }
        String playerName = player.getName();
        return persistence.run(playerId, () -> retire(playerId, playerName, marker));
    }

    private void retire(UUID playerId, String playerName, String marker) {
        File snapshot = file(playerId);
        if (!snapshot.isFile()) {
            metadata.remove(playerId);
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(snapshot);
        if (DuelSnapshotCodec.mayRetire(yaml.getString("revision"), marker, true)) {
            try {
                Path target = snapshot.toPath();
                if (Files.deleteIfExists(target)) {
                    PlayerDataCheckpoint.forceDirectory(target.toAbsolutePath().getParent());
                    metadata.remove(playerId);
                } else {
                    logger.warning("[Duelos] No se pudo retirar el estado restaurado de " + playerName);
                }
            } catch (IOException failure) {
                logger.log(Level.WARNING, "[Duelos] No se pudo retirar el estado restaurado de " + playerName, failure);
            }
        }
    }

    private void saveSnapshotText(File target, String content) throws IOException {
        Path parent = target.toPath().toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, "duel-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = StandardCharsets.UTF_8.encode(content);
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            }
            Files.move(temp, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            PlayerDataCheckpoint.forceDirectory(parent);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * Gives the player back what the duel replaced; a later fresh join retires the snapshot.
     *
     * @return the escrowed wager still owed to the player (only non-zero after a crash), or -1 when there
     *     was nothing to restore
     */
    long restore(Player player) {
        return restore(player, () -> true);
    }

    /** Returns -2 when another inventory owner defers recovery without changing the snapshot. */
    long restore(Player player, BooleanSupplier available) {
        if (!available.getAsBoolean()) {
            return -2L;
        }
        UUID playerId = player.getUniqueId();
        LoadResult loaded = loadSnapshotForRestore(playerId, player.getName());
        if (loaded.status() != LoadStatus.READY) {
            if (loaded.message() != null) {
                player.sendMessage(loaded.message());
            }
            return loaded.status() == LoadStatus.MISSING ? -1L : -1L;
        }
        player.closeInventory();
        // Closing a view can invoke plugins that acquire inventory custody.
        if (!available.getAsBoolean()) {
            return -2L;
        }
        ItemStack[] contents = new ItemStack[InventoryCore.size(player)];
        YamlConfiguration yaml = loaded.yaml();
        try {
            var decoded = DuelSnapshotCodec.decode(yaml.getConfigurationSection("inventory"), contents.length,
                ItemStack::deserializeBytes);
            decoded.forEach((slot, item) -> contents[slot] = item);
        } catch (RuntimeException corrupt) {
            logger.log(Level.SEVERE, "[Duelos] Inventario guardado ilegible para " + player.getName()
                + "; se conserva el archivo " + file(playerId).getName(), corrupt);
            player.sendMessage("§cNo se pudo restaurar tu inventario. Contactá al staff antes de continuar.");
            return -1L;
        }
        String revision = loaded.revision();
        yaml.set("recovery-pending", true);
        try {
            saveSnapshotText(file(playerId), yaml.saveToString());
            metadata.put(playerId, new SnapshotMeta(revision, true));
        } catch (IOException failure) {
            logger.log(Level.SEVERE, "[Duelos] No se pudo registrar la restauración de " + player.getName(), failure);
            return -1L;
        }
        long escrow = applyRestoredState(player, yaml, contents);
        if (escrow < 0L) {
            return escrow;
        }
        String previous = player.getPersistentDataContainer().get(RESTORED_REVISION, PersistentDataType.STRING);
        try {
            PlayerDataCheckpoint.save(player, RESTORED_REVISION, revision);
        } catch (IOException | RuntimeException failure) {
            rollbackRestoredRevision(player, previous);
            logger.log(Level.SEVERE, "[Duelos] No se pudo confirmar la restauración de " + player.getName()
                + "; el archivo se conserva para revisión manual", failure);
            player.sendMessage("§cNo se pudo confirmar tu restauración. Contactá al staff antes de continuar.");
            return -1L;
        }
        return escrow;
    }

    CompletableFuture<Long> restoreAsync(Player player, BooleanSupplier available, AsyncPersistence persistence,
                                         Executor mainThread) {
        if (!available.getAsBoolean()) {
            return CompletableFuture.completedFuture(-2L);
        }
        UUID playerId = player.getUniqueId();
        String playerName = player.getName();
        return persistence.submit(playerId, () -> loadSnapshotForRestore(playerId, playerName))
            .thenComposeAsync(loaded -> {
                if (loaded.status() != LoadStatus.READY) {
                    if (player.isOnline() && loaded.message() != null) {
                        player.sendMessage(loaded.message());
                    }
                    return CompletableFuture.completedFuture(-1L);
                }
                if (!player.isOnline() || !available.getAsBoolean()) {
                    return CompletableFuture.completedFuture(-2L);
                }
                player.closeInventory();
                if (!player.isOnline() || !available.getAsBoolean()) {
                    return CompletableFuture.completedFuture(-2L);
                }
                ItemStack[] contents = new ItemStack[InventoryCore.size(player)];
                YamlConfiguration yaml = loaded.yaml();
                try {
                    var decoded = DuelSnapshotCodec.decode(yaml.getConfigurationSection("inventory"), contents.length,
                        ItemStack::deserializeBytes);
                    decoded.forEach((slot, item) -> contents[slot] = item);
                } catch (RuntimeException corrupt) {
                    logger.log(Level.SEVERE, "[Duelos] Inventario guardado ilegible para " + playerName
                        + "; se conserva el archivo " + file(playerId).getName(), corrupt);
                    player.sendMessage("§cNo se pudo restaurar tu inventario. Contactá al staff antes de continuar.");
                    return CompletableFuture.completedFuture(-1L);
                }
                yaml.set("recovery-pending", true);
                String pendingYaml = yaml.saveToString();
                String revision = loaded.revision();
                return persistence.submit(playerId, () -> {
                    saveSnapshotText(file(playerId), pendingYaml);
                    metadata.put(playerId, new SnapshotMeta(revision, true));
                    return Boolean.TRUE;
                }).thenComposeAsync(saved -> {
                    if (!player.isOnline() || !available.getAsBoolean()) {
                        yaml.set("recovery-pending", false);
                        String clearedYaml = yaml.saveToString();
                        return persistence.submit(playerId, () -> {
                            saveSnapshotText(file(playerId), clearedYaml);
                            metadata.put(playerId, new SnapshotMeta(revision, false));
                            return -2L;
                        });
                    }
                    long escrow = applyRestoredState(player, yaml, contents);
                    if (escrow < 0L) {
                        return CompletableFuture.completedFuture(escrow);
                    }
                    String previous = player.getPersistentDataContainer().get(RESTORED_REVISION, PersistentDataType.STRING);
                    PlayerDataCheckpoint.PendingSave pending;
                    try {
                        pending = PlayerDataCheckpoint.prepareSave(player, RESTORED_REVISION, revision);
                    } catch (RuntimeException failure) {
                        rollbackRestoredRevision(player, previous);
                        logger.log(Level.SEVERE, "[Duelos] No se pudo confirmar la restauración de " + playerName
                            + "; el archivo se conserva para revisión manual", failure);
                        player.sendMessage("§cNo se pudo confirmar tu restauración. Contactá al staff antes de continuar.");
                        return CompletableFuture.completedFuture(-1L);
                    }
                    return PlayerDataCheckpoint.confirmAsync(pending, persistence).handleAsync((ignored, error) -> {
                        if (error != null) {
                            if (player.isOnline()) {
                                rollbackRestoredRevision(player, previous);
                                player.sendMessage("§cNo se pudo confirmar tu restauración. Contactá al staff antes de continuar.");
                            }
                            logger.log(Level.SEVERE, "[Duelos] No se pudo confirmar la restauración de " + playerName
                                + "; el archivo se conserva para revisión manual", error);
                            return -1L;
                        }
                        return escrow;
                    }, mainThread);
                }, mainThread);
            }, mainThread);
    }

    private LoadResult loadSnapshotForRestore(UUID playerId, String playerName) {
        File file = file(playerId);
        if (!file.isFile()) {
            metadata.remove(playerId);
            return new LoadResult(LoadStatus.MISSING, null, null, null);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException failure) {
            metadata.put(playerId, new SnapshotMeta(null, true));
            logger.log(Level.SEVERE, "[Duelos] Estado guardado ilegible para " + playerName
                + "; se conserva el archivo " + file.getName(), failure);
            return new LoadResult(LoadStatus.FAILED, null, null,
                "§cNo se pudo restaurar tu estado de duelo. Contactá al staff antes de continuar.");
        }
        boolean pending = yaml.getBoolean("recovery-pending", false);
        String revision = yaml.getString("revision");
        if (!DuelSnapshotCodec.mayApply(pending)) {
            metadata.put(playerId, new SnapshotMeta(revision, true));
            logger.severe("[Duelos] Restauración de " + playerName
                + " incierta; se conserva " + file.getName() + " para revisión manual.");
            return new LoadResult(LoadStatus.FAILED, null, null,
                "§cTu restauración requiere revisión del staff antes de continuar.");
        }
        if (revision == null) {
            revision = UUID.randomUUID().toString();
            yaml.set("revision", revision);
        }
        metadata.put(playerId, new SnapshotMeta(revision, false));
        return new LoadResult(LoadStatus.READY, yaml, revision, null);
    }

    private long applyRestoredState(Player player, YamlConfiguration yaml, ItemStack[] contents) {
        InventoryCore.restore(player, contents);
        InventoryCore.setCursor(player, null);
        for (PotionEffect effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
        List<?> effects = yaml.getList("effects", List.of());
        for (Object effect : effects) {
            if (effect instanceof PotionEffect potion) {
                player.addPotionEffect(potion);
            }
        }
        try {
            player.setGameMode(GameMode.valueOf(yaml.getString("game-mode", "SURVIVAL")));
        } catch (IllegalArgumentException unknown) {
            player.setGameMode(GameMode.SURVIVAL);
        }
        player.setAllowFlight(yaml.getBoolean("allow-flight", false));
        AttributeInstance maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
        double cap = maxHealth == null ? 20.0 : maxHealth.getValue();
        player.setHealth(Math.max(1.0, Math.min(cap, yaml.getDouble("health", cap))));
        player.setFoodLevel(yaml.getInt("food", 20));
        player.setSaturation((float) yaml.getDouble("saturation", 5.0));
        player.setExhaustion((float) yaml.getDouble("exhaustion", 0.0));
        player.setFireTicks(yaml.getInt("fire-ticks", 0));
        player.setFallDistance(0f);
        if (!player.teleport(home(yaml), PlayerTeleportEvent.TeleportCause.PLUGIN)) {
            logger.severe("[Duelos] Se canceló el regreso de " + player.getName() + "; la restauración requiere revisión manual");
            player.sendMessage("§cNo se pudo completar tu regreso. Contactá al staff antes de continuar.");
            return -1L;
        }
        return yaml.getLong("escrow", 0L);
    }

    private static void rollbackRestoredRevision(Player player, String previous) {
        if (previous == null) {
            player.getPersistentDataContainer().remove(RESTORED_REVISION);
        } else {
            player.getPersistentDataContainer().set(RESTORED_REVISION, PersistentDataType.STRING, previous);
        }
    }

    private Location home(YamlConfiguration yaml) {
        World world = null;
        try {
            world = server.getWorld(UUID.fromString(yaml.getString("location.world", "")));
        } catch (IllegalArgumentException malformed) {
            // Falls back to the main world below.
        }
        if (world == null) {
            return server.getWorlds().getFirst().getSpawnLocation();
        }
        return new Location(world, yaml.getDouble("location.x"), yaml.getDouble("location.y"),
            yaml.getDouble("location.z"), (float) yaml.getDouble("location.yaw"), (float) yaml.getDouble("location.pitch"));
    }

    private File file(UUID player) {
        return new File(folder, player + ".yml");
    }

    record PreparedSnapshot(UUID playerId, String playerName, String revision, String yamlText,
                            InventoryCore.Checkpoint inventory) {
    }

    private record SnapshotMeta(String revision, boolean recoveryPending) {
    }

    private enum LoadStatus {
        READY,
        MISSING,
        FAILED
    }

    private record LoadResult(LoadStatus status, YamlConfiguration yaml, String revision, String message) {
    }
}
