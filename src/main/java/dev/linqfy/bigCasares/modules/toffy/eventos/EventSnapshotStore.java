package dev.linqfy.bigCasares.modules.toffy.eventos;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Pending arena-event snapshots in {@code data/toffy-complementaries/eventos/snapshots.yml}. Every change
 * is written immediately (atomic replace) because the file is the only copy of the
 * player's real inventory while they play.
 */
public final class EventSnapshotStore {

    private final Path file;
    private final Logger logger;
    private final Map<UUID, EventPlayerSnapshot> snapshots = new LinkedHashMap<>();

    /**
     * @param logger receives the problems found while loading (entries that could not be read, invalid revisions)
     */
    public EventSnapshotStore(Path file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    /**
     * Loads the snapshots. An entry that cannot be read is skipped, but the file is copied aside first and the skipped
     * entries are logged: the next save rewrites the file, and without the copy their inventories would be gone.
     */
    public synchronized void load() throws IOException {
        snapshots.clear();
        if (!Files.exists(file)) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(Files.readString(file));
        } catch (InvalidConfigurationException invalid) {
            throw new IOException("Invalid snapshot file " + file, invalid);
        }
        ConfigurationSection players = yaml.getConfigurationSection("players");
        if (players == null) {
            return;
        }
        List<String> skipped = new ArrayList<>();
        for (String key : players.getKeys(false)) {
            ConfigurationSection section = players.getConfigurationSection(key);
            UUID playerId;
            try {
                playerId = UUID.fromString(key);
            } catch (IllegalArgumentException invalid) {
                skipped.add(key + " (la clave no es un UUID)");
                continue;
            }
            if (section == null) {
                skipped.add(key + " (no tiene datos)");
                continue;
            }
            snapshots.put(playerId, read(playerId, section, key, skipped));
        }
        if (!skipped.isEmpty()) {
            Path copy = keepCopy();
            logger.log(Level.SEVERE, "[Eventos] " + file.getFileName() + " tiene entradas que no se pudieron leer: "
                + String.join(", ", skipped) + ". Copia de seguridad: " + copy
                + ". Los demas inventarios se cargaron; revisa la copia a mano.");
        }
    }

    /** Copies the file to {@code snapshots.yml.broken-<millis>}; the original stays until the next save replaces it. */
    private Path keepCopy() throws IOException {
        String base = file.getFileName() + ".broken-" + System.currentTimeMillis();
        Path target = file.resolveSibling(base);
        for (int attempt = 1; Files.exists(target); attempt++) {
            target = file.resolveSibling(base + "-" + attempt);
        }
        Files.copy(file, target);
        return target;
    }

    public synchronized Optional<EventPlayerSnapshot> find(UUID playerId) {
        return Optional.ofNullable(snapshots.get(playerId));
    }

    public synchronized boolean contains(UUID playerId) {
        return snapshots.containsKey(playerId);
    }

    public synchronized List<UUID> playerIds() {
        return List.copyOf(snapshots.keySet());
    }

    public synchronized void put(EventPlayerSnapshot snapshot) throws IOException {
        EventPlayerSnapshot previous = snapshots.put(snapshot.playerId(), snapshot);
        try {
            save();
        } catch (IOException failure) {
            if (previous == null) {
                snapshots.remove(snapshot.playerId());
            } else {
                snapshots.put(snapshot.playerId(), previous);
            }
            throw failure;
        }
    }

    /**
     * Stores several snapshots with one write of the file on AsyncPersistence.
     */
    public synchronized CompletableFuture<Void> putAllAsync(
        Collection<EventPlayerSnapshot> batch,
        AsyncPersistence persistence
    ) {
        if (batch.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        Set<UUID> ids = new HashSet<>();
        for (EventPlayerSnapshot snapshot : batch) {
            if (!ids.add(snapshot.playerId())) {
                throw new IllegalArgumentException("The batch holds two snapshots of " + snapshot.playerId());
            }
        }
        Map<UUID, EventPlayerSnapshot> previous = new LinkedHashMap<>();
        for (EventPlayerSnapshot snapshot : batch) {
            previous.put(snapshot.playerId(), snapshots.put(snapshot.playerId(), snapshot));
        }
        String content = serialize();
        return persistence.run("event-snapshots", () -> writeSerialized(content)).whenComplete((ignored, error) -> {
            if (error != null) {
                synchronized (EventSnapshotStore.this) {
                    for (Map.Entry<UUID, EventPlayerSnapshot> entry : previous.entrySet()) {
                        if (entry.getValue() == null) {
                            snapshots.remove(entry.getKey());
                        } else {
                            snapshots.put(entry.getKey(), entry.getValue());
                        }
                    }
                }
            }
        });
    }

    /**
     * Stores several snapshots with one write of the file: the whole batch is saved or none of it is, so a failed batch
     * leaves nothing half-recorded. Used when several players enter an arena at once.
     *
     * @throws IllegalArgumentException when the batch holds the same player twice
     */
    public synchronized void putAll(Collection<EventPlayerSnapshot> batch) throws IOException {
        if (batch.isEmpty()) {
            return;
        }
        Set<UUID> ids = new HashSet<>();
        for (EventPlayerSnapshot snapshot : batch) {
            if (!ids.add(snapshot.playerId())) {
                throw new IllegalArgumentException("The batch holds two snapshots of " + snapshot.playerId());
            }
        }
        // A null value records "no previous snapshot", so the rollback removes the entry instead of restoring it.
        Map<UUID, EventPlayerSnapshot> previous = new LinkedHashMap<>();
        for (EventPlayerSnapshot snapshot : batch) {
            previous.put(snapshot.playerId(), snapshots.put(snapshot.playerId(), snapshot));
        }
        try {
            save();
        } catch (IOException failure) {
            for (Map.Entry<UUID, EventPlayerSnapshot> entry : previous.entrySet()) {
                if (entry.getValue() == null) {
                    snapshots.remove(entry.getKey());
                } else {
                    snapshots.put(entry.getKey(), entry.getValue());
                }
            }
            throw failure;
        }
    }

    public synchronized void remove(UUID playerId) throws IOException {
        EventPlayerSnapshot removed = snapshots.remove(playerId);
        if (removed == null) {
            return;
        }
        try {
            save();
        } catch (IOException failure) {
            snapshots.put(playerId, removed);
            throw failure;
        }
    }

    public synchronized CompletableFuture<Void> removeAsync(
        UUID playerId,
        AsyncPersistence persistence
    ) {
        EventPlayerSnapshot removed = snapshots.remove(playerId);
        if (removed == null) {
            return CompletableFuture.completedFuture(null);
        }
        String content = serialize();
        return persistence.run("event-snapshots", () -> writeSerialized(content)).whenComplete((ignored, error) -> {
            if (error != null) {
                synchronized (EventSnapshotStore.this) {
                    snapshots.put(playerId, removed);
                }
            }
        });
    }

    private String serialize() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (EventPlayerSnapshot snapshot : snapshots.values()) {
            write(yaml.createSection("players." + snapshot.playerId()), snapshot);
        }
        return yaml.saveToString();
    }

    private void writeSerialized(String content) throws IOException {
        Files.createDirectories(file.getParent());
        replaceFile(file, content);
    }

    private void save() throws IOException {
        writeSerialized(serialize());
    }

    /**
     * Writes {@code content} to a temporary file, forces it to disk and moves it over {@code file}. The move is atomic
     * when the file system supports it, so a crash leaves the old file or the new one, never a part of either. Also used
     * by the owed store.
     */
    static void replaceFile(Path file, String content) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, content, StandardCharsets.UTF_8);
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
        try {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void write(ConfigurationSection section, EventPlayerSnapshot snapshot) {
        ItemStack[] contents = snapshot.contents();
        section.set("size", contents.length);
        section.set("revision", snapshot.revision().toString());
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            if (item != null && !item.getType().isAir()) {
                section.set("items." + slot, item);
            }
        }
        EventPlayerSnapshot.StoredLocation location = snapshot.location();
        section.set("location.world", location.world());
        section.set("location.x", location.x());
        section.set("location.y", location.y());
        section.set("location.z", location.z());
        section.set("location.yaw", (double) location.yaw());
        section.set("location.pitch", (double) location.pitch());
        section.set("game-mode", snapshot.gameMode());
        section.set("health", snapshot.health());
        section.set("food", snapshot.foodLevel());
        section.set("saturation", (double) snapshot.saturation());
        section.set("level", snapshot.level());
        section.set("exp", (double) snapshot.exp());
        section.set("effects", new ArrayList<>(snapshot.effects()));
    }

    private EventPlayerSnapshot read(UUID playerId, ConfigurationSection section, String key, List<String> skipped) {
        ItemStack[] contents = new ItemStack[Math.max(0, section.getInt("size", 0))];
        ConfigurationSection items = section.getConfigurationSection("items");
        if (items != null) {
            for (String slotKey : items.getKeys(false)) {
                int slot;
                try {
                    slot = Integer.parseInt(slotKey);
                } catch (NumberFormatException invalid) {
                    skipped.add(key + ".items." + slotKey + " (el slot no es un numero)");
                    continue;
                }
                if (slot < 0 || slot >= contents.length) {
                    skipped.add(key + ".items." + slotKey + " (fuera del inventario)");
                    continue;
                }
                ItemStack item = items.getItemStack(slotKey);
                if (item == null) {
                    skipped.add(key + ".items." + slotKey + " (el item no se pudo leer)");
                    continue;
                }
                contents[slot] = item;
            }
        }
        List<PotionEffect> effects = new ArrayList<>();
        for (Object value : section.getList("effects", List.of())) {
            if (value instanceof PotionEffect effect) {
                effects.add(effect);
            }
        }
        // "staff-events:" is kept as the seed: changing it would give saved snapshots new revisions.
        UUID revision = UUID.nameUUIDFromBytes(("staff-events:" + playerId).getBytes(StandardCharsets.UTF_8));
        String storedRevision = section.getString("revision");
        if (storedRevision != null) {
            try {
                revision = UUID.fromString(storedRevision);
            } catch (IllegalArgumentException notUuid) {
                // Treated as missing: the seeded revision is used, so the snapshot is still restored.
                logger.warning("[Eventos] " + file.getFileName() + ": la revision de " + playerId + " ('"
                    + storedRevision + "') no es un UUID; se usa la revision por defecto.");
            }
        }
        return new EventPlayerSnapshot(
            playerId,
            revision,
            contents,
            new EventPlayerSnapshot.StoredLocation(
                section.getString("location.world", ""),
                section.getDouble("location.x"),
                section.getDouble("location.y"),
                section.getDouble("location.z"),
                (float) section.getDouble("location.yaw"),
                (float) section.getDouble("location.pitch")),
            section.getString("game-mode", "SURVIVAL"),
            section.getDouble("health", 20.0),
            section.getInt("food", 20),
            (float) section.getDouble("saturation", 5.0),
            section.getInt("level", 0),
            (float) section.getDouble("exp", 0.0),
            effects);
    }
}
