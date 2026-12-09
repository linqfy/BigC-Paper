package dev.linqfy.bigCasares.modules.jeremy;

import dev.linqfy.bigCasares.modules.model.JavaModelGateway;
import dev.linqfy.bigCasares.modules.model.JavaModelHandle;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Draws the current Jeremy with the BetterModel robot and keeps its animation
 * in step with what the runtime is doing. Everything here is cosmetic: a
 * missing model or animation logs once and leaves the vanilla spider visible.
 */
final class JeremyPresentation {
    private static final long MOTOR_INTERVAL_TICKS = 24L;

    private final JavaModelGateway models;
    private final JeremyModelSettings settings;
    private final Logger logger;
    private final Consumer<Location> motorSound;
    private UUID entityId;
    private JavaModelHandle handle;
    private JeremyAnimation loop;
    /** Cleared from BetterModel's end-of-animation callback. */
    private volatile long lockedUntilTick;
    private Location lastLocation;
    private long lastMotorTick = Long.MIN_VALUE;
    private boolean warned;

    JeremyPresentation(JavaModelGateway models, JeremyModelSettings settings, Logger logger,
                       Consumer<Location> motorSound) {
        this.models = Objects.requireNonNull(models, "models");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.motorSound = Objects.requireNonNull(motorSound, "motorSound");
    }

    void attach(LivingEntity jeremy) {
        release();
        entityId = jeremy.getUniqueId();
        lastLocation = jeremy.getLocation();
        if (!settings.enabled()) {
            return;
        }
        try {
            handle = models.attach(jeremy, JeremyModelSettings.MODEL_KEY);
            models.scale(handle, settings.scale());
            models.brighten(handle, 15, 15, JeremyModelSettings.GLOW_BONES);
            setLoop(JeremyAnimation.IDLE);
        } catch (RuntimeException failure) {
            handle = null;
            warnOnce("Could not attach the robot model: " + failure.getMessage());
        }
    }

    /** Called every runtime tick (2 game ticks) while Jeremy exists. */
    void tick(LivingEntity jeremy, JeremyPhase phase, boolean charging, long tick) {
        if (!jeremy.getUniqueId().equals(entityId)) {
            attach(jeremy);
        }
        Location now = jeremy.getLocation();
        double speedSquared = 0.0;
        if (lastLocation != null && lastLocation.getWorld() == now.getWorld()) {
            double dx = now.getX() - lastLocation.getX();
            double dz = now.getZ() - lastLocation.getZ();
            // The runtime ticks every 2 game ticks: halve the distance to get blocks per tick.
            speedSquared = (dx * dx + dz * dz) / 4.0;
        }
        lastLocation = now;
        JeremyAnimation wanted = JeremyAnimation.loopFor(phase, charging, speedSquared);
        if (wanted == JeremyAnimation.DRIVE && tick - lastMotorTick >= MOTOR_INTERVAL_TICKS) {
            lastMotorTick = tick;
            motorSound.accept(now);
        }
        if (tick >= lockedUntilTick) {
            setLoop(wanted);
        }
    }

    void playOnce(JeremyAnimation animation, long tick) {
        if (handle == null || !animation.oneShot()) {
            return;
        }
        lockedUntilTick = tick + animation.lockTicks();
        loop = null;
        try {
            models.animateOnce(handle, animation.key(), () -> lockedUntilTick = 0L);
        } catch (RuntimeException failure) {
            lockedUntilTick = 0L;
        }
    }

    void release() {
        if (handle != null) {
            try {
                models.close(handle);
            } catch (RuntimeException ignored) {
                // The tracker can already be gone together with its entity.
            }
        }
        handle = null;
        entityId = null;
        loop = null;
        lockedUntilTick = 0L;
        lastLocation = null;
    }

    private void setLoop(JeremyAnimation animation) {
        if (handle == null || animation == loop) {
            return;
        }
        try {
            if (models.animate(handle, animation.key())) {
                loop = animation;
            } else {
                warnOnce("The robot model has no '" + animation.key() + "' animation");
            }
        } catch (RuntimeException failure) {
            loop = null;
        }
    }

    private void warnOnce(String message) {
        if (!warned) {
            warned = true;
            logger.warning("[Jeremy] " + message + "; the vanilla spider stays visible.");
        }
    }
}
