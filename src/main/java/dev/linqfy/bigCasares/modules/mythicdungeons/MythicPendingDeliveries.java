package dev.linqfy.bigCasares.modules.mythicdungeons;

import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Lo que el modulo le debe a un jugador que no estaba conectado: el Invocador de un jefe que desaparecio sin ser
 * derrotado, o su premio de un jefe que cayo. Se guarda en un archivo propio (escritura atomica: temporal y despues
 * {@code ATOMIC_MOVE}) y se entrega una sola vez, al entrar. Sin servidor.
 */
final class MythicPendingDeliveries {

    static final String FILE = "mythic-dungeons-pending.yml";

    enum Kind {
        /** El Invocador vuelve a quien lo uso. */
        SUMMONER,
        /** El premio (experiencia y botin) de un puesto del podio. */
        REWARD
    }

    /** Una entrega con id estable: el mismo id nunca se entrega dos veces. */
    record Delivery(UUID id, UUID playerId, Kind kind, MythicCulture culture, int placement, int xp,
                    List<MythicDungeonSettings.RewardItem> items) {

        Delivery {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(culture, "culture");
            items = List.copyOf(items);
        }

        static Delivery summoner(UUID playerId, MythicCulture culture) {
            return new Delivery(UUID.randomUUID(), playerId, Kind.SUMMONER, culture, 0, 0, List.of());
        }

        static Delivery reward(UUID playerId, MythicCulture culture, int placement, int xp,
                               List<MythicDungeonSettings.RewardItem> items) {
            return new Delivery(UUID.randomUUID(), playerId, Kind.REWARD, culture, placement, xp, items);
        }
    }

    private final Path file;
    private final Logger logger;
    private final Map<UUID, Delivery> pending = new LinkedHashMap<>();
    /**
     * Invocadores en garantia, por instancia de jefe: se guardan al invocar (antes de que la pelea pueda terminar)
     * y se sueltan o se descartan cuando termina. Ningun jefe sobrevive a un reinicio, asi que al cargar el archivo
     * los que quedaron (un crash en plena pelea) pasan a ser entregas normales.
     */
    private final Map<UUID, Delivery> escrow = new LinkedHashMap<>();
    /**
     * Garantias de una corrida anterior (un crash): no se sabe si el inventario sin el Invocador llego a guardarse.
     * Se resuelven cuando su jugador entra ({@link #reconcile}), con el recibo que se guardo junto con el debito.
     */
    private final Set<UUID> orphans = new HashSet<>();

    MythicPendingDeliveries(Path file, Logger logger) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath().normalize();
        this.logger = Objects.requireNonNull(logger, "logger");
        load();
    }

    synchronized void add(Delivery delivery) {
        pending.put(delivery.id(), Objects.requireNonNull(delivery, "delivery"));
        persist();
    }

    /** Guarda el Invocador de una pelea que empieza, para devolverlo si el servidor se cae antes de que termine. */
    synchronized void escrow(UUID bossInstanceId, Delivery delivery) {
        escrow.put(Objects.requireNonNull(bossInstanceId, "bossInstanceId"),
            Objects.requireNonNull(delivery, "delivery"));
        persist();
    }

    /** Termina la garantia de esa pelea y devuelve el Invocador que tenia (para entregarlo si no hubo derrota). */
    synchronized Optional<Delivery> settle(UUID bossInstanceId) {
        Delivery held = escrow.remove(bossInstanceId);
        if (held != null) {
            orphans.remove(bossInstanceId);
            persist();
        }
        return Optional.ofNullable(held);
    }

    /** Pasa el Invocador de la garantia a las entregas pendientes en una sola escritura. */
    synchronized Optional<Delivery> release(UUID bossInstanceId) {
        Delivery held = escrow.remove(bossInstanceId);
        if (held != null) {
            orphans.remove(bossInstanceId);
            pending.put(held.id(), held);
            persist();
        }
        return Optional.ofNullable(held);
    }

    /**
     * Resuelve las garantias huerfanas de un jugador que acaba de entrar. {@code receipts} son los recibos de debito
     * que trae su inventario guardado: si el de una garantia esta, el inventario sin el Invocador se guardo y se le
     * devuelve; si no, el inventario guardado todavia lo tiene y la garantia se descarta. Devuelve cuantas se devolvieron.
     */
    synchronized int reconcile(UUID playerId, Set<String> receipts) {
        int returned = 0;
        boolean changed = false;
        for (UUID boss : List.copyOf(orphans)) {
            Delivery held = escrow.get(boss);
            if (held == null || !held.playerId().equals(playerId)) {
                continue;
            }
            escrow.remove(boss);
            orphans.remove(boss);
            changed = true;
            if (receipts.contains(held.id().toString())) {
                pending.put(held.id(), held);
                returned++;
            }
        }
        if (changed) {
            persist();
        }
        return returned;
    }

    synchronized int escrowed() {
        return escrow.size();
    }

    synchronized List<Delivery> pending(UUID playerId) {
        return pending.values().stream().filter(delivery -> delivery.playerId().equals(playerId)).toList();
    }

    synchronized int size() {
        return pending.size();
    }

    /**
     * Saca la entrega para darla; {@code true} solo la primera vez (quien recibe {@code true} la entrega). Si no se
     * pudo guardar la baja, la entrega vuelve a quedar pendiente y devuelve {@code false}: darla igual la repetiria
     * despues de un reinicio, porque el archivo todavia la tiene.
     */
    synchronized boolean take(UUID deliveryId) {
        Delivery removed = pending.remove(deliveryId);
        if (removed == null) {
            return false;
        }
        if (!persist()) {
            pending.put(deliveryId, removed);
            return false;
        }
        return true;
    }

    private void load() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file.toFile());
        ConfigurationSection held = yaml.getConfigurationSection("escrow");
        if (held != null) {
            for (String rawBoss : held.getKeys(false)) {
                ConfigurationSection section = held.getConfigurationSection(rawBoss);
                try {
                    String rawId = Objects.requireNonNull(Objects.requireNonNull(section, "section").getString("id"), "id");
                    Delivery delivery = read(UUID.fromString(rawId), section);
                    UUID boss = UUID.fromString(rawBoss);
                    escrow.put(boss, delivery);
                    orphans.add(boss); // ningun jefe sobrevive a un reinicio

                } catch (RuntimeException invalid) {
                    logger.warning("[Mazmorras] Invocador en garantia invalido en " + FILE + " (" + rawBoss + "): "
                        + invalid.getMessage());
                }
            }
        }
        ConfigurationSection root = yaml.getConfigurationSection("pending");
        if (root != null) {
            readPending(root);
        }
    }

    private void readPending(ConfigurationSection root) {
        for (String rawId : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(rawId);
            try {
                Delivery delivery = read(UUID.fromString(rawId), Objects.requireNonNull(section, "section"));
                pending.put(delivery.id(), delivery);
            } catch (RuntimeException invalid) {
                logger.warning("[Mazmorras] Entrega pendiente invalida en " + FILE + " (" + rawId + "): "
                    + invalid.getMessage());
            }
        }
    }

    private static Delivery read(UUID id, ConfigurationSection section) {
        UUID player = UUID.fromString(Objects.requireNonNull(section.getString("player"), "player"));
        Kind kind = Kind.valueOf(Objects.requireNonNull(section.getString("kind"), "kind").toUpperCase(Locale.ROOT));
        MythicCulture culture = MythicCulture.byId(Objects.requireNonNull(section.getString("culture"), "culture"))
            .orElseThrow(() -> new IllegalArgumentException("cultura desconocida " + section.getString("culture")));
        List<MythicDungeonSettings.RewardItem> items = new ArrayList<>();
        for (String raw : section.getStringList("items")) {
            String[] parts = raw.split(":");
            Material material = Optional.ofNullable(Material.matchMaterial(parts[0]))
                .orElseThrow(() -> new IllegalArgumentException("material desconocido " + parts[0]));
            items.add(new MythicDungeonSettings.RewardItem(material, parts.length > 1 ? Integer.parseInt(parts[1]) : 1));
        }
        return new Delivery(id, player, kind, culture, section.getInt("placement"), section.getInt("xp"), items);
    }

    /** Guarda todo el estado (cada escritura es completa: una que falla se corrige con la siguiente). */
    private boolean persist() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, Delivery> held : escrow.entrySet()) {
            write(yaml, "escrow." + held.getKey(), held.getValue());
            yaml.set("escrow." + held.getKey() + ".id", held.getValue().id().toString());
        }
        for (Delivery delivery : pending.values()) {
            write(yaml, "pending." + delivery.id(), delivery);
        }
        return save(yaml);
    }

    private static void write(YamlConfiguration yaml, String path, Delivery delivery) {
        yaml.set(path + ".player", delivery.playerId().toString());
        yaml.set(path + ".kind", delivery.kind().name());
        yaml.set(path + ".culture", delivery.culture().id());
        if (delivery.kind() == Kind.REWARD) {
            yaml.set(path + ".placement", delivery.placement());
            yaml.set(path + ".xp", delivery.xp());
            yaml.set(path + ".items", delivery.items().stream()
                .map(item -> item.material().name() + ":" + item.amount()).toList());
        }
    }

    private boolean save(YamlConfiguration yaml) {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temporary, yaml.saveToString(), StandardCharsets.UTF_8);
            PlayerDataCheckpoint.forceFile(temporary);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException failure) {
            logger.log(Level.WARNING, "[Mazmorras] No se pudieron guardar las entregas pendientes en " + file, failure);
            return false;
        }
    }
}
