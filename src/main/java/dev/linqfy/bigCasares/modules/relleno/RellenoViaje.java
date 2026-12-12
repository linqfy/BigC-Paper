package dev.linqfy.bigCasares.modules.relleno;

import dev.linqfy.bigCasares.platform.ClientPlatform;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Fumarse un porro: muchas náuseas y, en Java, caras que aparecen y tiemblan en la pantalla un rato. Bedrock no tiene
 * la fuente con las caras: ahí son solo las náuseas.
 */
final class RellenoViaje implements Listener {

    static final Key FONT = Key.key(RellenoItem.NAMESPACE, "caras");

    private final RellenoItems items;
    private final RellenoViajeSettings settings;
    private final Function<UUID, ClientPlatform> platforms;
    /** Pone los efectos del porro; afuera de los tests es {@link #effects}. */
    private final BiConsumer<Player, RellenoViajeSettings> effects;
    /** Muestra un título; afuera de los tests es {@code Player#showTitle}. */
    private final BiConsumer<Player, Title> titles;
    /** Jugador -> tick en que se termina su viaje de caras. */
    private final Map<UUID, Integer> trips = new HashMap<>();
    private int tick;

    RellenoViaje(RellenoItems items, RellenoViajeSettings settings, Function<UUID, ClientPlatform> platforms,
                 BiConsumer<Player, RellenoViajeSettings> effects, BiConsumer<Player, Title> titles) {
        this.items = items;
        this.settings = settings;
        this.platforms = platforms;
        this.effects = effects;
        this.titles = titles;
    }

    /** Náuseas, lentitud y hambre, cada una a su nivel (0 la saltea) y todas con la misma duración. */
    static void effects(Player player, RellenoViajeSettings settings) {
        add(player, PotionEffectType.NAUSEA, settings.nauseaLevel(), settings.ticks());
        add(player, PotionEffectType.SLOWNESS, settings.slownessLevel(), settings.ticks());
        add(player, PotionEffectType.HUNGER, settings.hungerLevel(), settings.ticks());
    }

    private static void add(Player player, PotionEffectType type, int level, int ticks) {
        if (level > 0) {
            player.addPotionEffect(new PotionEffect(type, ticks, level - 1, false, false, true));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        if (items.identify(event.getItem()).filter(item -> item.kind() == RellenoItem.Kind.SMOKE).isEmpty()) {
            return;
        }
        start(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        trips.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        trips.remove(event.getPlayer().getUniqueId());
    }

    /** Si la leche o un /effect clear le saca los efectos, las caras se cortan con ellos. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEffectGone(EntityPotionEffectEvent event) {
        if (event.getCause() == EntityPotionEffectEvent.Cause.EXPIRATION
            || (event.getAction() != EntityPotionEffectEvent.Action.CLEARED
                && event.getAction() != EntityPotionEffectEvent.Action.REMOVED)) {
            return;
        }
        PotionEffectType type = event.getModifiedType();
        if (type == PotionEffectType.NAUSEA || type == PotionEffectType.SLOWNESS || type == PotionEffectType.HUNGER) {
            effectsCleared(event.getEntity().getUniqueId());
        }
    }

    void effectsCleared(UUID player) {
        trips.remove(player);
    }

    void start(Player player) {
        if (settings.seconds() == 0) {
            return;
        }
        effects.accept(player, settings);
        // las caras terminan en el mismo tick que se cortan los efectos
        if (settings.faces() && platforms.apply(player.getUniqueId()) != ClientPlatform.BEDROCK) {
            trips.put(player.getUniqueId(), tick + settings.ticks());
        }
    }

    /** Cada tick: cambia las caras de quienes están en viaje y saca las de quienes terminaron. */
    void tick(Function<UUID, Player> online) {
        tick++;
        Iterator<Map.Entry<UUID, Integer>> it = trips.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Integer> trip = it.next();
            Player player = online.apply(trip.getKey());
            if (player == null || !player.isValid()) {
                it.remove();
                continue;
            }
            // nunca se borra el título: podría ser el de otro módulo. Cada cara dura menos de medio segundo y se va sola
            if (trip.getValue() - tick <= 0) {
                it.remove();
                continue;
            }
            if (tick % RellenoCaras.TICKS_PER_FRAME == 0) {
                show(player);
            }
        }
    }

    boolean tripping(UUID player) {
        return trips.containsKey(player);
    }

    private void show(Player player) {
        // sin sombra: la del título dibujaría cada cara dos veces, corrida
        Component image = Component.text(RellenoCaras.frame(tick, ThreadLocalRandom.current()))
            .font(FONT).color(TextColor.color(RellenoCaras.tintAt(tick))).shadowColor(ShadowColor.none());
        Title.Times times = Title.Times.times(Duration.ZERO,
            Duration.ofMillis((RellenoCaras.TICKS_PER_FRAME + 2) * 50L), Duration.ofMillis(150));
        titles.accept(player, Title.title(image, Component.empty(), times));
    }
}
