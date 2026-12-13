package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.modules.model.JavaModelGateway;
import dev.linqfy.bigCasares.modules.model.JavaModelHandle;
import dev.linqfy.bigCasares.platform.HostileSpawnRules;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Snowball;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Owns the Acid Rain mobs while they exist: spawning around players, the
 * BetterModel visual and its animations, the family abilities (spider leap,
 * zombie slam, skeleton acid shot), the melt at the end of the storm and the cleanup
 * of mobs left over from a restart. Decisions live in {@link AcidRainMobBrain}
 * and {@link AcidRainSpawnGate}; this class only reads and changes the world.
 */
final class AcidRainMobController {
    static final String SPIT_KEY = "acidrain_spit";
    private static final int TARGET_SEARCH_RADIUS = 16;
    private static final Particle.DustOptions ACID_DUST = new Particle.DustOptions(Color.fromRGB(0x9CFF2E), 1.3f);
    private static final Particle.DustOptions ACID_DUST_DARK = new Particle.DustOptions(Color.fromRGB(0x3E9A12), 1.6f);

    private final Plugin plugin;
    private final JavaModelGateway models;
    private final Supplier<AcidRainMobSettings> settings;
    private final Function<String, Sound> sounds;
    private final Random random = new Random();
    private final AcidRainSpawnGate spawnGate = new AcidRainSpawnGate();
    private final NamespacedKey spitKey;
    private final Map<UUID, Tracked> mobs = new LinkedHashMap<>();
    private java.util.function.Consumer<Location> meltListener = location -> { };
    /** Where a mob leaves acid on the ground: the spider's trail and death, a skeleton's glob. */
    private java.util.function.Consumer<Location> puddleListener = location -> { };
    /** Ticks between two puddles of a hunting acid spider's trail. */
    static final long TRAIL_TICKS = 70L;
    private long now;
    private long ambientTicks;

    AcidRainMobController(Plugin plugin, JavaModelGateway models, Supplier<AcidRainMobSettings> settings,
                          Function<String, Sound> sounds) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.models = Objects.requireNonNull(models, "models");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.sounds = Objects.requireNonNull(sounds, "sounds");
        this.spitKey = new NamespacedKey(AcidRainMobIdentity.NAMESPACE, SPIT_KEY);
    }

    /**
     * One mob cycle, every {@code cadence} game ticks. {@code pickType} is
     * the weighted family choice of {@link AcidRainMobSpawnService}.
     */
    void tick(long cadence, AcidRainSnapshot storm, int spawnAttempts, Supplier<AcidRainMobType> pickType) {
        now += cadence;
        pruneMissing();
        if (spawnAttempts > 0 && storm != null) {
            spawn(storm, spawnAttempts, pickType);
        }
        AcidRainMobTuning tuning = settings.get().tuning();
        for (Map.Entry<UUID, Tracked> entry : new ArrayList<>(mobs.entrySet())) {
            Entity entity = plugin.getServer().getEntity(entry.getKey());
            if (!(entity instanceof Mob mob) || !mob.isValid() || mob.isDead()) {
                continue;
            }
            Tracked tracked = entry.getValue();
            if (tracked.brain.melting()) {
                if (now >= tracked.meltEndsAt) {
                    finishMelt(mob);
                }
                continue;
            }
            if (tracked.brain.startMeltIfDue(now)) {
                startMelt(mob, tracked, tuning);
                continue;
            }
            if (tracked.brain.meltScheduled()) {
                // Waiting for its melt: keep it out of the fight (a slam task may have re-enabled the AI).
                pacify(mob);
                continue;
            }
            Player target = ensureTarget(mob);
            AcidRainMobBrain.Senses senses = target == null
                ? AcidRainMobBrain.Senses.none()
                : new AcidRainMobBrain.Senses(true, mob.getLocation().distance(target.getLocation()),
                    mob.isOnGround(), mob.hasLineOfSight(target));
            switch (tracked.brain.decide(now, senses, tuning)) {
                case LUNGE -> lunge(mob, tracked, target, tuning.lunge());
                case SLAM -> slam(mob, tracked, tuning.slam());
                case NONE -> { }
            }
            // The acid spider drips puddles behind it while it hunts.
            if (tracked.brain.type() == AcidRainMobType.CRAWLER && target != null && mob.isOnGround()
                && now - tracked.lastPuddle >= TRAIL_TICKS) {
                tracked.lastPuddle = now;
                puddleListener.accept(mob.getLocation());
            }
            updateLoop(mob, tracked, cadence);
        }
        ambient(storm, cadence);
    }

    /** Told where a mob leaves acid on the ground while alive (spider trail and death, spit). */
    void onPuddle(java.util.function.Consumer<Location> listener) {
        this.puddleListener = Objects.requireNonNull(listener, "listener");
    }

    /** The name players see: what the creature is and does. */
    static String displayName(AcidRainMobType type) {
        return switch (type) {
            case CRAWLER -> "Araña ácida";
            case BRUTE -> "Zombi corroído";
            case SPITTER -> "Escupidor";
        };
    }

    /** The family of a storm mob, or null. */
    AcidRainMobType typeOf(Entity entity) {
        Tracked tracked = entity == null ? null : mobs.get(entity.getUniqueId());
        return tracked == null ? null : tracked.brain.type();
    }

    /** Told where each storm mob finished melting (it leaves an acid puddle). */
    void onMelted(java.util.function.Consumer<Location> listener) {
        this.meltListener = Objects.requireNonNull(listener, "listener");
    }

    int activeCount() {
        pruneMissing();
        int count = 0;
        for (Tracked tracked : mobs.values()) {
            if (!tracked.brain.melting()) {
                count++;
            }
        }
        return count;
    }

    /**
     * The storm ended or was stopped: every mob stops fighting at once and
     * melts at its own moment inside the window. Nothing attacks once the
     * storm is over.
     */
    void meltAll(long windowTicks) {
        for (Map.Entry<UUID, Tracked> entry : mobs.entrySet()) {
            entry.getValue().brain.scheduleMelt(now, windowTicks, random);
            if (plugin.getServer().getEntity(entry.getKey()) instanceof Mob mob && mob.isValid()) {
                pacify(mob);
            }
        }
    }

    private static void pacify(Mob mob) {
        mob.setTarget(null);
        mob.setAware(false);
    }

    void onDeath(LivingEntity entity, AcidRainMobType type, List<ItemStack> drops,
                 Function<Integer, ItemStack> acidItem) {
        release(entity.getUniqueId());
        if (type == AcidRainMobType.CRAWLER) {
            // The spider bursts into a puddle.
            puddleListener.accept(entity.getLocation());
        }
        // Only the acid: no rotten flesh, bones, arrows or string from the vanilla bases.
        drops.clear();
        int amount = AcidRainMobDrops.rollAmount(settings.get().dropsFor(type), random);
        if (amount > 0) {
            ItemStack stack = acidItem.apply(amount);
            if (stack != null) {
                drops.add(stack);
            }
        }
        entity.getWorld().spawnParticle(Particle.DUST, entity.getLocation().add(0, 0.4, 0),
            14, 0.4, 0.2, 0.4, 0.0, ACID_DUST);
    }

    void onAttack(LivingEntity entity) {
        Tracked tracked = mobs.get(entity.getUniqueId());
        if (tracked != null && !tracked.brain.melting()) {
            playOnce(tracked, AcidRainMobAnimation.ATTACK);
        }
    }

    void onHurt(LivingEntity entity) {
        Tracked tracked = mobs.get(entity.getUniqueId());
        if (tracked != null && !tracked.brain.melting()) {
            playOnce(tracked, AcidRainMobAnimation.HURT);
        }
    }

    /** Tagged mobs this controller does not own (left from a restart or reload) are removed on load. */
    void onEntitiesLoaded(Collection<? extends Entity> entities) {
        for (Entity entity : entities) {
            if (entity instanceof LivingEntity && !mobs.containsKey(entity.getUniqueId())
                && AcidRainMobIdentity.isAcidRainMob(new BukkitAcidRainMobTagStore(entity.getPersistentDataContainer()))) {
                entity.remove();
            }
        }
    }

    /** Sweeps already loaded chunks once when the module starts. */
    void removeOrphans() {
        int removed = 0;
        for (World world : plugin.getServer().getWorlds()) {
            for (LivingEntity entity : world.getLivingEntities()) {
                if (!mobs.containsKey(entity.getUniqueId()) && AcidRainMobIdentity.isAcidRainMob(
                    new BukkitAcidRainMobTagStore(entity.getPersistentDataContainer()))) {
                    entity.remove();
                    removed++;
                }
            }
        }
        if (removed > 0) {
            plugin.getLogger().info("[AcidRain] Removed " + removed + " storm mobs left from a previous run.");
        }
    }

    /**
     * Replaces the spitter's arrow with an acid glob. Returns true when the
     * shot belongs to an Acid Rain spitter (the caller cancels the bow event).
     */
    boolean replaceShot(LivingEntity shooter, Vector arrowVelocity) {
        Tracked tracked = mobs.get(shooter.getUniqueId());
        if (tracked == null || tracked.brain.type() != AcidRainMobType.SPITTER) {
            return false;
        }
        AcidRainSpitSettings spit = settings.get().tuning().spit();
        boolean stormOver = tracked.brain.melting() || tracked.brain.meltScheduled();
        if (!spit.enabled() || stormOver) {
            // After the storm no shot is fired at all, acid or arrow.
            return stormOver;
        }
        Vector velocity = arrowVelocity.clone().multiply(0.85 * spit.speed());
        Snowball glob = shooter.launchProjectile(Snowball.class, velocity);
        glob.setItem(new ItemStack(Material.SLIME_BALL));
        glob.getPersistentDataContainer().set(spitKey, PersistentDataType.BYTE, (byte) 1);
        playOnce(tracked, AcidRainMobAnimation.SPIT);
        play(shooter.getLocation(), "ENTITY_LLAMA_SPIT", 0.9f, 0.6f);
        return true;
    }

    /** An acid glob landed: hurt and poison a living target, splash either way. */
    boolean onProjectileHit(Projectile projectile, Entity hit) {
        if (!projectile.getPersistentDataContainer().has(spitKey, PersistentDataType.BYTE)) {
            return false;
        }
        Location at = projectile.getLocation();
        at.getWorld().spawnParticle(Particle.DUST, at, 12, 0.3, 0.3, 0.3, 0.0, ACID_DUST);
        at.getWorld().spawnParticle(Particle.ITEM_SLIME, at, 6, 0.2, 0.2, 0.2, 0.05);
        play(at, "BLOCK_LAVA_EXTINGUISH", 0.5f, 1.6f);
        // The glob splashes into a puddle where it lands.
        puddleListener.accept(at.clone());
        if (hit instanceof LivingEntity living && !isAcidMob(living)) {
            AcidRainSpitSettings spit = settings.get().tuning().spit();
            Entity shooter = projectile.getShooter() instanceof Entity entity ? entity : null;
            living.damage(spit.damage(), shooter);
            if (spit.poisonTicks() > 0) {
                living.addPotionEffect(new PotionEffect(PotionEffectType.POISON, spit.poisonTicks(), 0, false, true, true));
            }
        }
        projectile.remove();
        return true;
    }

    boolean isTracked(Entity entity) {
        return entity != null && mobs.containsKey(entity.getUniqueId());
    }

    /** Removes every live storm mob: they are temporary and must not stay on disk. */
    void shutdown() {
        for (UUID id : new ArrayList<>(mobs.keySet())) {
            Entity entity = plugin.getServer().getEntity(id);
            release(id);
            if (entity != null && entity.isValid()) {
                entity.remove();
            }
        }
        mobs.clear();
        spawnGate.reset();
    }

    // ---- spawning --------------------------------------------------------------------------

    private void spawn(AcidRainSnapshot storm, int attempts, Supplier<AcidRainMobType> pickType) {
        AcidRainMobSettings current = settings.get();
        List<Player> candidates = new ArrayList<>();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            World world = player.getWorld();
            if (!storm.worlds().isAffected(world.getName())) {
                continue;
            }
            boolean allowed = HostileSpawnRules.allowsAmbientMonsters(world);
            if (spawnGate.shouldReport(world.getName(), allowed)) {
                plugin.getLogger().info("[AcidRain] No storm mobs in '" + world.getName()
                    + "': Peaceful difficulty or monster spawning is off.");
            }
            if (allowed && player.getGameMode() != GameMode.SPECTATOR) {
                candidates.add(player);
            }
        }
        if (candidates.isEmpty()) {
            return;
        }
        for (int index = 0; index < attempts; index++) {
            AcidRainMobType type = pickType.get();
            if (type != null) {
                spawnNear(candidates.get(random.nextInt(candidates.size())), type, current);
            }
        }
    }

    private void spawnNear(Player target, AcidRainMobType type, AcidRainMobSettings current) {
        Location spot = findSpot(target.getWorld(), target.getLocation(), current.tuning().minDistance(),
            Math.max(1, current.radius()));
        if (spot == null) {
            return;
        }
        AcidRainMobStats stats = current.tuning().statsFor(type);
        Mob mob;
        try {
            mob = spot.getWorld().spawn(spot, BukkitAcidRainMobFactory.entityClassFor(type),
                CreatureSpawnEvent.SpawnReason.CUSTOM, false,
                spawned -> BukkitAcidRainMobFactory.prepare(spawned, type, stats));
        } catch (RuntimeException failure) {
            plugin.getLogger().warning("[AcidRain] Failed to spawn " + type + ": " + failure.getMessage());
            return;
        }
        if (!mob.isValid()) {
            return;
        }
        // Its name shows when a player aims at it, so each creature can be told apart and learned.
        mob.customName(net.kyori.adventure.text.Component.text(displayName(type),
            net.kyori.adventure.text.format.TextColor.color(0x9CFF2E)));
        mob.setCustomNameVisible(false);
        Tracked tracked = new Tracked(new AcidRainMobBrain(type, now, random), mob.getLocation());
        mobs.put(mob.getUniqueId(), tracked);
        attachModel(mob, tracked);
        playOnce(tracked, AcidRainMobAnimation.SPAWN);
        spawnEffect(mob.getLocation());
        mob.setTarget(target);
    }

    private Location findSpot(World world, Location center, int minDistance, int radius) {
        for (int attempt = 0; attempt < 10; attempt++) {
            int[] offset = AcidRainSpawnGate.ringOffset(random, minDistance, radius);
            int x = center.getBlockX() + offset[0];
            int z = center.getBlockZ() + offset[1];
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            int y = world.getHighestBlockYAt(x, z) + 1;
            if (y <= world.getMinHeight() || y >= world.getMaxHeight() - 2) {
                continue;
            }
            Block ground = world.getBlockAt(x, y - 1, z);
            if (!ground.getType().isSolid() || Tag.LEAVES.isTagged(ground.getType())
                || ground.getType() == Material.MAGMA_BLOCK || !hasClearance(world, x, y, z)) {
                continue;
            }
            return new Location(world, x + 0.5, y, z + 0.5, random.nextFloat() * 360f, 0f);
        }
        return null;
    }

    private static boolean hasClearance(World world, int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!world.getBlockAt(x + dx, y, z + dz).isPassable()
                    || !world.getBlockAt(x + dx, y + 1, z + dz).isPassable()
                    || world.getBlockAt(x + dx, y, z + dz).isLiquid()) {
                    return false;
                }
            }
        }
        return true;
    }

    private void spawnEffect(Location location) {
        AcidRainMobSpawnEffectSettings effect = settings.get().spawnEffect();
        if (!effect.enabled()) {
            return;
        }
        World world = location.getWorld();
        int particles = effect.particles();
        if (particles > 0) {
            // A bubbling puddle the mob rises out of.
            world.spawnParticle(Particle.DUST, location.clone().add(0, 0.1, 0), particles * 2, 0.6, 0.05, 0.6, 0.0,
                ACID_DUST_DARK);
            world.spawnParticle(Particle.ITEM_SLIME, location.clone().add(0, 0.3, 0), particles, 0.4, 0.2, 0.4, 0.05);
        }
        AcidRainSoundSettings sound = effect.sound();
        if (sound.enabled()) {
            play(location, sound.sound(), sound.volume(), sound.pitch());
        }
    }

    // ---- per-mob behaviour -----------------------------------------------------------------

    /** Spiders turn neutral in daylight; storm mobs always look for a nearby player. */
    private Player ensureTarget(Mob mob) {
        if (mob.getTarget() instanceof Player current && eligibleTarget(current, mob.getWorld())) {
            return current;
        }
        Player nearest = null;
        double best = TARGET_SEARCH_RADIUS * (double) TARGET_SEARCH_RADIUS;
        for (Player player : mob.getWorld().getPlayers()) {
            if (!eligibleTarget(player, mob.getWorld())) {
                continue;
            }
            double distance = player.getLocation().distanceSquared(mob.getLocation());
            if (distance < best) {
                best = distance;
                nearest = player;
            }
        }
        if (nearest != null) {
            mob.setTarget(nearest);
        }
        return nearest;
    }

    private static boolean eligibleTarget(Player player, World world) {
        return player.isValid() && !player.isDead() && player.getWorld().equals(world)
            && (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE);
    }

    private void lunge(Mob mob, Tracked tracked, Player target, AcidRainLungeSettings lunge) {
        playOnce(tracked, AcidRainMobAnimation.LUNGE);
        play(mob.getLocation(), "ENTITY_SPIDER_AMBIENT", 1.0f, 1.3f);
        UUID id = mob.getUniqueId();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            Entity live = plugin.getServer().getEntity(id);
            Tracked still = mobs.get(id);
            if (!(live instanceof Mob leaping) || still == null || still.brain.melting()
                || still.brain.meltScheduled() || !target.isValid()) {
                return;
            }
            Vector toTarget = target.getLocation().toVector().subtract(leaping.getLocation().toVector()).setY(0);
            if (toTarget.lengthSquared() < 0.01) {
                return;
            }
            double horizontal = Math.min(1.4, 0.18 * toTarget.length()) * lunge.strength();
            leaping.setVelocity(toTarget.normalize().multiply(horizontal).setY(0.42 * lunge.strength()));
        }, 5L);
    }

    private void slam(Mob mob, Tracked tracked, AcidRainSlamSettings slam) {
        playOnce(tracked, AcidRainMobAnimation.SLAM);
        mob.setAware(false);
        play(mob.getLocation(), "ENTITY_RAVAGER_ROAR", 0.7f, 1.5f);
        UUID id = mob.getUniqueId();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            Entity live = plugin.getServer().getEntity(id);
            Tracked still = mobs.get(id);
            if (!(live instanceof Mob brute) || !brute.isValid() || still == null) {
                return;
            }
            if (still.brain.melting() || still.brain.meltScheduled()) {
                // The storm ended during the wind-up: no smash, and the brute stays out of the fight.
                return;
            }
            brute.setAware(true);
            Location center = brute.getLocation();
            World world = center.getWorld();
            world.spawnParticle(Particle.DUST, center.clone().add(0, 0.15, 0), 40, slam.radius() / 2, 0.05,
                slam.radius() / 2, 0.0, ACID_DUST);
            world.spawnParticle(Particle.BLOCK, center.clone().add(0, 0.1, 0), 30, slam.radius() / 2, 0.1,
                slam.radius() / 2, 0.1, center.clone().subtract(0, 1, 0).getBlock().getBlockData());
            play(center, "ITEM_MACE_SMASH_GROUND", 1.0f, 0.7f);
            for (Player player : world.getPlayers()) {
                double distance = player.getLocation().distance(center);
                if (distance > slam.radius() || !eligibleTarget(player, world)) {
                    continue;
                }
                player.damage(slam.damage(), brute);
                Vector push = player.getLocation().toVector().subtract(center.toVector()).setY(0);
                push = push.lengthSquared() < 0.01 ? new Vector(0, 0, 0) : push.normalize();
                player.setVelocity(player.getVelocity().add(push.multiply(slam.knockback()).setY(0.35)));
            }
        }, slam.windupTicks());
    }

    private void startMelt(Mob mob, Tracked tracked, AcidRainMobTuning tuning) {
        tracked.meltEndsAt = now + tuning.meltTicks();
        mob.setAware(false);
        mob.setTarget(null);
        mob.setInvulnerable(true);
        mob.setSilent(true);
        playOnce(tracked, AcidRainMobAnimation.MELT);
        play(mob.getLocation(), "BLOCK_LAVA_EXTINGUISH", 0.6f, 0.7f);
    }

    private void finishMelt(Mob mob) {
        Location at = mob.getLocation();
        at.getWorld().spawnParticle(Particle.DUST, at.clone().add(0, 0.1, 0), 24, 0.6, 0.05, 0.6, 0.0, ACID_DUST_DARK);
        at.getWorld().spawnParticle(Particle.SMOKE, at.clone().add(0, 0.2, 0), 8, 0.4, 0.1, 0.4, 0.01);
        release(mob.getUniqueId());
        mob.remove();
        meltListener.accept(at);
    }

    private void ambient(AcidRainSnapshot storm, long cadence) {
        AcidRainMobAmbientSettings ambient = settings.get().ambient();
        if (!ambient.enabled() || ambient.count() <= 0 || storm == null) {
            return;
        }
        ambientTicks += cadence;
        if (ambientTicks < ambient.intervalTicks()) {
            return;
        }
        ambientTicks = 0;
        Particle particle = parseParticle(ambient.particle());
        for (Map.Entry<UUID, Tracked> entry : mobs.entrySet()) {
            Entity entity = plugin.getServer().getEntity(entry.getKey());
            if (entity == null || !entity.isValid() || entry.getValue().brain.melting()) {
                continue;
            }
            Location at = entity.getLocation().add(0, entity.getHeight() * 0.6, 0);
            if (particle.getDataType() == Particle.DustOptions.class) {
                entity.getWorld().spawnParticle(particle, at, ambient.count(), 0.3, 0.3, 0.3, 0.0, ACID_DUST);
            } else if (particle.getDataType() == Void.class) {
                entity.getWorld().spawnParticle(particle, at, ambient.count(), 0.3, 0.3, 0.3, 0.0);
            }
        }
    }

    private static Particle parseParticle(String raw) {
        try {
            return Particle.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException failure) {
            return Particle.DUST;
        }
    }

    // ---- model and animations --------------------------------------------------------------

    private void attachModel(Mob mob, Tracked tracked) {
        AcidRainMobType type = tracked.brain.type();
        try {
            tracked.handle = models.attach(mob, AcidRainMobModels.modelKeyFor(type));
            models.scale(tracked.handle, AcidRainMobModels.scaleFor(type));
            setLoop(tracked, AcidRainMobAnimation.IDLE);
        } catch (RuntimeException failure) {
            tracked.handle = null;
            plugin.getLogger().warning("[AcidRain] Could not attach model to " + type + ": " + failure.getMessage());
        }
    }

    private void updateLoop(Mob mob, Tracked tracked, long cadence) {
        Location location = mob.getLocation();
        double speedSquared = 0.0;
        if (tracked.lastLocation != null && tracked.lastLocation.getWorld() == location.getWorld()) {
            double dx = location.getX() - tracked.lastLocation.getX();
            double dz = location.getZ() - tracked.lastLocation.getZ();
            speedSquared = (dx * dx + dz * dz) / (double) (cadence * cadence);
        }
        tracked.lastLocation = location;
        if (now >= tracked.lockedUntil) {
            setLoop(tracked, AcidRainMobAnimation.loopFor(speedSquared));
        }
    }

    private void playOnce(Tracked tracked, AcidRainMobAnimation animation) {
        if (tracked.handle == null || !animation.oneShot() || animation.clip() == null) {
            return;
        }
        tracked.lockedUntil = now + animation.lockTicks();
        tracked.loop = null;
        try {
            if (!models.animateOnce(tracked.handle, animation.clip(), () -> { })) {
                tracked.lockedUntil = 0L;
            }
        } catch (RuntimeException failure) {
            tracked.lockedUntil = 0L;
        }
    }

    private void setLoop(Tracked tracked, AcidRainMobAnimation animation) {
        if (tracked.handle == null || tracked.loop == animation) {
            return;
        }
        try {
            if (models.animate(tracked.handle, animation.clip())) {
                tracked.loop = animation;
            }
        } catch (RuntimeException failure) {
            tracked.loop = null;
        }
    }

    private void pruneMissing() {
        mobs.entrySet().removeIf(entry -> {
            Entity entity = plugin.getServer().getEntity(entry.getKey());
            if (entity == null || entity.isDead() || !entity.isValid()) {
                closeHandle(entry.getValue());
                return true;
            }
            return false;
        });
    }

    private void release(UUID id) {
        Tracked tracked = mobs.remove(id);
        if (tracked != null) {
            closeHandle(tracked);
        }
    }

    private void closeHandle(Tracked tracked) {
        if (tracked.handle != null) {
            try {
                models.close(tracked.handle);
            } catch (RuntimeException ignored) {
                // The tracker can already be gone together with its entity.
            }
            tracked.handle = null;
        }
    }

    private boolean isAcidMob(LivingEntity entity) {
        return AcidRainMobIdentity.isAcidRainMob(new BukkitAcidRainMobTagStore(entity.getPersistentDataContainer()));
    }

    private void play(Location location, String sound, float volume, float pitch) {
        Sound resolved = sounds.apply(sound);
        if (resolved != null && location.getWorld() != null) {
            location.getWorld().playSound(location, resolved, volume, pitch);
        }
    }

    private static final class Tracked {
        final AcidRainMobBrain brain;
        JavaModelHandle handle;
        AcidRainMobAnimation loop;
        long lockedUntil;
        long meltEndsAt = Long.MAX_VALUE;
        long lastPuddle = Long.MIN_VALUE / 2;
        Location lastLocation;

        Tracked(AcidRainMobBrain brain, Location lastLocation) {
            this.brain = brain;
            this.lastLocation = lastLocation;
        }
    }
}
