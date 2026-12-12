package dev.linqfy.bigCasares.modules.brainrot67;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Hace aparecer las entidades raras cerca de los jugadores, les pone el modelo y las saca cuando nadie las ve. */
final class FragmentRuntime {

    static final long CLEANUP_PERIOD_TICKS = 200L;
    /** Clave que todos los modulos usan para que el escalado de mobs no toque a sus entidades. */
    private static final String CUSTOM_ENTITY_KEY = "custom_entity";
    private static final String CUSTOM_ENTITY_VALUE = "brainrot67";
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    private final FragmentSettings settings;
    private final FragmentPolicy policy;
    private final FragmentModels models;
    private final NamespacedKey mobKey;
    private final NamespacedKey customEntityKey;
    private final Map<UUID, LivingEntity> tracked = new HashMap<>();

    FragmentRuntime(Plugin plugin, FragmentSettings settings, FragmentModels models) {
        this.settings = settings;
        this.policy = new FragmentPolicy(settings);
        this.models = models;
        this.mobKey = new NamespacedKey(plugin, "fragment_mob");
        this.customEntityKey = new NamespacedKey(plugin, CUSTOM_ENTITY_KEY);
    }

    FragmentPolicy policy() {
        return policy;
    }

    Optional<FragmentMob> kind(Entity entity) {
        if (!(entity instanceof LivingEntity)) {
            return Optional.empty();
        }
        return FragmentMob.fromId(entity.getPersistentDataContainer().get(mobKey, PersistentDataType.STRING));
    }

    /** Engancha el modelo a una entidad nuestra que se acaba de cargar (o que ya estaba al recargar el plugin). */
    void track(Entity entity) {
        kind(entity).ifPresent(mob -> {
            // no se guarda con el chunk: al descargarse desaparece y no se acumulan por fuera de max-alive
            entity.setPersistent(false);
            tracked.put(entity.getUniqueId(), (LivingEntity) entity);
            models.attach(entity, mob);
        });
    }

    void forget(Entity entity) {
        if (tracked.remove(entity.getUniqueId()) != null) {
            models.detach(entity.getUniqueId());
        }
    }

    /** El creeper que explota no tiene animacion de muerte: el modelo se cierra ya. */
    void exploded(Entity entity) {
        tracked.remove(entity.getUniqueId());
        models.close(entity.getUniqueId());
    }

    void died(Entity entity) {
        tracked.remove(entity.getUniqueId());
        models.release(entity.getUniqueId());
    }

    boolean spawn(FragmentMob mob, Location at) {
        if (alive() >= settings.maxAlive()) {
            return false;
        }
        LivingEntity body = (LivingEntity) at.getWorld().spawn(at, mob.body().getEntityClass(), created -> {
            // va antes del CreatureSpawnEvent: asi el escalado de mobs no les cambia la vida
            created.getPersistentDataContainer().set(mobKey, PersistentDataType.STRING, mob.id());
            created.getPersistentDataContainer().set(customEntityKey, PersistentDataType.STRING, CUSTOM_ENTITY_VALUE);
            setUp((LivingEntity) created, mob);
        });
        if (!body.isValid()) {
            return false;
        }
        track(body);
        return true;
    }

    private void setUp(LivingEntity body, FragmentMob mob) {
        body.customName(LEGACY.deserialize(mob.displayName()));
        body.setCustomNameVisible(true);
        body.setRemoveWhenFarAway(false); // se van con cleanupTick, no con el despawn vanilla
        body.setCanPickupItems(false);
        AttributeInstance health = body.getAttribute(Attribute.MAX_HEALTH);
        if (health != null) {
            health.setBaseValue(settings.health());
            body.setHealth(settings.health());
        }
        if (body instanceof Ageable ageable) {
            ageable.setAdult();
        }
        if (body instanceof Animals animals) {
            animals.setBreed(false);
        }
        if (body instanceof Creeper creeper) {
            creeper.setPowered(false);
        }
        if (body instanceof Villager villager) {
            villager.setProfession(Registry.VILLAGER_PROFESSION.getOrThrow(NamespacedKey.minecraft("nitwit")));
            villager.setBreed(false);
            villager.setSilent(true);
        }
    }

    /** Cada jugador tira el dado; si sale, aparece una entidad al azar a su alrededor. */
    void spawnTick(Collection<? extends Player> players) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (Player player : players) {
            if (!eligible(player)) {
                continue;
            }
            if (!policy.shouldSpawn(alive(), nearby(player.getLocation(), settings.nearbyRadius()), random.nextDouble())) {
                continue;
            }
            Location spot = findSurface(player.getLocation(), random);
            if (spot != null) {
                spawn(FragmentPolicy.pick(random.nextDouble()), spot);
            }
        }
    }

    /** Saca las entidades que quedaron lejos de todos los jugadores, como el despawn de los mobs vanilla. */
    void cleanupTick() {
        Iterator<Map.Entry<UUID, LivingEntity>> iterator = tracked.entrySet().iterator();
        List<LivingEntity> gone = new ArrayList<>();
        while (iterator.hasNext()) {
            LivingEntity body = iterator.next().getValue();
            if (!body.isValid()) {
                iterator.remove();
                models.detach(body.getUniqueId());
            } else if (!playerWithin(body.getLocation(), settings.despawnRadius())) {
                iterator.remove();
                gone.add(body);
            } else {
                // si BetterModel todavia no tenia el modelo cuando aparecio, se engancha ahora
                kind(body).ifPresent(mob -> models.attach(body, mob));
            }
        }
        for (LivingEntity body : gone) {
            models.close(body.getUniqueId());
            body.remove();
        }
    }

    int alive() {
        int count = 0;
        for (LivingEntity body : tracked.values()) {
            if (body.isValid()) {
                count++;
            }
        }
        return count;
    }

    void shutdown() {
        models.closeAll();
        tracked.clear();
    }

    private boolean eligible(Player player) {
        GameMode mode = player.getGameMode();
        return !player.isDead() && (mode == GameMode.SURVIVAL || mode == GameMode.ADVENTURE)
            && allowedWorld(player.getWorld());
    }

    private boolean allowedWorld(World world) {
        if (settings.worlds().isEmpty()) {
            List<World> worlds = Bukkit.getWorlds();
            return !worlds.isEmpty() && worlds.getFirst().equals(world);
        }
        return settings.worlds().contains(world.getName());
    }

    private int nearby(Location at, double radius) {
        double limit = radius * radius;
        int count = 0;
        for (LivingEntity body : tracked.values()) {
            if (body.isValid() && body.getWorld().equals(at.getWorld()) && body.getLocation().distanceSquared(at) <= limit) {
                count++;
            }
        }
        return count;
    }

    private static boolean playerWithin(Location at, double radius) {
        double limit = radius * radius;
        for (Player player : at.getWorld().getPlayers()) {
            if (player.getLocation().distanceSquared(at) <= limit) {
                return true;
            }
        }
        return false;
    }

    /** Un bloque firme al aire libre entre min-distance y max-distance del jugador, o null. */
    private Location findSurface(Location around, ThreadLocalRandom random) {
        World world = around.getWorld();
        for (int attempt = 0; attempt < 12; attempt++) {
            double angle = random.nextDouble(Math.PI * 2.0);
            double radius = random.nextDouble(settings.minDistance(), settings.maxDistance() + 1.0E-6);
            int x = around.getBlockX() + (int) Math.round(Math.cos(angle) * radius);
            int z = around.getBlockZ() + (int) Math.round(Math.sin(angle) * radius);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            Block ground = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            if (!ground.getType().isSolid() || ground.isLiquid()) {
                continue;
            }
            Block feet = ground.getRelative(0, 1, 0);
            if (feet.isPassable() && !feet.isLiquid() && feet.getRelative(0, 1, 0).isPassable()) {
                return feet.getLocation().add(0.5, 0.0, 0.5);
            }
        }
        return null;
    }
}
