package dev.linqfy.bigCasares.modules.alexscaves.integration;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Which boss souls each player has already received: a player gets each boss's soul once, the first time they are
 * in its top three; after that that boss gives them no more. Saved before the soul is handed out (a failed save
 * gives nothing, so a crash cannot give the same soul twice).
 */
final class BossSoulLedger {
    static final String FILE = "alexscaves-boss-souls.yml";

    private final File file;
    private final Logger logger;
    private final Map<UUID, Set<String>> received = new HashMap<>();

    BossSoulLedger(File file, Logger logger) {
        this.file = file;
        this.logger = logger;
        load();
    }

    synchronized boolean has(UUID player, String bossId) {
        return received.getOrDefault(player, Set.of()).contains(bossId);
    }

    /**
     * Records that the player gets this boss's soul now. False when they already had it, or when the record could
     * not be saved (then they get nothing this time).
     */
    synchronized boolean claim(UUID player, String bossId) {
        if (player == null || bossId == null || has(player, bossId)) {
            return false;
        }
        received.computeIfAbsent(player, id -> new HashSet<>()).add(bossId);
        if (!save()) {
            received.get(player).remove(bossId);
            return false;
        }
        return true;
    }

    private void load() {
        if (!file.isFile()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        var section = yaml.getConfigurationSection("souls");
        if (section == null) {
            return;
        }
        for (String key : section.getKeys(false)) {
            try {
                received.put(UUID.fromString(key), new HashSet<>(section.getStringList(key)));
            } catch (IllegalArgumentException broken) {
                logger.warning("[AlexsCaves] Almas de jefes: se ignora una entrada inválida (" + key + ").");
            }
        }
    }

    /** Written to a temporary file that replaces the real one in a single move, keeping the previous one as a backup. */
    private boolean save() {
        YamlConfiguration yaml = new YamlConfiguration();
        received.forEach((player, bosses) -> yaml.set("souls." + player, List.copyOf(bosses)));
        try {
            File parent = file.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            File temp = new File(file.getPath() + ".tmp");
            yaml.save(temp);
            if (file.isFile()) {
                Files.copy(file.toPath(), new File(file.getPath() + ".bak").toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            try {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException failure) {
            logger.log(Level.WARNING, "[AlexsCaves] No se pudo guardar quién recibió almas de jefes", failure);
            return false;
        }
    }
}
