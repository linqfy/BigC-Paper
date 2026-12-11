package dev.linqfy.bigCasares.modules.auth;

import dev.linqfy.bigCasares.module.runtime.InventoryPayloadLimit;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * Holds an unauthenticated player's inventory and real location on disk while they wait in limbo. The file is
 * written before the inventory is cleared. A fresh login observes the restoration revision stored in the
 * same player data as the inventory before retiring the stash.
 */
final class InventoryStash {

    private final Path directory;

    InventoryStash(Path directory) {
        this.directory = directory;
    }

    boolean exists(UUID playerId) {
        return Files.isRegularFile(file(playerId));
    }

    RawStash encode(ItemStack[] contents, Location returnLocation) {
        String encoded = InventoryPayloadLimit.encode(
            ItemStack.serializeItemsAsBytes(contents),
            InventoryPayloadLimit.INVENTORY_BYTES
        );
        StashLocation location = null;
        if (returnLocation != null && returnLocation.getWorld() != null) {
            location = new StashLocation(
                returnLocation.getWorld().getName(),
                returnLocation.getX(),
                returnLocation.getY(),
                returnLocation.getZ(),
                returnLocation.getYaw(),
                returnLocation.getPitch()
            );
        }
        return new RawStash(UUID.randomUUID().toString(), encoded, contents.length, location);
    }

    void write(UUID playerId, ItemStack[] contents, Location returnLocation) {
        writeRaw(playerId, encode(contents, returnLocation));
    }

    void writeRaw(UUID playerId, RawStash raw) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("items", raw.encodedItems());
        yaml.set("slots", raw.slots());
        if (raw.location() != null) {
            yaml.set("location.world", raw.location().world());
            yaml.set("location.x", raw.location().x());
            yaml.set("location.y", raw.location().y());
            yaml.set("location.z", raw.location().z());
            yaml.set("location.yaw", (double) raw.location().yaw());
            yaml.set("location.pitch", (double) raw.location().pitch());
        }
        yaml.set("saved-at", System.currentTimeMillis());
        yaml.set("revision", raw.revision());
        try {
            Files.createDirectories(directory);
            if (directory.getParent() != null) {
                PlayerDataCheckpoint.forceDirectory(directory.getParent());
            }
            Path target = file(playerId);
            Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(temporary, yaml.saveToString(), StandardCharsets.UTF_8);
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            PlayerDataCheckpoint.forceDirectory(directory);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not stash inventory of " + playerId, ex);
        }
    }

    Optional<RawStash> readRaw(UUID playerId) {
        Optional<SavedStash> saved = load(playerId);
        if (saved.isEmpty()) {
            return Optional.empty();
        }
        SavedStash snapshot = saved.get();
        YamlConfiguration yaml = snapshot.yaml();
        String encodedItems = yaml.getString("items", "");
        int slots = yaml.getInt("slots", 0);
        StashLocation location = null;
        if (yaml.isSet("location.world")) {
            location = new StashLocation(
                yaml.getString("location.world", ""),
                yaml.getDouble("location.x"),
                yaml.getDouble("location.y"),
                yaml.getDouble("location.z"),
                (float) yaml.getDouble("location.yaw"),
                (float) yaml.getDouble("location.pitch")
            );
        }
        return Optional.of(new RawStash(snapshot.revision(), encodedItems, slots, location));
    }

    Stashed decodeRaw(RawStash raw) {
        ItemStack[] items = ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(raw.encodedItems()));
        Location location = raw.location() == null ? null : raw.location().toLocation();
        return new Stashed(items, location, raw.revision());
    }

    Optional<Stashed> read(UUID playerId) {
        return readRaw(playerId).map(this::decodeRaw);
    }

    Optional<String> revision(UUID playerId) {
        return load(playerId).map(SavedStash::revision);
    }

    boolean retireRestored(UUID playerId, String restoredRevision) {
        if (restoredRevision == null || revision(playerId).filter(restoredRevision::equals).isEmpty()) {
            return false;
        }
        try {
            boolean deleted = Files.deleteIfExists(file(playerId));
            if (deleted && Files.isDirectory(directory)) {
                PlayerDataCheckpoint.forceDirectory(directory);
            }
            return deleted;
        } catch (IOException ex) {
            throw new IllegalStateException("Could not delete inventory stash of " + playerId, ex);
        }
    }

    private Optional<SavedStash> load(UUID playerId) {
        Path path = file(playerId);
        if (!Files.isRegularFile(path)) {
            return Optional.empty();
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            String source = Files.readString(path, StandardCharsets.UTF_8);
            yaml.loadFromString(source);
            String revision = yaml.getString("revision");
            if (revision == null) {
                revision = UUID.nameUUIDFromBytes(source.getBytes(StandardCharsets.UTF_8)).toString();
            }
            return Optional.of(new SavedStash(yaml, revision));
        } catch (IOException | InvalidConfigurationException ex) {
            throw new IllegalStateException("Could not read inventory stash of " + playerId, ex);
        }
    }

    private Path file(UUID playerId) {
        return directory.resolve(playerId + ".yml");
    }

    private record SavedStash(YamlConfiguration yaml, String revision) {
    }

    record StashLocation(String world, double x, double y, double z, float yaw, float pitch) {
        Location toLocation() {
            World loaded = world == null || world.isEmpty() ? null : Bukkit.getWorld(world);
            if (loaded == null) {
                return null;
            }
            return new Location(loaded, x, y, z, yaw, pitch);
        }
    }

    record RawStash(String revision, String encodedItems, int slots, StashLocation location) {
    }

    record Stashed(ItemStack[] items, Location location, String revision) {
    }
}
