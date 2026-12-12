package dev.linqfy.bigCasares.modules.inventoryhistory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.CRC32;

/** Stores each inventory snapshot independently so older versions remain available. */
public final class InventoryHistoryStore {
    private static final int FORMAT = 0x42434931;
    private static final int MAX_CONTENTS_BYTES = 16 * 1024 * 1024;
    private static final int MAX_PLAYER_NAME_LENGTH = 64;
    private static final int FIXED_HEADER_BYTES = 6 * Integer.BYTES + 5 * Long.BYTES;
    private static final String EXTENSION = ".snapshot";

    public enum Reason { PRE_DEATH, BEFORE_CLEAR, BEFORE_REPLACE, BEFORE_ADMIN_RESTORE }

    public record Metadata(UUID id, UUID playerId, String playerName, Instant createdAt, Reason reason) {
        public Metadata {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(playerName, "playerName");
            Objects.requireNonNull(createdAt, "createdAt");
            Objects.requireNonNull(reason, "reason");
            if (playerName.isBlank() || playerName.length() > MAX_PLAYER_NAME_LENGTH) {
                throw new IllegalArgumentException("Invalid player name");
            }
        }
    }

    public record Entry(Metadata metadata, byte[] contents) {
        public Entry {
            Objects.requireNonNull(metadata, "metadata");
            Objects.requireNonNull(contents, "contents");
            if (contents.length == 0 || contents.length > MAX_CONTENTS_BYTES) {
                throw new IllegalArgumentException("Invalid inventory history payload size");
            }
            contents = contents.clone();
        }

        @Override
        public byte[] contents() {
            return contents.clone();
        }
    }

    private record Header(Metadata metadata, int contentsLength, int checksum) {}

    private final Path root;

    public InventoryHistoryStore(Path root) {
        this.root = Objects.requireNonNull(root, "root").toAbsolutePath();
    }

    public synchronized void save(Entry entry) throws IOException {
        Metadata metadata = entry.metadata();
        Path directory = playerDirectory(metadata.playerId());
        boolean createdRoot = Files.notExists(root);
        boolean createdDirectory = Files.notExists(directory);
        Files.createDirectories(directory);
        if (createdRoot && root.getParent() != null) {
            forceDirectory(root.getParent());
        }
        if (createdDirectory) {
            forceDirectory(root);
        }
        Path target = snapshotPath(metadata.playerId(), metadata.id());
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Inventory history snapshot already exists: " + metadata.id());
        }
        Path temporary = Files.createTempFile(directory, "inventory-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE);
                 DataOutputStream output = new DataOutputStream(new BufferedOutputStream(Channels.newOutputStream(channel)))) {
                output.writeInt(FORMAT);
                writeUuid(output, metadata.id());
                writeUuid(output, metadata.playerId());
                byte[] name = metadata.playerName().getBytes(StandardCharsets.UTF_8);
                output.writeInt(name.length);
                output.write(name);
                output.writeLong(metadata.createdAt().getEpochSecond());
                output.writeInt(metadata.createdAt().getNano());
                byte[] reason = metadata.reason().name().getBytes(StandardCharsets.UTF_8);
                output.writeInt(reason.length);
                output.write(reason);
                output.writeInt(entry.contents.length);
                output.writeInt(checksum(entry.contents));
                output.write(entry.contents);
                output.flush();
                channel.force(true);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            forceDirectory(directory);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public List<Metadata> list(UUID playerId, LocalDate date) throws IOException {
        List<Metadata> result = new ArrayList<>();
        try (var snapshots = Files.newDirectoryStream(playerDirectory(playerId), "*" + EXTENSION)) {
            for (Path snapshot : snapshots) {
                String filename = snapshot.getFileName().toString();
                UUID id;
                try {
                    id = UUID.fromString(filename.substring(0, filename.length() - EXTENSION.length()));
                } catch (IllegalArgumentException invalidName) {
                    continue;
                }
                try (DataInputStream input = openSnapshot(snapshot)) {
                    Header header = readHeader(input, Files.size(snapshot), playerId, id);
                    long utcDay = Math.floorDiv(header.metadata().createdAt().getEpochSecond(), 86_400L);
                    if (date == null || date.toEpochDay() == utcDay) {
                        result.add(header.metadata());
                    }
                } catch (IOException invalidSnapshot) {
                    // Other snapshots remain browsable if an individual snapshot is damaged or cannot be opened.
                }
            }
        } catch (NoSuchFileException missingDirectory) {
            return List.of();
        }
        result.sort(Comparator.comparing(Metadata::createdAt).reversed().thenComparing(Metadata::id));
        return List.copyOf(result);
    }

    public Optional<Entry> load(UUID playerId, UUID id) throws IOException {
        Path file = snapshotPath(playerId, id);
        try (DataInputStream input = openSnapshot(file)) {
            Header header = readHeader(input, Files.size(file), playerId, id);
            byte[] contents = input.readNBytes(header.contentsLength());
            if (contents.length != header.contentsLength() || input.read() != -1 || checksum(contents) != header.checksum()) {
                throw new IOException("Corrupt inventory history payload: " + id);
            }
            return Optional.of(new Entry(header.metadata(), contents));
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        }
    }

    private static DataInputStream openSnapshot(Path file) throws IOException {
        if (!Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile()) {
            throw new IOException("Inventory history snapshot is not a regular file");
        }
        return new DataInputStream(new BufferedInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)));
    }

    private static void forceDirectory(Path directory) throws IOException {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
                channel.force(true);
            }
        }
    }

    private static Header readHeader(DataInputStream input, long fileSize, UUID playerId, UUID id) throws IOException {
        if (input.readInt() != FORMAT) {
            throw new IOException("Unknown inventory history format");
        }
        UUID storedId = readUuid(input);
        UUID storedPlayerId = readUuid(input);
        if (!storedId.equals(id) || !storedPlayerId.equals(playerId)) {
            throw new IOException("Inventory history ID mismatch");
        }
        try {
            byte[] name = readText(input, MAX_PLAYER_NAME_LENGTH * 4);
            String playerName = new String(name, StandardCharsets.UTF_8);
            long createdSecond = input.readLong();
            int createdNano = input.readInt();
            if (createdNano < 0 || createdNano >= 1_000_000_000) {
                throw new IOException("Invalid inventory history timestamp");
            }
            Instant createdAt = Instant.ofEpochSecond(createdSecond, createdNano);
            byte[] reasonName = readText(input, 64);
            Reason reason = Reason.valueOf(new String(reasonName, StandardCharsets.UTF_8));
            int length = input.readInt();
            int checksum = input.readInt();
            long headerLength = FIXED_HEADER_BYTES + name.length + reasonName.length;
            if (length <= 0 || length > MAX_CONTENTS_BYTES || fileSize != headerLength + length) {
                throw new IOException("Invalid inventory history payload size");
            }
            return new Header(new Metadata(id, playerId, playerName, createdAt, reason), length, checksum);
        } catch (IllegalArgumentException | DateTimeException invalidMetadata) {
            throw new IOException("Invalid inventory history metadata", invalidMetadata);
        }
    }

    private static byte[] readText(DataInputStream input, int limit) throws IOException {
        int length = input.readInt();
        if (length <= 0 || length > limit) {
            throw new IOException("Invalid inventory history text length");
        }
        byte[] bytes = new byte[length];
        input.readFully(bytes);
        return bytes;
    }

    private Path playerDirectory(UUID playerId) {
        return root.resolve(Objects.requireNonNull(playerId, "playerId").toString());
    }

    private Path snapshotPath(UUID playerId, UUID id) {
        return playerDirectory(playerId).resolve(Objects.requireNonNull(id, "id") + EXTENSION);
    }

    private static void writeUuid(DataOutputStream output, UUID value) throws IOException {
        output.writeLong(value.getMostSignificantBits());
        output.writeLong(value.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream input) throws IOException {
        return new UUID(input.readLong(), input.readLong());
    }

    private static int checksum(byte[] contents) {
        CRC32 checksum = new CRC32();
        checksum.update(contents);
        return (int) checksum.getValue();
    }
}
