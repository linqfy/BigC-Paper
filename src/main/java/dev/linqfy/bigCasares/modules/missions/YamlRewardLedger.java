package dev.linqfy.bigCasares.modules.missions;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** {@link RewardLedger} in one YAML file, rewritten whole (through a temporary file) on every change. */
final class YamlRewardLedger implements RewardLedger {
    private final Path file;
    private final Logger logger;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    YamlRewardLedger(Path file, Logger logger) {
        this.file = file;
        this.logger = logger;
        load();
    }

    @Override
    public void record(Entry entry) {
        String key = key(entry);
        Entry previous = entries.put(key, entry);
        try {
            write();
        } catch (IOException failure) {
            if (previous == null) entries.remove(key);
            else entries.put(key, previous);
            throw new IllegalStateException("No se pudo guardar el cobro pendiente en " + file, failure);
        }
    }

    @Override
    public boolean settle(Entry entry) {
        String key = key(entry);
        Entry removed = entries.remove(key);
        if (removed == null) return true;
        try {
            write();
            return true;
        } catch (IOException failure) {
            entries.put(key, removed);
            logger.severe("No se pudo cerrar el cobro de " + entry.missionId() + " para " + entry.playerId() + " en "
                + file + "; queda en /misiones admin pagos: " + failure);
            return false;
        }
    }

    @Override
    public List<Entry> entries() {
        return List.copyOf(entries.values());
    }

    private void load() {
        if (!Files.exists(file)) return;
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | InvalidConfigurationException unreadable) {
            // Never overwrite what an admin still has to reconcile: keep the unreadable file aside and say where.
            Path aside = file.resolveSibling(file.getFileName() + ".ilegible-" + System.currentTimeMillis());
            try {
                Files.move(file, aside);
                logger.severe("No se pudo leer " + file + " (" + unreadable.getMessage() + "); se guardó como " + aside
                    + ". Revisá a mano los cobros de misiones que tenía.");
            } catch (IOException notMoved) {
                throw new IllegalStateException("No se pudo leer ni apartar " + file, notMoved);
            }
            return;
        }
        List<?> rows = yaml.getList("pending");
        boolean skipped = yaml.contains("pending") && rows == null;
        if (skipped) logger.severe("En " + file + ", \"pending\" no es una lista de cobros.");
        for (Object row : rows == null ? List.of() : rows) {
            try {
                if (!(row instanceof Map<?, ?> raw)) throw new IllegalArgumentException("no es un cobro");
                Entry entry = new Entry(
                    UUID.fromString(required(raw, "player")),
                    MissionScope.valueOf(required(raw, "scope")),
                    required(raw, "mission"),
                    String.valueOf(raw.get("title") == null ? raw.get("mission") : raw.get("title")),
                    Double.parseDouble(required(raw, "reward")),
                    Instant.parse(required(raw, "since")),
                    State.valueOf(required(raw, "state")),
                    raw.get("assignment") == null ? null : String.valueOf(raw.get("assignment")));
                entries.put(key(entry), entry);
            } catch (RuntimeException malformed) {
                skipped = true;
                logger.severe("Cobro pendiente ilegible en " + file + ": " + row + " (" + malformed.getMessage() + ")");
            }
        }
        if (skipped) {
            // The next change rewrites the file with only the entries read above: keep the original for the admin.
            Path copy = file.resolveSibling(file.getFileName() + ".ilegible-" + System.currentTimeMillis());
            try {
                Files.copy(file, copy);
            } catch (IOException notCopied) {
                throw new IllegalStateException("No se pudo copiar " + file + " antes de reescribirlo", notCopied);
            }
            logger.severe("Se guardó una copia de " + file + " como " + copy
                + ". Revisá a mano los cobros de misiones que no se pudieron leer.");
        }
    }

    /** A field every entry is written with: missing or blank means the entry is damaged. */
    private static String required(Map<?, ?> raw, String field) {
        Object value = raw.get(field);
        if (value == null || String.valueOf(value).isBlank()) throw new IllegalArgumentException("falta " + field);
        return String.valueOf(value);
    }

    private void write() throws IOException {
        List<Map<String, Object>> pending = new ArrayList<>();
        for (Entry entry : entries.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("player", entry.playerId().toString());
            row.put("scope", entry.scope().name());
            row.put("mission", entry.missionId());
            row.put("title", entry.title());
            row.put("reward", entry.reward());
            row.put("since", entry.since().toString());
            row.put("state", entry.state().name());
            if (entry.assignment() != null) row.put("assignment", entry.assignment());
            pending.add(row);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("pending", pending);
        Files.createDirectories(file.getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, yaml.saveToString(), StandardCharsets.UTF_8);
        try {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException notAtomic) {
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String key(Entry entry) {
        return entry.playerId() + "/" + entry.scope().name() + "/" + entry.missionId() + "/" + entry.assignment();
    }
}
