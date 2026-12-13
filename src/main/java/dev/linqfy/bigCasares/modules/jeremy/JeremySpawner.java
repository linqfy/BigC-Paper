package dev.linqfy.bigCasares.modules.jeremy;

import dev.linqfy.bigCasares.platform.HostileSpawnRules;
import net.kyori.adventure.text.Component;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.entity.Spider;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Objects;
import java.util.Optional;
import java.util.Random;

/**
 * Spawns Jeremy, a two-wheeled robot drawn by BetterModel. The vanilla base is
 * a spider, shrunk by {@link #BODY_SCALE} to a 0.84 x 0.54 hitbox so Jeremy
 * fits in a single block (one wide, one high) like the robot it wears, and its
 * melee AI chases a forced target. The spider is silent (the runtime plays the
 * robot sounds) and is spawned without randomized data, so it never becomes a
 * jockey or receives the Hard-difficulty potion effects.
 */
final class JeremySpawner {
    /**
     * The spider's 1.4 x 0.9 hitbox times this stays well inside one block, so Jeremy goes through 1 x 1 gaps: a
     * spider climbs whatever it brushes, and at 0.98 wide any drift touched the edge of the gap.
     */
    static final double BODY_SCALE = 0.6;

    private final JeremySettings settings;
    private final JeremyIdentity identity;
    private final Random random = new Random();

    JeremySpawner(JeremySettings settings, JeremyIdentity identity) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.identity = Objects.requireNonNull(identity, "identity");
    }

    Optional<Spider> spawn(Player target, double powerScore) {
        if (!HostileSpawnRules.allowsMonsters(target.getWorld())) {
            return Optional.empty();
        }
        Optional<Location> location = findSpawnLocation(target);
        if (location.isEmpty()) {
            return Optional.empty();
        }
        Spider spider = target.getWorld().spawn(
            location.get(), Spider.class, CreatureSpawnEvent.SpawnReason.CUSTOM, false,
            spawned -> prepareBeforeSpawn(spawned, target)
        );
        if (!spider.isValid()) {
            // Another plugin cancelled the spawn.
            return Optional.empty();
        }
        normalizeAfterSpawn(spider, target, powerScore);
        target.getWorld().spawnParticle(Particle.POOF, spider.getLocation().add(0, 0.5, 0), 24, 0.6, 0.4, 0.6, 0.03);
        return Optional.of(spider);
    }

    /** A hidden spot between the configured distances, or a visible one when none is hidden. */
    Optional<Location> findSpawnLocation(Player target) {
        Location visibleFallback = null;
        World world = target.getWorld();
        int span = Math.max(0, settings.spawn().maxDistance() - settings.spawn().minDistance());
        for (int attempt = 0; attempt < settings.spawn().attempts(); attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = settings.spawn().minDistance() + random.nextDouble() * span;
            int x = (int) Math.floor(target.getLocation().getX() + Math.cos(angle) * distance);
            int z = (int) Math.floor(target.getLocation().getZ() + Math.sin(angle) * distance);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
            Location candidate = new Location(world, x + 0.5, y, z + 0.5);
            if (!safe(candidate)) {
                continue;
            }
            if (hiddenFrom(target, candidate)) {
                return Optional.of(candidate);
            }
            if (visibleFallback == null) {
                visibleFallback = candidate;
            }
        }
        return Optional.ofNullable(visibleFallback);
    }

    private static boolean safe(Location location) {
        Block feet = location.getBlock();
        Material below = feet.getRelative(BlockFace.DOWN).getType();
        // Jeremy fits in one block (BODY_SCALE), so a free block with a floor is enough, even in a one-wide corridor.
        return below.isSolid() && below != Material.MAGMA_BLOCK && feet.getType().isAir()
            && feet.getRelative(BlockFace.UP).getType().isAir();
    }

    private static boolean hiddenFrom(Player target, Location candidate) {
        Location eye = target.getEyeLocation();
        Vector direction = candidate.clone().add(0, 0.5, 0).toVector().subtract(eye.toVector());
        double distance = direction.length();
        if (distance <= 0.01) {
            return false;
        }
        RayTraceResult result = target.getWorld().rayTraceBlocks(eye, direction.normalize(), distance);
        return result != null && result.getHitBlock() != null;
    }

    private void prepareBeforeSpawn(Spider spider, Player target) {
        identity.mark(spider, target.getUniqueId());
        spider.customName(Component.text(settings.displayName()));
        spider.setCustomNameVisible(true);
        spider.setSilent(true);
        spider.setCanPickupItems(false);
        spider.setPersistent(true);
        spider.setRemoveWhenFarAway(false);
        spider.setAware(true);
        spider.setTarget(target);
    }

    private void normalizeAfterSpawn(Spider spider, Player target, double powerScore) {
        setBase(spider, Attribute.SCALE, BODY_SCALE);
        setBase(spider, Attribute.MOVEMENT_SPEED, settings.movement().effectiveSpeed());
        double health = settings.health().scaledHealth(powerScore);
        setBase(spider, Attribute.MAX_HEALTH, health);
        spider.setHealth(Math.min(health, Objects.requireNonNull(spider.getAttribute(Attribute.MAX_HEALTH)).getValue()));
        EntityEquipment equipment = spider.getEquipment();
        equipment.clear();
        spider.setTarget(target);
    }

    private static void setBase(Spider spider, Attribute attribute, double value) {
        AttributeInstance instance = spider.getAttribute(attribute);
        if (instance != null) {
            instance.setBaseValue(value);
        }
    }
}
