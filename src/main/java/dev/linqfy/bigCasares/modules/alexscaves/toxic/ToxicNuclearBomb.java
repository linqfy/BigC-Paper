package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import dev.linqfy.bigCasares.modules.alexscaves.core.mob.ModMobService;
import dev.linqfy.bigCasares.modules.model.JavaModelGateway;
import dev.linqfy.bigCasares.modules.model.JavaModelHandle;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Nuclear Bomb (mod {@code NuclearBombBlock} and {@code NuclearBombEntity}). Lit by flint and steel, a fire
 * charge, redstone power or a burning projectile, the block turns into a primed bomb that blows up after 280
 * ticks (14 seconds: {@link NukeSchedule}) as a size-9 nuclear explosion (three times the mod's). Shears used on the primed bomb defuse it and give the block back.
 *
 * <p>The mod's primed bomb is an entity that falls like TNT; here it stays where the block was, as an interaction
 * box for the shears wearing the BetterModel bomb {@value #MODEL} (baked from the mod's block model, with the mod's
 * shake-and-swell animation, by {@code tools/alexscaves/block_model_to_bbmodel.py}), which Bedrock players see too.
 * Without BetterModel it is a block display posed every tick by {@link NuclearBombPose}. Its chunk stays loaded until it blows up or is defused. If the chunk is unloaded
 * anyway (its world unloads) or the module shuts down, a primed bomb turns back into the (unlit) block instead
 * of being lost. A lit bomb is also kept in {@link NukeLedger} until its crater starts, so one lost to a crash, or
 * caught by a shutdown during the white screen or while waiting its turn, comes back unlit at the next start.
 */
public final class ToxicNuclearBomb implements Listener, Runnable, AutoCloseable {
    static final String BLOCK = "nuclear_bomb";
    static final int FUSE_TICKS = NukeSchedule.FUSE_TICKS;
    /** Played at the bomb when it is lit (heard from afar). */
    static final String ACTIVATION_SOUND = "alexscaves:nuclear_bomb_activation";
    /** Played to everyone on the server, whatever their world, when the alert starts. */
    static final String ALERT_SOUND = "alexscaves:nuclear_alert";
    /** BetterModel model of the primed bomb, and its fuse-long animation. */
    public static final String MODEL = "alexscaves_nuclear_bomb";
    static final String PRIMED_ANIMATION = "primed";

    private final ModMobService mobs;
    private final BlockData bomb;
    private final Map<UUID, Primed> primed = new HashMap<>();
    private boolean closed;
    /** How explosions reach these bombs (one instance, so it can be told apart when the module stops). */
    private final NuclearExplosion.BombField field = this::destroyNear;

    public ToxicNuclearBomb(ModMobService mobs, BlockData bomb) {
        this.mobs = mobs;
        this.bomb = bomb;
        NuclearExplosion.bombs(field);
        // Bombs lit when the server last stopped or crashed come back (worlds loaded later: onWorldLoad).
        mobs.tasks().run(() -> mobs.plugin().getServer().getWorlds().forEach(this::recover));
    }

    private static boolean contains(long[] positions, long position) {
        for (long existing : positions) {
            if (existing == position) {
                return true;
            }
        }
        return false;
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        recover(event.getWorld());
    }

    /**
     * Puts back, unlit, every bomb of the world still in {@link NukeLedger}: lit, but never blown up because the
     * server stopped or crashed first. Where something else now stands the bomb drops as an item instead.
     */
    private void recover(World world) {
        long[] pending = NukeLedger.read(mobs.plugin(), world);
        for (long packed : pending) {
            int x = NukeLedger.x(packed);
            int y = NukeLedger.y(packed);
            int z = NukeLedger.z(packed);
            // It leaves the ledger only once it is back: a stop before its chunk loads keeps it for the next start.
            world.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk -> {
                if (closed || !mobs.plugin().isEnabled() || !contains(NukeLedger.read(mobs.plugin(), world), packed)
                    || isPrimedAt(world, x, y, z)) {
                    // A bomb lit again on that spot meanwhile is the live one: its entry is its own.
                    return;
                }
                NukeLedger.remove(mobs.plugin(), world, x, y, z);
                Block block = world.getBlockAt(x, y, z);
                if (block.getType().isAir()) {
                    block.setBlockData(bomb, false);
                } else if (!isBomb(block)) {
                    mobs.createItem("ac_" + BLOCK, 1)
                        .ifPresent(item -> world.dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), item));
                }
            });
        }
        if (pending.length > 0) {
            mobs.plugin().getLogger().info("[AlexsCaves] " + pending.length + " bomba(s) nuclear(es) encendida(s) cuando "
                + "se apagó el servidor vuelven a su lugar en " + world.getName() + ".");
        }
    }

    private static final class Primed {
        /** The bomb block's corner. */
        final Location origin;
        /** The fallback body without BetterModel, else null. */
        final BlockDisplay display;
        /** The bomb's model, else null. */
        final JavaModelHandle model;
        final Interaction box;
        /** Its name in the alert: A1, A2... */
        final String label;
        /** Its chunk, kept loaded while the fuse burns: walking or teleporting away does not put the bomb out. */
        final NukeTickets.Held chunk;
        int ticks;

        Primed(Location origin, BlockDisplay display, JavaModelHandle model, Interaction box, String label,
               NukeTickets.Held chunk) {
            this.origin = origin;
            this.display = display;
            this.model = model;
            this.box = box;
            this.label = label;
            this.chunk = chunk;
        }
    }

    /** Not ignoreCancelled: module blocks deny the block use (see NoteBlockListener), which reads as cancelled. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onIgnite(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || block == null || event.getHand() == null || !isBomb(block)
            || event.useItemInHand() == Event.Result.DENY) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack held = player.getInventory().getItem(event.getHand());
        if (held.getType() != Material.FLINT_AND_STEEL && held.getType() != Material.FIRE_CHARGE) {
            return;
        }
        event.setCancelled(true);
        if (player.getGameMode() != GameMode.CREATIVE) {
            if (held.getType() == Material.FLINT_AND_STEEL) {
                player.getInventory().setItem(event.getHand(), held.damage(1, player));
            } else {
                held.setAmount(held.getAmount() - 1);
            }
        }
        prime(block);
    }

    @EventHandler(ignoreCancelled = true)
    public void onRedstone(BlockPhysicsEvent event) {
        Block block = event.getBlock();
        if (isBomb(block) && block.isBlockIndirectlyPowered()) {
            prime(block);
        }
    }

    /** A bomb placed against a powered block lights at once (mod {@code onPlace} with a neighbour signal). */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onPlace(BlockPlaceEvent event) {
        Block block = event.getBlockPlaced();
        mobs.tasks().run(() -> {
            if (isBomb(block) && block.isBlockIndirectlyPowered()) {
                prime(block);
            }
        });
    }

    @EventHandler
    public void onUnload(ChunkUnloadEvent event) {
        for (UUID box : Map.copyOf(primed).keySet()) {
            Primed bomb = primed.get(box);
            Location at = bomb.origin;
            if (at.getWorld() == event.getWorld() && at.getBlockX() >> 4 == event.getChunk().getX()
                && at.getBlockZ() >> 4 == event.getChunk().getZ()) {
                restore(box);
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurningProjectile(ProjectileHitEvent event) {
        Projectile projectile = event.getEntity();
        Block block = event.getHitBlock();
        if (block != null && projectile.getFireTicks() > 0 && isBomb(block)) {
            prime(block);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDefuse(PlayerInteractEntityEvent event) {
        Primed bomb = primed.get(event.getRightClicked().getUniqueId());
        Player player = event.getPlayer();
        ItemStack held = player.getInventory().getItem(event.getHand());
        if (bomb == null || held.getType() != Material.SHEARS) {
            return;
        }
        event.setCancelled(true);
        Location at = bomb.origin.clone();
        at.getWorld().playSound(at, "alexscaves:nuclear_bomb_defuse", SoundCategory.BLOCKS, 1.0f, 1.0f);
        if (NukeSchedule.FUSE_TICKS - bomb.ticks <= NukeSchedule.ALERT_TICKS_LEFT) {
            mobs.plugin().getServer().broadcastMessage("§aLa bomba nuclear " + bomb.label + " fue desactivada.");
        }
        mobs.createItem("ac_" + BLOCK, 1).ifPresent(item -> at.getWorld().dropItemNaturally(at.clone().add(0.5, 0.5, 0.5), item));
        if (player.getGameMode() != GameMode.CREATIVE) {
            player.getInventory().setItem(event.getHand(), held.damage(1, player));
        }
        remove(event.getRightClicked().getUniqueId());
    }

    @Override
    public void run() {
        Iterator<Map.Entry<UUID, Primed>> iterator = primed.entrySet().iterator();
        while (iterator.hasNext()) {
            Primed bomb = iterator.next().getValue();
            if (!bomb.box.isValid() || bomb.display != null && !bomb.display.isValid()) {
                // Removed by something else (/kill, an entity cleaner): it goes back to being the unlit block, as
                // on a chunk unload, rather than vanishing now and coming back at the next start.
                iterator.remove();
                putBack(bomb);
                discard(bomb);
                NukeTickets.release(mobs.plugin(), bomb.chunk);
                forget(bomb);
                continue;
            }
            bomb.ticks++;
            if (bomb.display != null) {
                // Mod NuclearBombRenderer: the bomb shakes and swells as the fuse burns (interpolated by the client).
                bomb.display.setInterpolationDelay(0);
                bomb.display.setInterpolationDuration(1);
                bomb.display.setTransformationMatrix(NuclearBombPose.matrix(bomb.ticks));
            }
            Location at = bomb.origin.clone();
            if (bomb.ticks % 10 == 0) {
                at.getWorld().spawnParticle(Particle.DUST, at.clone().add(0.5, 1.1, 0.5), 4, 0.3, 0.2, 0.3, 0,
                    new Particle.DustOptions(org.bukkit.Color.fromRGB(0x7F, 0xD1, 0x1B), 1.2f));
            }
            int left = FUSE_TICKS - bomb.ticks;
            for (String line : NukeSchedule.linesAt(left, bomb.label)) {
                mobs.plugin().getServer().broadcastMessage(line);
            }
            if (NukeSchedule.isAlert(left)) {
                for (Player player : mobs.plugin().getServer().getOnlinePlayers()) {
                    player.playSound(player, ALERT_SOUND, SoundCategory.MASTER, 1.0f, 1.0f);
                }
            }
            if (left <= 0) {
                discard(bomb);
                iterator.remove();
                // The alert is cut by the blast, so only the detonation is heard.
                stopSound(ALERT_SOUND);
                Location spot = at.clone();
                boolean waits = NuclearExplosion.detonateWithWarning(mobs, at.clone().add(0.5, 0.0, 0.5), NukeMath.BOMB_SIZE,
                    bomb.label,
                    () -> NukeLedger.remove(mobs.plugin(), spot.getWorld(), spot.getBlockX(), spot.getBlockY(), spot.getBlockZ()));
                if (waits) {
                    mobs.plugin().getServer().broadcastMessage("§cLa bomba nuclear " + bomb.label
                        + " va a explotar en cuanto termine otra de las que están explotando.");
                }
                NukeTickets.release(mobs.plugin(), bomb.chunk);
            }
        }
    }

    /** Turns the block into a primed bomb (mod {@code onCaughtFire}). */
    private void prime(Block block) {
        Location at = block.getLocation();
        block.setType(Material.AIR, false);
        Interaction box = at.getWorld().spawn(at.clone().add(0.5, 0, 0.5), Interaction.class, entity -> {
            entity.setInteractionWidth(1.0f);
            entity.setInteractionHeight(1.0f);
            entity.setPersistent(false);
        });
        JavaModelHandle model = model(box);
        BlockDisplay display = model != null ? null : at.getWorld().spawn(at, BlockDisplay.class, entity -> {
            entity.setBlock(bomb);
            entity.setPersistent(false);
            entity.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1f, 1f, 1f), new AxisAngle4f()));
            // Mod: drawn at full light whatever the light around it.
            entity.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
        });
        NukeLedger.add(mobs.plugin(), at.getWorld(), at.getBlockX(), at.getBlockY(), at.getBlockZ());
        primed.put(box.getUniqueId(), new Primed(at.clone(), display, model, box, NukeSerial.next(mobs.plugin(), at.getWorld()),
            NukeTickets.hold(mobs.plugin(), at.getWorld(), block.getX() >> 4, block.getZ() >> 4)));
        at.getWorld().playSound(at, Sound.ENTITY_TNT_PRIMED, SoundCategory.BLOCKS, 1.0f, 1.0f);
        at.getWorld().playSound(at, ACTIVATION_SOUND, SoundCategory.MASTER, 16.0f, 1.0f);
    }

    /**
     * A crater started near these primed bombs: they are gone, without blowing up or dropping, and chat says which
     * blast took them. Their own alert keeps playing only if another bomb's does.
     */
    private void destroyNear(Location center, int radius, String by) {
        long reach = (long) radius * radius;
        boolean destroyed = false;
        Iterator<Map.Entry<UUID, Primed>> iterator = primed.entrySet().iterator();
        while (iterator.hasNext()) {
            Primed bomb = iterator.next().getValue();
            Location middle = bomb.origin.clone().add(0.5, 0.0, 0.5);
            if (middle.getWorld() != center.getWorld() || middle.distanceSquared(center) > reach) {
                continue;
            }
            iterator.remove();
            discard(bomb);
            NukeTickets.release(mobs.plugin(), bomb.chunk);
            NukeLedger.remove(mobs.plugin(), bomb.origin.getWorld(), bomb.origin.getBlockX(), bomb.origin.getBlockY(),
                bomb.origin.getBlockZ());
            mobs.plugin().getServer().broadcastMessage(NukeSchedule.destroyedLine(bomb.label, by));
            destroyed = true;
        }
        if (destroyed && primed.isEmpty()) {
            // No bomb left burning: their activation and alert stop (the blast's own detonation goes on).
            stopSound(ACTIVATION_SOUND);
            stopSound(ALERT_SOUND);
        }
    }

    /** The bomb's model on its box, shaking and swelling for the whole fuse at full light; null without BetterModel. */
    private JavaModelHandle model(Interaction box) {
        JavaModelGateway models = mobs.models();
        if (models == null) {
            return null;
        }
        try {
            JavaModelHandle handle = models.attach(box, MODEL);
            models.animateOnce(handle, PRIMED_ANIMATION, null);
            models.brighten(handle, 15, 15, List.of("root"));
            return handle;
        } catch (RuntimeException missing) {
            return null;
        }
    }

    /** Removes the bomb's model, block display and box (the chunk ticket is released by the caller). */
    private void discard(Primed bomb) {
        if (bomb.model != null) {
            mobs.models().close(bomb.model);
        }
        if (bomb.display != null) {
            bomb.display.remove();
        }
        bomb.box.remove();
    }

    private void remove(UUID box) {
        Primed bomb = primed.remove(box);
        if (bomb != null) {
            // A bomb that will not blow up (defused or turned back into its block) falls silent.
            Location at = bomb.origin;
            stopSound(ACTIVATION_SOUND);
            stopSound(ALERT_SOUND);
            discard(bomb);
            NukeTickets.release(mobs.plugin(), bomb.chunk);
            // Defused or put back as a block: nothing left to recover.
            NukeLedger.remove(mobs.plugin(), bomb.origin.getWorld(), bomb.origin.getBlockX(), bomb.origin.getBlockY(),
                bomb.origin.getBlockZ());
        }
    }

    /** The bomb's sounds stop for everyone on the server (the alert is heard in every world). */
    private void stopSound(String sound) {
        for (Player player : mobs.plugin().getServer().getOnlinePlayers()) {
            player.stopSound(sound, SoundCategory.MASTER);
        }
    }

    private boolean isBomb(Block block) {
        return block.getType() == Material.NOTE_BLOCK && bomb.equals(block.getBlockData());
    }

    /** Turns the primed bombs back into blocks without exploding (module shutdown). */
    @Override
    public void close() {
        closed = true;
        NuclearExplosion.forgetBombs(field);
        for (UUID box : Map.copyOf(primed).keySet()) {
            restore(box);
        }
    }

    /** Puts the unlit block back where a primed bomb stands. */
    private void restore(UUID box) {
        Primed bomb = primed.get(box);
        if (bomb == null) {
            return;
        }
        putBack(bomb);
        remove(box);
    }

    /** The unlit block where the bomb stands, or its item if something else is there now. */
    private void putBack(Primed bomb) {
        Block block = bomb.origin.getBlock();
        if (block.getType().isAir()) {
            block.setBlockData(this.bomb, false);
        } else {
            mobs.createItem("ac_" + BLOCK, 1).ifPresent(item -> block.getWorld().dropItemNaturally(block.getLocation(), item));
        }
    }

    /** The bomb is settled (back as a block, defused or destroyed): nothing left to recover. */
    private void forget(Primed bomb) {
        NukeLedger.remove(mobs.plugin(), bomb.origin.getWorld(), bomb.origin.getBlockX(), bomb.origin.getBlockY(),
            bomb.origin.getBlockZ());
    }

    private boolean isPrimedAt(World world, int x, int y, int z) {
        for (Primed bomb : primed.values()) {
            if (bomb.origin.getWorld() == world && bomb.origin.getBlockX() == x && bomb.origin.getBlockY() == y
                && bomb.origin.getBlockZ() == z) {
                return true;
            }
        }
        return false;
    }
}
