package dev.linqfy.bigCasares.modules.worldpacks;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installs the configured world packs as folders under {@code <level>/datapacks}.
 * Archives are cached by SHA-256, extracted into a staging folder, patched there, and
 * swapped into place; the previous installation is kept as a backup.
 *
 * <p>World-generation registries are read at startup, so a completed install only takes
 * effect after a restart. The marker written into each folder makes the next startup a
 * no-op.</p>
 */
public final class WorldPackInstaller {

    public static final String MARKER_FILE = ".bigcasares-worldpack.json";
    private static final int BACKUPS_KEPT = 2;
    private static final DateTimeFormatter BACKUP_NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    public enum Outcome {
        INSTALLED, UPDATED, REMOVED, UNCHANGED, SKIPPED, FAILED
    }

    public record PackResult(String id, Outcome outcome, Path directory, String detail) {
    }

    public record InstallReport(List<PackResult> results) {

        public InstallReport {
            results = List.copyOf(results);
        }

        public boolean changed() {
            return results.stream().anyMatch(result -> result.outcome() == Outcome.INSTALLED
                || result.outcome() == Outcome.UPDATED || result.outcome() == Outcome.REMOVED);
        }

        public boolean restartRequired() {
            return changed();
        }

        public List<PackResult> failures() {
            return results.stream().filter(result -> result.outcome() == Outcome.FAILED).toList();
        }

        public boolean readyForNewWorld(WorldPackSettings settings) {
            return !settings.enabledPacks().isEmpty()
                && failures().isEmpty()
                && settings.enabledPacks().stream().allMatch(id -> results.stream().anyMatch(result ->
                    id.equals(result.id()) && switch (result.outcome()) {
                        case INSTALLED, UPDATED, UNCHANGED -> true;
                        default -> false;
                    }));
        }
    }

    private final List<WorldPack> packs;
    private final WorldPackSettings settings;
    private final WorldPackDownloader downloader;
    private final WorldPackPatcher patcher;
    private final Clock clock;
    private final Logger logger;

    public WorldPackInstaller(
        List<WorldPack> packs,
        WorldPackSettings settings,
        WorldPackDownloader downloader,
        WorldPackPatcher patcher,
        Clock clock,
        Logger logger
    ) {
        this.packs = List.copyOf(packs);
        this.settings = Objects.requireNonNull(settings, "settings");
        this.downloader = Objects.requireNonNull(downloader, "downloader");
        this.patcher = Objects.requireNonNull(patcher, "patcher");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    public InstallReport install(Path levelDirectory, Path dataDirectory) {
        Objects.requireNonNull(levelDirectory, "levelDirectory");
        Objects.requireNonNull(dataDirectory, "dataDirectory");
        Path datapacks = levelDirectory.resolve("datapacks");
        Path cache = dataDirectory.resolve("world-packs/cache");
        Path stagingRoot = dataDirectory.resolve("world-packs/staging");
        Path backups = dataDirectory.resolve("world-packs/backups");
        List<PackResult> results = new ArrayList<>();
        List<Path> installed = new ArrayList<>();
        try {
            Files.createDirectories(datapacks);
            Files.createDirectories(cache);
            Files.createDirectories(stagingRoot);
        } catch (IOException failure) {
            results.add(new PackResult("world-packs", Outcome.FAILED, datapacks,
                "Could not create world-pack directories: " + failure.getMessage()));
            return new InstallReport(results);
        }

        for (WorldPack pack : packs) {
            if (Thread.currentThread().isInterrupted()) break;
            Path target = datapacks.resolve(pack.folder());
            if (!settings.enabled(pack.id())) {
                try {
                    if (Files.isRegularFile(target.resolve(MARKER_FILE))) {
                        backup(target, backups);
                        results.add(new PackResult(pack.id(), Outcome.REMOVED, target,
                            "disabled in world-packs.packs; previous install moved to backups"));
                    } else {
                        results.add(new PackResult(pack.id(), Outcome.SKIPPED, target,
                            "disabled in world-packs.packs"));
                    }
                } catch (IOException failure) {
                    results.add(new PackResult(pack.id(), Outcome.FAILED, target,
                        "Could not move disabled pack to backups: " + failure.getMessage()));
                }
                continue;
            }
            try {
                PackResult result = installOne(pack, target, cache, stagingRoot, backups);
                results.add(result);
                if (result.outcome() != Outcome.FAILED) {
                    installed.add(target);
                }
            } catch (IOException | RuntimeException failure) {
                logger.log(Level.SEVERE, "[WorldPacks] Could not install " + pack.id(), failure);
                results.add(new PackResult(pack.id(), Outcome.FAILED, target,
                    failure.getClass().getSimpleName() + ": " + failure.getMessage()));
            }
        }

        if (!Thread.currentThread().isInterrupted()) {
            try {
                patcher.mergeCommonMetadata(installed);
            } catch (IOException | RuntimeException failure) {
                logger.log(Level.WARNING, "[WorldPacks] Could not merge common worldgen metadata", failure);
                results.add(new PackResult("world-packs", Outcome.FAILED, datapacks, "Could not merge worldgen metadata"));
            }
        }
        return new InstallReport(results);
    }

    private PackResult installOne(
        WorldPack pack,
        Path target,
        Path cache,
        Path stagingRoot,
        Path backups
    ) throws IOException {
        String marker = marker(pack);
        if (Files.isRegularFile(target.resolve("pack.mcmeta")) && marker.equals(readMarker(target))) {
            return new PackResult(pack.id(), Outcome.UNCHANGED, target, "already installed");
        }

        Path archive = ensureArchive(pack, cache);
        Path staging = stagingRoot.resolve(pack.id() + "-" + UUID.randomUUID());
        try {
            extract(archive, staging);
            Path mcmeta = staging.resolve("pack.mcmeta");
            if (!Files.isRegularFile(mcmeta)) {
                throw new IOException("Archive has no pack.mcmeta at its root: " + archive);
            }
            patcher.patch(pack, staging);
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("World pack install cancelled");
            writeMarker(staging, marker, pack);
            boolean existed = Files.exists(target);
            if (existed) {
                backup(target, backups);
            }
            move(staging, target);
            return new PackResult(pack.id(), existed ? Outcome.UPDATED : Outcome.INSTALLED, target,
                existed ? "reinstalled and patched" : "installed and patched");
        } finally {
            deleteRecursively(staging);
        }
    }

    private Path ensureArchive(WorldPack pack, Path cache) throws IOException {
        Path archive = cache.resolve(pack.fileName());
        if (Files.isRegularFile(archive) && pack.sha256().equals(digest(archive))) {
            return archive;
        }
        if (Files.exists(archive)) {
            logger.warning("[WorldPacks] Cached " + pack.fileName() + " has the wrong SHA-256; fetching it again");
            Files.deleteIfExists(archive);
        }
        if (!settings.download()) {
            throw new IOException("Missing " + archive + " and world-packs.download is false; "
                + "place the official " + pack.fileName() + " there");
        }
        if (!pack.downloadable()) {
            throw new IOException("No official download URL configured for " + pack.id());
        }
        Path temporary = cache.resolve(pack.fileName() + ".part");
        try {
            logger.info("[WorldPacks] Downloading " + pack.fileName() + " from " + pack.downloadUrl());
            downloader.download(pack.downloadUrl(), temporary);
            String actual = digest(temporary);
            if (!pack.sha256().equals(actual)) {
                throw new IOException("SHA-256 mismatch for " + pack.fileName() + ": expected "
                    + pack.sha256() + ", got " + actual);
            }
            move(temporary, archive);
            if (pack.bytes() > 0 && Files.size(archive) != pack.bytes()) {
                logger.warning("[WorldPacks] " + pack.fileName() + " is " + Files.size(archive)
                    + " bytes, catalog says " + pack.bytes());
            }
            return archive;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void extract(Path archive, Path root) throws IOException {
        Files.createDirectories(root);
        Set<String> entries = new HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/');
                if (name.isBlank() || name.startsWith("/") || name.indexOf('\0') >= 0) {
                    throw new IOException("Unsafe archive entry: " + name);
                }
                if (!entries.add(name)) {
                    throw new IOException("Duplicate archive entry: " + name);
                }
                Path target = root.resolve(name).normalize();
                if (!target.startsWith(root.normalize())) {
                    throw new IOException("Archive entry escapes the datapack folder: " + name);
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(zip, target, StandardCopyOption.REPLACE_EXISTING);
                }
                zip.closeEntry();
            }
        }
    }

    private String marker(WorldPack pack) {
        return pack.sha256() + "|" + WorldPackPatcher.REVISION + "|" + settings.patchSignature();
    }

    private static String readMarker(Path target) {
        Path marker = target.resolve(MARKER_FILE);
        if (!Files.isRegularFile(marker)) {
            return null;
        }
        try {
            JsonObject json = WorldPackJson.readObject(marker);
            String source = text(json, "source-sha256");
            String revision = text(json, "patch-revision");
            String settings = text(json, "patch-settings");
            if (source == null || revision == null || settings == null) {
                return null;
            }
            return source + "|" + revision + "|" + settings;
        } catch (IOException invalid) {
            return null;
        }
    }

    private void writeMarker(Path target, String marker, WorldPack pack) throws IOException {
        String[] parts = marker.split("\\|", 3);
        JsonObject json = new JsonObject();
        json.addProperty("pack-id", pack.id());
        json.addProperty("file-name", pack.fileName());
        json.addProperty("source-sha256", parts[0]);
        json.addProperty("patch-revision", Integer.parseInt(parts[1]));
        json.addProperty("patch-settings", parts[2]);
        json.addProperty("installed-at", clock.instant().toString());
        WorldPackJson.write(target.resolve(MARKER_FILE), json);
    }

    private static String text(JsonObject object, String key) {
        var value = object.get(key);
        if (value == null || !value.isJsonPrimitive()) {
            return null;
        }
        return value.getAsString();
    }

    private void backup(Path target, Path backups) throws IOException {
        Files.createDirectories(backups);
        Path backup = backups.resolve(target.getFileName() + "-"
            + BACKUP_NAME.format(clock.instant().atZone(clock.getZone())));
        move(target, backup);
        pruneBackups(backups, target.getFileName().toString());
    }

    private static void pruneBackups(Path backups, String folder) throws IOException {
        List<Path> old;
        try (Stream<Path> files = Files.list(backups)) {
            old = files.filter(path -> path.getFileName().toString().startsWith(folder + "-"))
                .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                .toList();
        }
        for (int index = 0; index < old.size() - BACKUPS_KEPT; index++) {
            deleteRecursively(old.get(index));
        }
    }

    private static void move(Path source, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException fallback) {
            Files.move(source, target);
        }
    }

    static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> files = Files.walk(root)) {
            for (Path path : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    static String digest(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
    }
}
