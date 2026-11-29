package dev.linqfy.bigCasares.modules.legendary;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Immediate ownership journal and separately batched cooldowns. */
public final class LegendaryStateStore {
    private final Path path;
    private final Map<String, String> values = new LinkedHashMap<>();
    private final Path cooldownPath;
    private final Map<String, String> cooldowns = new ConcurrentHashMap<>();
    private final AtomicLong cooldownVersion = new AtomicLong();
    private long savedCooldownVersion;
    private boolean writeFailed;
    private boolean closed;

    public LegendaryStateStore(Path path) throws IOException {
        this.path = path;
        cooldownPath = path.resolveSibling(path.getFileName() + ".cooldowns");
        values.putAll(read(path));
        if (Files.exists(cooldownPath)) {
            cooldowns.putAll(read(cooldownPath));
        } else {
            values.forEach((key, value) -> {
                if (key.startsWith("cooldown.")) cooldowns.put(key, value);
            });
            if (!cooldowns.isEmpty()) {
                cooldownVersion.incrementAndGet();
                flushCooldowns();
            }
        }
        values.keySet().removeIf(key -> key.startsWith("cooldown."));
    }

    static Map<String, String> read(Path path) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        if (Files.exists(path)) {
            Properties properties = new Properties();
            try (var input = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                properties.load(input);
            }
            properties.forEach((key, value) -> result.put(key.toString(), value.toString()));
        }
        return result;
    }

    public Map<String, String> snapshot() {
        return Map.copyOf(values);
    }

    public String get(String key) {
        return values.get(key);
    }

    public void put(String key, String value) throws IOException {
        if (!writeFailed && java.util.Objects.equals(values.get(key), value)) return;
        putAll(java.util.Collections.singletonMap(key, value));
    }

    /** Related progress changes commit together, including removals represented by null. */
    void putAll(Map<String, String> changes) throws IOException {
        if (writeFailed)
            throw new IOException(
                    "El diario necesita recuperarse antes de aceptar nuevas transacciones.");
        Map<String, String> next = new LinkedHashMap<>(values);
        changes.forEach((key, value) -> {
            if (value == null) next.remove(key);
            else next.put(key, value);
        });
        if (next.equals(values)) return;
        try {
            persist(path, next, () -> {
                values.clear();
                values.putAll(next);
            });
        } catch (IOException failure) {
            writeFailed = true;
            throw failure;
        }
    }

    public long remaining(UUID player, LegendaryWeapon weapon, long now) {
        String value = cooldowns.get(cooldownKey(player, weapon));
        return value == null ? 0 : Math.max(0, Long.parseLong(value) - now);
    }

    public boolean beginCooldown(UUID player, LegendaryWeapon weapon, long now) throws IOException {
        if (remaining(player, weapon, now) > 0) {
            return false;
        }
        recordCooldown(
                cooldownKey(player, weapon),
                Long.toString(Math.addExact(now, LegendaryWeapon.COOLDOWN_MILLIS)));
        return true;
    }

    public long remaining(UUID player, LegendaryWeapon weapon, boolean secondary, long now) {
        String current = cooldowns.get(cooldownKey(player, weapon) + (secondary ? ".secondary" : ".primary"));
        return Math.max(
                remaining(player, weapon, now),
                current == null ? 0 : Math.max(0, Long.parseLong(current) - now));
    }

    public boolean beginCooldown(
            UUID player, LegendaryWeapon weapon, boolean secondary, long now, long duration)
            throws IOException {
        if (duration <= 0) throw new IllegalArgumentException("Invalid cooldown");
        if (remaining(player, weapon, secondary, now) > 0) return false;
        recordCooldown(
                cooldownKey(player, weapon) + (secondary ? ".secondary" : ".primary"),
                Long.toString(Math.addExact(now, duration)));
        return true;
    }

    public synchronized void resetCooldowns(UUID player) throws IOException {
        Map<String, String> next = new LinkedHashMap<>(cooldowns);
        if (!next.keySet().removeIf(key -> key.startsWith("cooldown." + player + "."))) return;
        persist(cooldownPath, next, () -> {
            cooldowns.clear();
            cooldowns.putAll(next);
            cooldownVersion.incrementAndGet();
        });
        savedCooldownVersion = cooldownVersion.get();
    }

    private void recordCooldown(String key, String expiry) throws IOException {
        if (writeFailed)
            throw new IOException(
                    "El diario necesita recuperarse antes de aceptar nuevas transacciones.");
        cooldowns.put(key, expiry);
        cooldownVersion.incrementAndGet();
    }

    synchronized void flushCooldowns() throws IOException {
        if (closed) return;
        long version = cooldownVersion.get();
        if (version == savedCooldownVersion) return;
        // Casts keep updating the concurrent map. If one races this snapshot,
        // its version remains pending for the next flush.
        persist(cooldownPath, new LinkedHashMap<>(cooldowns), () -> {});
        savedCooldownVersion = version;
    }

    synchronized void closeCooldowns() throws IOException {
        try {
            flushCooldowns();
        } finally {
            closed = true;
        }
    }

    long abilityRemaining(UUID player, LegendaryElementalSkill skill, long now) {
        String current = cooldowns.get(cooldownKey(player, skill.weapon) + "." + skill.id);
        return Math.max(
                remaining(player, skill.weapon, now),
                current == null ? 0 : Math.max(0, Long.parseLong(current) - now));
    }

    boolean beginAbilityCooldown(
            UUID player, LegendaryElementalSkill skill, long now, long duration)
            throws IOException {
        if (duration <= 0) throw new IllegalArgumentException("Invalid cooldown");
        if (abilityRemaining(player, skill, now) > 0) return false;
        recordCooldown(
                cooldownKey(player, skill.weapon) + "." + skill.id,
                Long.toString(Math.addExact(now, duration)));
        return true;
    }

    private static String cooldownKey(UUID player, LegendaryWeapon weapon) {
        return "cooldown." + player + "." + weapon.abilityId;
    }

    private static void persist(Path path, Map<String, String> next, Runnable onRename) throws IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        Properties properties = new Properties();
        properties.putAll(next);
        java.io.StringWriter writer = new java.io.StringWriter();
        properties.store(writer, "BigCasares Legendary Weapons");
        Path temporary =
                Files.createTempFile(path.toAbsolutePath().getParent(), "legendary-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = StandardCharsets.UTF_8.encode(writer.toString());
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            Files.move(
                    temporary,
                    path,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            // Reflect the committed rename even if directory fsync fails.
            onRename.run();
            LegendaryDurability.forceDirectory(path.toAbsolutePath().getParent());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
