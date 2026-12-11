package dev.linqfy.bigCasares.modules.worldpacks;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * One-shot first-run setup for a brand-new season. The server reads world datapacks
 * before {@code POSTWORLD} plugins enable, so the first boot can only create a vanilla
 * world. Instead of deleting that world while it is open, this helper copies the freshly
 * installed datapacks into a sibling level directory and points {@code level-name} there.
 * The restart creates the new season with the packs already present, and the first
 * vanilla world is left untouched for the operator to delete.
 *
 * <p>It only acts when no player has ever joined and only once.</p>
 */
final class FirstRunWorldSetup {

    static final String STATE_FILE = "world-packs/first-run.json";
    private static final String DATAPACKS = "datapacks";
    private static final String LEVEL_SUFFIX = "-worldpacks";

    enum Status {
        NONE, PENDING, DONE, ABANDONED, FAILED
    }

    private record State(Status status, String oldLevel, String newLevel, String at) {
    }

    record Prepared(Path current, Path next) {
    }

    private final Path dataDirectory;
    private final Logger logger;
    private final Clock clock;

    FirstRunWorldSetup(Path dataDirectory, Logger logger, Clock clock) {
        this.dataDirectory = dataDirectory;
        this.logger = logger;
        this.clock = clock;
    }

    /** Copies the installed datapacks to a fresh sibling without selecting it. */
    Prepared stage(Path currentLevel, boolean packsReady) throws IOException {
        Path current = currentLevel.toAbsolutePath().normalize();
        State state = readState();
        Path newLevel;
        if (state.status() == Status.PENDING) {
            if (state.oldLevel().isBlank() || state.newLevel().isBlank()) {
                writeState(new State(Status.ABANDONED, current.toString(), "", clock.instant().toString()));
                return null;
            }
            Path previous = Path.of(state.newLevel()).toAbsolutePath().normalize();
            if (current.equals(previous)) {
                writeState(new State(Status.DONE, state.oldLevel(), state.newLevel(), clock.instant().toString()));
                return null;
            }
            if (previous.getParent() == null || !previous.getParent().equals(current.getParent())
                || !current.toString().equals(state.oldLevel()) || !isFresh(current)
                || Files.exists(previous.resolve("level.dat"))) {
                writeState(new State(Status.ABANDONED, state.oldLevel(), state.newLevel(),
                    clock.instant().toString()));
                return null;
            }
            if (!packsReady) return null;
            newLevel = previous;
            deleteTree(newLevel.resolve(DATAPACKS));
        } else {
            if (state.status() != Status.NONE || !packsReady || !isFresh(current)) {
                return null;
            }
            newLevel = siblingName(current);
            Files.createDirectory(newLevel);
            writeState(new State(Status.PENDING, current.toString(), newLevel.toString(),
                clock.instant().toString()));
        }
        try {
            copyTree(current.resolve(DATAPACKS), newLevel.resolve(DATAPACKS));
        } catch (IOException failure) {
            deleteTree(newLevel.resolve(DATAPACKS));
            throw failure;
        }
        return new Prepared(current, newLevel);
    }

    /** Selects a prepared level after the server thread confirms nobody is playing. */
    boolean activate(Prepared prepared) throws IOException {
        if (!isFresh(prepared.current()) || Files.exists(prepared.next().resolve("level.dat"))) return false;
        updateLevelName(prepared.current(), prepared.next());
        try {
            writeState(new State(Status.DONE, prepared.current().toString(), prepared.next().toString(),
                clock.instant().toString()));
        } catch (IOException failure) {
            logger.warning("[WorldPacks] Could not mark the first-run switch complete: " + failure.getMessage());
        }
        logger.warning("[WorldPacks] Fresh world: copied the packs to " + prepared.next()
            + " and set level-name; the restart will generate the new season there. "
            + "The pristine vanilla world remains at " + prepared.current() + ".");
        return true;
    }

    static boolean isFresh(Path levelDirectory) throws IOException {
        if (!Files.isRegularFile(levelDirectory.resolve("level.dat"))) {
            return false;
        }
        return !hasFiles(levelDirectory.resolve("playerdata"), ".dat")
            && !hasFiles(levelDirectory.resolve("stats"), ".json")
            && !hasFiles(levelDirectory.resolve("advancements"), ".json")
            && !hasFiles(levelDirectory.resolve("players/data"), ".dat")
            && !hasFiles(levelDirectory.resolve("players/stats"), ".json")
            && !hasFiles(levelDirectory.resolve("players/advancements"), ".json");
    }

    private Path siblingName(Path currentLevel) {
        Path parent = currentLevel.getParent();
        String name = currentLevel.getFileName().toString();
        Path candidate = parent.resolve(name + LEVEL_SUFFIX);
        if (!Files.exists(candidate)) {
            return candidate;
        }
        candidate = parent.resolve(name + LEVEL_SUFFIX + "-" + clock.millis());
        return candidate;
    }

    private void updateLevelName(Path currentLevel, Path newLevel) throws IOException {
        Path parent = currentLevel.getParent();
        Path properties = parent == null ? Path.of("server.properties") : parent.resolve("server.properties");
        if (!Files.isRegularFile(properties)) {
            throw new IOException("server.properties not found at " + properties);
        }
        String newName = newLevel.getFileName().toString();
        List<String> lines = Files.readAllLines(properties, StandardCharsets.UTF_8);
        boolean replaced = false;
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).trim().toLowerCase(Locale.ROOT).startsWith("level-name=")) {
                lines.set(index, "level-name=" + newName);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            lines.add("level-name=" + newName);
        }
        Path temporary = Files.createTempFile(properties.getParent(), "server-properties-", ".tmp");
        try {
            Files.write(temporary, lines, StandardCharsets.UTF_8);
            Files.move(temporary, properties, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void copyTree(Path source, Path destination) throws IOException {
        if (!Files.isDirectory(source)) {
            throw new IOException("Installed datapacks folder is missing: " + source);
        }
        List<Path> paths;
        try (Stream<Path> files = Files.walk(source)) {
            paths = files.toList();
        }
        for (Path path : paths) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("World switch cancelled");
            Path target = destination.resolve(source.relativize(path));
            if (Files.isDirectory(path)) {
                Files.createDirectories(target);
            } else {
                Files.createDirectories(target.getParent());
                Files.copy(path, target);
            }
        }
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException failure) {
            // Best effort: the level only contains a copy that was never started.
        }
    }

    private static boolean hasFiles(Path directory, String extension) throws IOException {
        if (!Files.isDirectory(directory)) {
            return false;
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.anyMatch(path -> Files.isRegularFile(path)
                && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(extension));
        }
    }

    private State readState() {
        Path file = dataDirectory.resolve(STATE_FILE);
        if (!Files.isRegularFile(file)) {
            return new State(Status.NONE, "", "", "");
        }
        try {
            JsonObject json = WorldPackJson.readObject(file);
            String status = text(json, "status");
            if (status == null) {
                return new State(Status.NONE, "", "", "");
            }
            return new State(Status.valueOf(status), text(json, "old-level"), text(json, "new-level"),
                text(json, "at"));
        } catch (IOException | IllegalArgumentException invalid) {
            return new State(Status.NONE, "", "", "");
        }
    }

    private void writeState(State state) throws IOException {
        if (state.status() == Status.NONE) {
            return;
        }
        Path file = dataDirectory.resolve(STATE_FILE);
        JsonObject json = new JsonObject();
        json.addProperty("status", state.status().name());
        json.addProperty("old-level", state.oldLevel());
        json.addProperty("new-level", state.newLevel());
        json.addProperty("at", state.at());
        WorldPackJson.write(file, json);
    }

    private static String text(JsonObject json, String key) {
        var value = json.get(key);
        return value == null || !value.isJsonPrimitive() ? "" : value.getAsString();
    }
}
