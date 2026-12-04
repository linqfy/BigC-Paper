package dev.linqfy.bigCasares.modules.brainrot67;

import kr.toxicity.model.api.BetterModel;
import kr.toxicity.model.api.bukkit.platform.BukkitAdapter;
import kr.toxicity.model.api.platform.PlatformPlayer;
import kr.toxicity.model.api.tracker.EntityTracker;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.logging.Logger;

/**
 * Pone el modelo de BetterModel sobre el cuerpo de cada entidad, y el nombre arriba. El nombre es un TextDisplay montado
 * en el cuerpo porque Java no muestra el nametag de un mob invisible, y BetterModel lo deja invisible.
 */
final class FragmentModels {

    /** A quien se le muestra el modelo: a los de Bedrock no, que ven el mob vanilla (con el nombre arriba). */
    private final Predicate<UUID> showModelTo;
    private final Logger logger;
    private final Map<UUID, EntityTracker> trackers = new HashMap<>();
    private final Map<UUID, TextDisplay> names = new HashMap<>();
    private final Plugin plugin;
    private boolean warned;

    FragmentModels(Plugin plugin, Predicate<UUID> showModelTo) {
        this.plugin = plugin;
        this.showModelTo = showModelTo;
        this.logger = plugin.getLogger();
    }

    void attach(Entity body, FragmentMob mob) {
        if (trackers.containsKey(body.getUniqueId())) {
            showName(body, mob);
            return;
        }
        var renderer = BetterModel.model(mob.modelKey());
        if (renderer.isEmpty()) {
            if (!warned) {
                warned = true;
                logger.warning("Modelo de BetterModel no cargado: " + mob.modelKey()
                    + ". Las entidades de brainrot67 se ven como el mob vanilla.");
            }
            return;
        }
        EntityTracker tracker = renderer.get().getOrCreate(BukkitAdapter.adapt(body));
        restrictViewers(tracker);
        trackers.put(body.getUniqueId(), tracker);
        showName(body, mob);
    }

    void detach(UUID bodyId) {
        trackers.remove(bodyId);
        removeName(bodyId);
    }

    /**
     * Al morir se saca el nombre pero el modelo queda: BetterModel le pasa la animacion "death" y despues lo cierra.
     * Cerrarlo aca dejaria a la vista el mob vanilla mientras se muere.
     */
    void release(UUID bodyId) {
        detach(bodyId);
    }

    void close(UUID bodyId) {
        EntityTracker tracker = trackers.remove(bodyId);
        if (tracker != null) {
            tracker.close();
        }
        removeName(bodyId);
    }

    void closeAll() {
        for (EntityTracker tracker : trackers.values()) {
            tracker.close();
        }
        trackers.clear();
        names.values().forEach(Entity::remove);
        names.clear();
    }

    private void showName(Entity body, FragmentMob mob) {
        TextDisplay name = names.get(body.getUniqueId());
        if (name == null || !name.isValid()) {
            float above = (float) Math.max(0.0, mob.modelHeight() + 0.2 - body.getHeight());
            name = body.getWorld().spawn(body.getLocation(), TextDisplay.class, created -> {
                created.setPersistent(false);
                created.text(LegacyComponentSerializer.legacySection().deserialize(mob.displayName()));
                created.setBillboard(Display.Billboard.CENTER);
                created.setTransformation(new Transformation(new Vector3f(0.0f, above, 0.0f), new AxisAngle4f(),
                    new Vector3f(1.0f, 1.0f, 1.0f), new AxisAngle4f()));
            });
            names.put(body.getUniqueId(), name);
        }
        if (!body.getPassengers().contains(name)) {
            body.addPassenger(name);
        }
        // en Bedrock se ve el mob vanilla, que ya trae su nombre
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!showModelTo.test(player.getUniqueId())) {
                player.hideEntity(plugin, name);
            }
        }
    }

    private void removeName(UUID bodyId) {
        TextDisplay name = names.remove(bodyId);
        if (name != null) {
            name.remove();
        }
    }

    /**
     * {@code EntityTracker.spawnCondition} llego en BetterModel 3.5.0 y BigCasares compila contra 3.2.0: se llama si
     * el servidor lo tiene (como en Don Pollos). Sin el, todos ven el modelo.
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
