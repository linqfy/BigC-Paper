package dev.linqfy.bigCasares.module.runtime;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.zip.GZIPInputStream;

/** Confirms a freshly written player-data receipt even when Bukkit reports save errors only in the log. */
public final class PlayerDataCheckpoint {
    private static final int MAX_PLAYER_DATA = 64 * 1024 * 1024;
    private static final int RECEIPT_READ_SIZE = 8192;

    public record PendingSave(Path worldFolder, UUID playerId, String key, String receipt) {
        public PendingSave {
            Objects.requireNonNull(worldFolder, "worldFolder");
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(receipt, "receipt");
        }
    }

    private PlayerDataCheckpoint() {
    }

    public static void save(Player player, NamespacedKey key, String receipt) throws IOException {
        player.getPersistentDataContainer().set(key, PersistentDataType.STRING, receipt);
        player.saveData();
        confirm(player, key, receipt);
    }

    /** Writes the receipt into player PDC and triggers Bukkit's save without blocking on disk verification/fsync. */
    public static PendingSave prepareSave(Player player, NamespacedKey key, String receipt) {
        player.getPersistentDataContainer().set(key, PersistentDataType.STRING, receipt);
        player.saveData();
        return new PendingSave(worldFolder(player), player.getUniqueId(), key.toString(), receipt);
    }

    public static CompletableFuture<Void> saveAsync(Player player, NamespacedKey key, String receipt,
                                                      AsyncPersistence persistence) {
        try {
            PendingSave pending = prepareSave(player, key, receipt);
            return confirmAsync(pending, persistence);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    public static CompletableFuture<Void> confirmAsync(PendingSave pending, AsyncPersistence persistence) {
        Objects.requireNonNull(pending, "pending");
        Objects.requireNonNull(persistence, "persistence");
        return persistence.run(pending.playerId(), () ->
            verifyAndForce(playerFile(pending.worldFolder(), pending.playerId()), pending.key(), pending.receipt()));
    }

    public static CompletableFuture<Void> confirmAsync(Player player, NamespacedKey key, String receipt,
                                                         AsyncPersistence persistence) {
        Objects.requireNonNull(persistence, "persistence");
        Path folder = worldFolder(player);
        UUID playerId = player.getUniqueId();
        String keyName = key.toString();
        return persistence.run(playerId, () -> verifyAndForce(playerFile(folder, playerId), keyName, receipt));
    }

    public static CompletableFuture<Boolean> containsAsync(Player player, NamespacedKey key, String receipt,
                                                           AsyncPersistence persistence) {
        Objects.requireNonNull(persistence, "persistence");
        Path folder = worldFolder(player);
        UUID playerId = player.getUniqueId();
        String keyName = key.toString();
        return persistence.submit(playerId, () -> contains(playerFile(folder, playerId), keyName, receipt));
    }

    public static void confirm(Player player, NamespacedKey key, String receipt) throws IOException {
        verifyAndForce(playerFile(player), key.toString(), receipt);
    }

    public static boolean contains(Player player, NamespacedKey key, String receipt) throws IOException {
        return contains(playerFile(player), key.toString(), receipt);
    }

    public static void forceFile(Path path) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    public static void forceDirectory(Path path) throws IOException {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            return;
        }
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            channel.force(true);
        }
    }

    static void verifyAndForce(Path path, String key, String receipt) throws IOException {
        if (!contains(path, key, receipt)) {
            throw new IOException("The player data file did not contain the expected save receipt");
        }
        forceFile(path);
        forceDirectory(path.getParent());
    }

    private static Path worldFolder(Player player) {
        return player.getServer().getWorlds().getFirst().getWorldFolder().toPath();
    }

    private static Path playerFile(Player player) throws IOException {
        return playerFile(worldFolder(player), player.getUniqueId());
    }

    static Path playerFile(Path worldFolder, UUID player) throws IOException {
        Path root = worldFolder.toAbsolutePath().normalize();
        String fileName = player + ".dat";
        for (int depth = 0; root != null && depth < 4; depth++, root = root.getParent()) {
            Path current = root.resolve("players/data").resolve(fileName);
            if (Files.isRegularFile(current)) return current;
            Path legacy = root.resolve("playerdata").resolve(fileName);
            if (Files.isRegularFile(legacy)) return legacy;
        }
        throw new IOException("The native player data file could not be found");
    }

    static boolean contains(Path path, String key, String receipt) throws IOException {
        // Match the complete named NBT string instead of trusting timestamps or a bare nonce.
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        try (DataOutputStream output = new DataOutputStream(encoded)) {
            output.writeByte(8);
            output.writeUTF(key);
            output.writeUTF(receipt);
        }
        byte[] pattern = encoded.toByteArray();
        try (InputStream input = new GZIPInputStream(Files.newInputStream(path))) {
            byte[] buffer = new byte[RECEIPT_READ_SIZE + pattern.length - 1];
            int carried = 0;
            int total = 0;
            boolean found = false;
            int read;
            while ((read = input.read(buffer, carried, RECEIPT_READ_SIZE)) != -1) {
                total += read;
                if (total > MAX_PLAYER_DATA) {
                    throw new IOException("Player data exceeds the receipt verification limit");
                }
                int length = carried + read;
                found = found || findSequence(buffer, length, pattern);
                if (!found) {
                    carried = Math.min(length, pattern.length - 1);
                    System.arraycopy(buffer, length - carried, buffer, 0, carried);
                }
            }
            return found;
        }
    }

    private static boolean findSequence(byte[] data, int length, byte[] pattern) {
        for (int index = 0; index <= length - pattern.length; index++) {
            if (data[index] == pattern[0] && java.util.Arrays.equals(data, index, index + pattern.length, pattern, 0, pattern.length)) {
                return true;
            }
        }
        return false;
    }
}
