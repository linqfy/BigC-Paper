package dev.linqfy.bigCasares.modules.caichet;

import dev.linqfy.bigCasares.platform.TitleSlot;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * En el desierto, el hotel y el Sueño no se puede poner una cama: no se coloca (ni se gasta), aparece un reloj
 * deformado con "Nunca duermas en los sueños" y te morís. La deuda queda guardada en el jugador, asi que salir antes
 * de morir no salva: se cobra al volver a entrar. En creativo y espectador solo sale el cartel.
 */
final class ForbiddenBeds implements Listener {

    static final String MESSAGE = "Nunca duermas en los sueños";
    static final String DEATH_SUFFIX = " se durmió en un sueño";
    /** El reloj en la fuente caichet:reloj (Java). */
    static final String CLOCK_JAVA = "";
    /** El reloj en la hoja de glifos del pack de Bedrock (font/glyph_E2.png). */
    static final String CLOCK_BEDROCK = "";
    static final long DEATH_DELAY = 40L;
    /** Recien entrado el jugador es invulnerable hasta que carga el cliente (60 ticks como mucho). */
    static final long REJOIN_DELAY = 80L;

    private static final Key CLOCK_FONT = Key.key("caichet", "reloj");

    /** Que cobro agendado vale para cada jugador conectado (uno viejo, de antes de reconectarse, no hace nada). */
    private final Map<UUID, Integer> scheduled = new HashMap<>();
    private UUID killing;
    private int sequence;

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (!Tag.BEDS.isTagged(event.getBlockPlaced().getType())
            || !NoSpawnPoints.isCaiChetWorld(event.getBlockPlaced().getWorld())) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (scheduled.containsKey(player.getUniqueId())) {
            return;
        }
        show(player);
        if (BackroomsRules.dies(player.getGameMode())) {
            player.getPersistentDataContainer().set(key(), PersistentDataType.BYTE, (byte) 1);
            schedule(player.getUniqueId(), DEATH_DELAY);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (player.getPersistentDataContainer().has(key(), PersistentDataType.BYTE)) {
            show(player);
            schedule(player.getUniqueId(), REJOIN_DELAY);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        scheduled.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getPlayer();
        if (player.getUniqueId().equals(killing)) {
            event.deathMessage(Component.text(player.getName() + DEATH_SUFFIX, NamedTextColor.LIGHT_PURPLE));
        }
        // si murio de otra cosa antes, tambien queda saldada
        player.getPersistentDataContainer().remove(key());
        scheduled.remove(player.getUniqueId());
    }

    private void schedule(UUID id, long delay) {
        int ticket = ++sequence;
        scheduled.put(id, ticket);
        CaiChetRuntime.tasks().later(() -> {
            if (!scheduled.remove(id, ticket)) {
                return;
            }
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.getPersistentDataContainer().has(key(), PersistentDataType.BYTE)) {
                return;
            }
            if (BackroomsRules.dies(player.getGameMode())) {
                killing = id;
                try {
                    player.damage(1000); // como con los sustos, un totem todavia salva
                } finally {
                    killing = null;
                }
            }
            player.getPersistentDataContainer().remove(key());
        }, delay);
    }

    private static void show(Player player) {
        Component clock = Bedrock.is(player)
            ? Component.text(CLOCK_BEDROCK)
            : Component.text(CLOCK_JAVA).font(CLOCK_FONT).shadowColor(ShadowColor.none());
        Title.Times times = Title.Times.times(Duration.ZERO, Duration.ofSeconds(3), Duration.ofMillis(500));
        TitleSlot.show(player, Title.title(clock, Component.text(MESSAGE, NamedTextColor.RED), times));
        player.playSound(player.getLocation(), Sound.BLOCK_BELL_RESONATE, 1f, 0.5f);
    }

    private static NamespacedKey key() {
        return new NamespacedKey(CaiChetRuntime.plugin(), "caichet_slept");
    }
}
