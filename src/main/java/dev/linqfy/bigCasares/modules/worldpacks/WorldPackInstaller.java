package dev.linqfy.bigCasares.modules.worldpacks;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installs the configured world packs as folders under {@code <level>/datapacks}.
 * Archives are cached by SHA-256, extracted into a staging folder, patched there, and
 * swapped into place; the previous installation is kept as a backup.
 *
 * <p>Packs sharing a folder are layered in catalog order. This is how Terratonic is
 * extracted over Terralith without depending on filesystem or {@code level.dat} order.
 * All-rights-reserved packs have {@code patchFiles=false}: they are installed exactly as
 * downloaded and never edited by the patcher.</p>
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
        List<Path> patchableRoots = new ArrayList<>();
        try {
            Files.createDirectories(datapacks);
            Files.createDirectories(cache);
            Files.createDirectories(stagingRoot);
        } catch (IOException failure) {
            results.add(new PackResult("world-packs", Outcome.FAILED, datapacks,
                "Could not create world-pack directories: " + failure.getMessage()));
            return new InstallReport(results);
        }

        Map<String, List<WorldPack>> enabled = new LinkedHashMap<>();
        Map<String, List<WorldPack>> disabled = new LinkedHashMap<>();
        for (WorldPack pack : packs) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            (settings.enabled(pack.id()) ? enabled : disabled)
                .computeIfAbsent(pack.folder(), ignored -> new ArrayList<>()).add(pack);
        }

        Set<String> enabledFolders = new HashSet<>(enabled.keySet());
        for (Map.Entry<String, List<WorldPack>> entry : enabled.entrySet()) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            List<WorldPack> layers = entry.getValue();
            Path target = datapacks.resolve(entry.getKey());
            WorldPack base = layers.stream().filter(pack -> !pack.overlay()).findFirst().orElse(null);
            if (base == null) {
                if (Files.isRegularFile(target.resolve(MARKER_FILE))) {
                    try {
                        backup(target, backups);
                    } catch (IOException failure) {
                        logger.log(Level.WARNING, "[WorldPacks] Could not remove stale overlay folder " + target, failure);
                    }
                }
                for (WorldPack layer : layers) {
                    results.add(new PackResult(layer.id(), Outcome.FAILED, target,
                        "overlay pack needs its base pack enabled"));
                }
                continue;
            }
            List<WorldPack> valid = new ArrayList<>();
            valid.add(base);
            for (WorldPack layer : layers) {
                if (!layer.overlay()) {
                    continue;
                }
                if (!layer.overlayOn().equals(base.id())) {
                    results.add(new PackResult(layer.id(), Outcome.FAILED, target,
                        "overlay targets " + layer.overlayOn() + " but base is " + base.id()));
                } else {
                    valid.add(layer);
                }
            }
            try {
                List<PackResult> installed = installGroup(valid, target, cache, stagingRoot, backups);
                results.addAll(installed);
                if (valid.stream().anyMatch(WorldPack::patchFiles)) {
                    patchableRoots.add(target);
                }
            } catch (IOException | RuntimeException failure) {
                logger.log(Level.SEVERE, "[WorldPacks] Could not install " + entry.getKey(), failure);
                for (WorldPack layer : valid) {
                    results.add(new PackResult(layer.id(), Outcome.FAILED, target,
                        failure.getClass().getSimpleName() + ": " + failure.getMessage()));
                }
            }
        }

        Set<String> removedFolders = new HashSet<>();
        for (Map.Entry<String, List<WorldPack>> entry : disabled.entrySet()) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            if (enabledFolders.contains(entry.getKey())) {
                for (WorldPack pack : entry.getValue()) {
                    results.add(new PackResult(pack.id(), Outcome.SKIPPED,
                        datapacks.resolve(entry.getKey()), "disabled in world-packs.packs"));
                }
                continue;
            }
            Path target = datapacks.resolve(entry.getKey());
            boolean removed = false;
            if (Files.isRegularFile(target.resolve(MARKER_FILE)) && removedFolders.add(entry.getKey())) {
                try {
                    backup(target, backups);
                    removed = true;
                } catch (IOException failure) {
                    results.add(new PackResult(entry.getValue().getFirst().id(), Outcome.FAILED, target,
                        "Could not move disabled pack to backups: " + failure.getMessage()));
                    continue;
                }
            }
            for (WorldPack pack : entry.getValue()) {
                results.add(new PackResult(pack.id(), removed ? Outcome.REMOVED : Outcome.SKIPPED, target,
                    removed ? "disabled; previous install moved to backups" : "disabled in world-packs.packs"));
            }
        }

        if (!Thread.currentThread().isInterrupted() && !patchableRoots.isEmpty()) {
            try {
                patcher.mergeCommonMetadata(patchableRoots);
            } catch (IOException | RuntimeException failure) {
                logger.log(Level.WARNING, "[WorldPacks] Could not merge common worldgen metadata", failure);
                results.add(new PackResult("world-packs", Outcome.FAILED, datapacks,
                    "Could not merge worldgen metadata"));
            }
        }
        return new InstallReport(results);
    }

    private List<PackResult> installGroup(
        List<WorldPack> layers,
        Path target,
        Path cache,
        Path stagingRoot,
        Path backups
    ) throws IOException {
        WorldPack base = layers.getFirst();
        String marker = groupMarker(layers) + "|" + WorldPackPatcher.REVISION + "|" + settings.patchSignature();
        if (Files.isRegularFile(target.resolve("pack.mcmeta")) && marker.equals(readMarker(target))) {
            return layers.stream()
                .map(layer -> new PackResult(layer.id(), Outcome.UNCHANGED, target, "already installed"))
                .toList();
        }

        List<Path> archives = new ArrayList<>();
        for (WorldPack layer : layers) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("World pack install cancelled");
            }
            archives.add(ensureArchive(layer, cache));
        }
        Path staging = stagingRoot.resolve(base.folder() + "-" + UUID.randomUUID());
        try {
            for (int index = 0; index < layers.size(); index++) {
                extract(archives.get(index), staging);
            }
            if (!Files.isRegularFile(staging.resolve("pack.mcmeta"))) {
                throw new IOException("Combined pack has no pack.mcmeta: " + target);
            }
            for (WorldPack layer : layers) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException("World pack install cancelled");
                }
                if (layer.patchFiles()) {
                    patcher.patch(layer, staging);
                }
            }
            writeMarker(staging, layers, marker);
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("World pack install cancelled");
            }
            boolean existed = Files.exists(target);
            if (existed) {
                backup(target, backups);
            }
            move(staging, target);
            Outcome outcome = existed ? Outcome.UPDATED : Outcome.INSTALLED;
            String detail = existed ? "reinstalled" : "installed";
            return layers.stream()
                .map(layer -> new PackResult(layer.id(), outcome, target, detail + " (" + layers.size() + " layer(s))"))
                .toList();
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
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException("World pack extraction cancelled");
                }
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

    private static String groupMarker(List<WorldPack> layers) {
        return layers.stream()
            .map(layer -> layer.id() + ":" + layer.sha256() + ":" + layer.patchFiles())
            .collect(Collectors.joining(","));
    }

    private static String readMarker(Path target) {
        Path marker = target.resolve(MARKER_FILE);
        if (!Files.isRegularFile(marker)) {
            return null;
        }
        try {
            JsonObject json = WorldPackJson.readObject(marker);
            String layers = text(json, "packs");
            String revision = text(json, "patch-revision");
            String settings = text(json, "patch-settings");
            if (layers == null || revision == null || settings == null) {
                return null;
            }
            return layers + "|" + revision + "|" + settings;
        } catch (IOException invalid) {
            return null;
        }
    }

    private void writeMarker(Path target, List<WorldPack> layers, String marker) throws IOException {
        String[] parts = marker.split("\\|", 2);
        JsonObject json = new JsonObject();
        json.addProperty("packs", parts[0]);
        json.addProperty("patch-revision", WorldPackPatcher.REVISION);
        json.addProperty("patch-settings", settings.patchSignature());
        json.addProperty("installed-at", clock.instant().toString());
        WorldPackJson.write(target.resolve(MARKER_FILE), json);
    }

    private static String text(JsonObject object, String key) {
        var value = object.get(key);
        return value == null || !value.isJsonPrimitive() ? null : value.getAsString();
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
