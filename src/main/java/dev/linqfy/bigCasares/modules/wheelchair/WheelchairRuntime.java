package dev.linqfy.bigCasares.modules.wheelchair;

import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Las sillas del mundo. Cada una es un chancho sin voluntad con el modelo encima: pone la física, los golpes y el
 * asiento, y el servidor lo mueve con las teclas del que está sentado. No es un caballo porque, con el modelo de
 * BetterModel puesto, el cliente no lo deja manejar.
 */
final class WheelchairRuntime {

    /** Clave que todos los módulos usan para no tocar las entidades de los demás. */
    static final String CUSTOM_ENTITY_KEY = "custom_entity";
    private static final double MAX_MOVE = 8.0;
    private static final double BODY_WIDTH = 0.7;
    private static final double BODY_HEIGHT = 0.8;

    private final NamespacedKey chairKey;
    private final NamespacedKey customEntityKey;
    private final Predicate<ItemStack> isItem;
    private final Supplier<ItemStack> drop;
    private final WheelchairSettings settings;
    private final ChairModels models;
    private final WheelchairPlatform platform;
    private final Logger logger;
    private final WheelchairHits hits = new WheelchairHits();
    /** Las sillas con alguien sentado y dónde estaban en el tick anterior. */
    private final Map<Pig, Vector> driven = new HashMap<>();
    /** Sillas que ya fallaron alguna vez al manejarse: se avisa una sola vez por silla. */
    private final Set<UUID> reported = new HashSet<>();

    WheelchairRuntime(NamespacedKey chairKey, NamespacedKey customEntityKey, Predicate<ItemStack> isItem,
                      Supplier<ItemStack> drop, WheelchairSettings settings, ChairModels models,
                      WheelchairPlatform platform, Logger logger) {
        this.chairKey = chairKey;
        this.customEntityKey = customEntityKey;
        this.isItem = isItem;
        this.drop = drop;
        this.settings = settings;
        this.models = models;
        this.platform = platform;
        this.logger = logger;
    }

    boolean isChair(Entity entity) {
        return entity instanceof Pig && entity.getPersistentDataContainer().has(chairKey, PersistentDataType.BYTE);
    }

    boolean isItem(ItemStack stack) {
        return isItem.test(stack);
    }

    /**
     * Coloca una silla si entra y ninguna protección lo impide. No descuenta el ítem.
     *
     * @param against el bloque donde se hizo clic
     */
    boolean place(Location at, Player player, Block against, BlockFace face, EquipmentSlot hand) {
        World world = at.getWorld();
        double half = BODY_WIDTH / 2.0;
        BoundingBox body = new BoundingBox(at.getX() - half, at.getY() + 0.01, at.getZ() - half,
            at.getX() + half, at.getY() + BODY_HEIGHT, at.getZ() + half);
        if (!platform.isClear(world, body) || !world.getNearbyEntities(body, this::isChair).isEmpty()) {
            platform.noRoom(player);
            return false;
        }
        Pig chair = world.spawn(at, Pig.class, this::setUp);
        if (!chair.isValid()) {
            return false; // otro plugin canceló el spawn
        }
        if (!platform.allowPlacement(chair, player, against, face, hand)) {
            chair.remove();
            return false;
        }
        platform.placed(at);
        return true;
    }

    private void setUp(Pig chair) {
        chair.getPersistentDataContainer().set(chairKey, PersistentDataType.BYTE, (byte) 1);
        chair.getPersistentDataContainer().set(customEntityKey, PersistentDataType.STRING, WheelchairItem.ID);
        chair.setCustomNameVisible(false);
        chair.setPersistent(true);
        chair.setRemoveWhenFarAway(false);
        chair.setAdult();
        chair.setBreed(false);
        chair.setSilent(true);
        chair.setCanPickupItems(false);
        prepare(chair);
    }

    private void prepare(Pig chair) {
        // sin objetivos propios no camina sola ni sigue zanahorias, pero la física anda igual
        chair.setAware(false);
        // cada golpe cuenta, como en un bote: sin el respiro que tienen los animales entre uno y otro
        chair.setMaximumNoDamageTicks(0);
        platform.dress(chair);
    }

    /** Una silla que se acaba de cargar (o que ya estaba al recargar el plugin). */
    void track(Entity entity) {
        if (isChair(entity) && entity.isValid()) {
            prepare((Pig) entity);
            models.attach(entity);
            if (!riders(entity).isEmpty()) {
                driven.put((Pig) entity, entity.getLocation().toVector());
            }
        }
    }

    void trackLoaded() {
        for (World world : platform.worlds()) {
            world.getEntitiesByClass(Pig.class).forEach(this::track);
        }
    }

    /** La silla salió del mundo: se rompió, se descargó su chunk o cambió de dimensión. */
    void forget(Entity chair) {
        hits.forget(chair.getUniqueId());
        driven.remove(chair);
        reported.remove(chair.getUniqueId());
        models.detach(chair);
    }

    void mount(Entity chair, Player player) {
        if (chair.isEmpty() && chair.addPassenger(player)) {
            models.seated(player);
            driven.put((Pig) chair, chair.getLocation().toVector());
        }
    }

    /** Un tick de todas las sillas con alguien sentado. Si una falla, las demás siguen. */
    void tick() {
        long now = platform.currentTick();
        models.tick(now);
        driven.keySet().removeIf(chair -> !chair.isValid() || riders(chair).isEmpty());
        driven.replaceAll((chair, previous) -> {
            try {
                return drive(chair, riders(chair).getFirst(), previous, now);
            } catch (RuntimeException failure) {
                if (reported.add(chair.getUniqueId())) {
                    logger.log(Level.WARNING, "[Wheelchair] No se pudo mover la silla " + chair.getUniqueId(), failure);
                }
                return previous;
            }
        });
    }

    /** @return dónde está ahora */
    private Vector drive(Pig chair, Player rider, Vector previous, long now) {
        Vector position = chair.getLocation().toVector();
        // lo que avanzó de verdad: la velocidad de la entidad ya viene frenada por la fricción del piso
        Vector moved = position.clone().subtract(previous).setY(chair.getVelocity().getY());
        if (moved.lengthSquared() > MAX_MOVE * MAX_MOVE) {
            moved = chair.getVelocity(); // la teletransportaron
        }
        Input input = rider.getCurrentInput();
        float yaw = rider.getLocation().getYaw();
        platform.face(chair, yaw);
        Vector velocity = WheelchairDrive.steer(moved, yaw,
            axis(input.isForward(), input.isBackward()), axis(input.isLeft(), input.isRight()),
            settings.speed(), chair.isOnGround());
        boolean jumping = input.isJump() && chair.isOnGround();
        if (jumping) {
            velocity.setY(settings.jumpStrength());
        }
        chair.setVelocity(velocity);
        if (jumping) {
            models.backflip(chair, rider, WheelchairJump.animationSpeed(settings.jumpStrength()), now);
            platform.jumped(chair.getLocation());
        }
        return position;
    }

    private static int axis(boolean positive, boolean negative) {
        return (positive ? 1 : 0) - (negative ? 1 : 0);
    }

    void dismounted(Entity rider) {
        models.restoreRider(rider.getUniqueId());
    }

    void left(Player player) {
        models.left(player.getUniqueId());
    }

    /** Un golpe. En creativo se rompe de una y no deja nada, como un bote. */
    void hit(Entity chair, double damage, boolean creative) {
        boolean broken = hits.hit(chair.getUniqueId(), damage, platform.currentTick());
        if (creative || broken) {
            breakChair(chair, !creative);
            return;
        }
        models.hurt(chair);
        platform.hurt(chair.getLocation());
    }

    private void breakChair(Entity chair, boolean dropItem) {
        World world = chair.getWorld();
        Location at = chair.getLocation();
        riders(chair).forEach(this::dismounted);
        models.detach(chair);
        chair.eject();
        chair.remove();
        platform.broke(at);
        if (dropItem) {
            world.dropItemNaturally(at, drop.get());
        }
    }

    private static List<Player> riders(Entity chair) {
        return chair.getPassengers().stream()
            .filter(Player.class::isInstance)
            .map(Player.class::cast)
            .toList();
    }

    void shutdown() {
        driven.clear();
        models.restoreRiders();
        for (World world : platform.worlds()) {
            world.getEntitiesByClass(Pig.class).stream().filter(this::isChair).forEach(models::detach);
        }
    }

    /** Para los tests: cuántas sillas se están manejando. */
    int drivenChairs() {
        return driven.size();
    }
}
