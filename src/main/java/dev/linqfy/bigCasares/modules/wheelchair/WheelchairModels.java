package dev.linqfy.bigCasares.modules.wheelchair;

import kr.toxicity.model.api.BetterModel;
import kr.toxicity.model.api.animation.AnimationIterator;
import kr.toxicity.model.api.animation.AnimationModifier;
import kr.toxicity.model.api.bukkit.platform.BukkitAdapter;
import kr.toxicity.model.api.event.CreateEntityTrackerEvent;
import kr.toxicity.model.api.platform.PlatformPlayer;
import kr.toxicity.model.api.tracker.EntityTracker;
import kr.toxicity.model.api.tracker.ModelRotation;
import kr.toxicity.model.api.tracker.ModelScaler;
import kr.toxicity.model.api.tracker.TrackerModifier;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * El modelo de la silla y, mientras dura el backflip, el cuerpo del jugador girando con ella: un pasajero vanilla no
 * se puede inclinar, así que BetterModel lo reemplaza por su skin articulada y al terminar vuelve.
 */
final class WheelchairModels implements ChairModels {

    static final String CHAIR = "bigcasares_wheelchair";
    static final String RIDER = "bigcasares_wheelchair_rider";
    private static final String BACKFLIP = "backflip";
    private static final String HURT = "hurt";
    /** Margen después del final previsto del giro, por si el aviso de la animación no llega. */
    private static final long FLIP_GRACE_TICKS = 10L;

    /** A quién se le muestran los modelos: a los de Bedrock no, que ven el animal que la mueve. */
    private final Predicate<UUID> showModelTo;
    private final Logger logger;
    private final WheelchairSkins skins;
    private final FlipGhosts ghosts;
    private final Flips<EntityTracker> flips = new Flips<>();
    private boolean warned;

    WheelchairModels(Predicate<UUID> showModelTo, Logger logger, WheelchairSkins skins, FlipGhosts ghosts) {
        this.showModelTo = showModelTo;
        this.logger = logger;
        this.skins = skins;
        this.ghosts = ghosts;
    }

    @Override
    public void attach(Entity chair) {
        tracker(chair);
    }

    /**
     * BetterModel rearma solo los modelos guardados en la entidad (al cargar el chunk, al recargarse) sin pasar por
     * {@link #tracker}: acá se les vuelve a poner la configuración antes de que se muestren.
     */
    void onCreated(CreateEntityTrackerEvent event) {
        if (CHAIR.equals(event.tracker().name())) {
            configure(event.tracker());
        }
    }

    @Override
    public void hurt(Entity chair) {
        tracker(chair).ifPresent(tracker -> tracker.animate(HURT, AnimationModifier.DEFAULT_WITH_PLAY_ONCE));
    }

    @Override
    public void backflip(Entity chair, Player rider, float speed, long now) {
        AnimationModifier once = AnimationModifier.builder()
            .type(AnimationIterator.Type.PLAY_ONCE)
            .speed(speed)
            .build();
        tracker(chair).ifPresent(tracker -> tracker.animate(BACKFLIP, once));
        if (rider != null && !rider.isInvisible()) {
            long until = now + (long) Math.ceil(WheelchairJump.ANIMATION_TICKS / speed) + FLIP_GRACE_TICKS;
            flipRider(rider, once, until);
        }
    }

    private void flipRider(Player rider, AnimationModifier once, long until) {
        UUID id = rider.getUniqueId();
        // si no, getOrCreate devolvería el del giro anterior
        restoreRider(id);
        BetterModel.limb(RIDER).ifPresent(renderer -> skins.ready(rider).ifPresent(skin -> {
            EntityTracker tracker = renderer.getOrCreate(
                BukkitAdapter.adapt(rider), skin, TrackerModifier.DEFAULT, this::restrictViewers);
            EntityTracker previous = flips.start(id, tracker, until);
            if (previous != null && previous != tracker) {
                previous.close();
            }
            if (!tracker.animate(BACKFLIP, once, () -> finish(id, tracker))) {
                finish(id, tracker);
            }
        }));
    }

    @Override
    public void seated(Player rider) {
        skins.preload(rider);
    }

    @Override
    public void left(UUID rider) {
        restoreRider(rider);
        skins.forget(rider);
    }

    /** Vuelve a mostrar al jugador: se bajó, se fue o la silla se rompió en medio del giro. */
    @Override
    public void restoreRider(UUID rider) {
        EntityTracker tracker = flips.get(rider);
        if (tracker != null) {
            finish(rider, tracker);
        }
    }

    @Override
    public void restoreRiders() {
        flips.riders().forEach(this::restoreRider);
        ghosts.update(List.of());
    }

    @Override
    public void tick(long now) {
        flips.expire(now).forEach(EntityTracker::close);
        ghosts.update(flips.riders().stream()
            .map(Bukkit::getPlayer)
            .filter(Objects::nonNull)
            .map(Player::getName)
            .toList());
    }

    private void finish(UUID rider, EntityTracker tracker) {
        if (flips.finish(rider, tracker)) {
            tracker.close();
        }
    }

    @Override
    public void detach(Entity chair) {
        BetterModel.registry(BukkitAdapter.adapt(chair)).ifPresent(registry -> {
            // remove() también reescribe lo que BetterModel guardó en la entidad, así no lo rearma al cargarla
            registry.remove(CHAIR);
            if (registry.trackers().isEmpty()) {
                registry.close();
            }
        });
    }

    private Optional<EntityTracker> tracker(Entity chair) {
        var renderer = BetterModel.model(CHAIR);
        if (renderer.isEmpty() && !warned) {
            warned = true;
            logger.warning("[Wheelchair] Modelo de BetterModel no cargado: " + CHAIR);
        }
        // configure también sobre el que devuelve: puede ser uno que BetterModel rearmó sin nuestra configuración
        return renderer.map(model -> model.getOrCreate(BukkitAdapter.adapt(chair), TrackerModifier.DEFAULT,
            this::configure)).map(tracker -> {
                configure(tracker);
                return tracker;
            });
    }

    /** Idempotente: se puede aplicar cuantas veces haga falta. */
    private void configure(EntityTracker tracker) {
        // el animal está achicado para que el asiento quede a la altura justa; el modelo ya viene a escala
        tracker.scaler(ModelScaler.value(1.0F));
        // sin esto el cuerpo gira hacia donde avanza, y marcha atrás la silla se daría vuelta
        tracker.rotation(() -> new ModelRotation(0.0F, tracker.sourceEntity().yaw()));
        restrictViewers(tracker);
    }

    /**
     * {@code EntityTracker.spawnCondition} llegó en BetterModel 3.5.0 y BigCasares compila contra 3.2.0: se llama si
     * el servidor lo tiene. Sin él, todos ven el modelo.
     */
    private void restrictViewers(EntityTracker tracker) {
        Predicate<PlatformPlayer> condition = player -> showModelTo.test(player.uuid());
        try {
            tracker.getClass().getMethod("spawnCondition", Predicate.class).invoke(tracker, condition);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            // BetterModel sin spawnCondition
        }
    }
}
