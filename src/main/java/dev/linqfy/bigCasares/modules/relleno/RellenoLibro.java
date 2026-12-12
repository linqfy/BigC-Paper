package dev.linqfy.bigCasares.modules.relleno;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

/** El libro de literatura feminista: cada click derecho tira una frase de la lista. */
final class RellenoLibro implements Listener {

    /** Milisegundos entre una frase y la siguiente, para que no se pueda llenar el chat. */
    static final long COOLDOWN_MILLIS = 1_000L;

    static final List<String> DEFAULT_PHRASES = List.of(
        "No se nace mujer: se llega a serlo. — Simone de Beauvoir",
        "Lo personal es político. — Carol Hanisch",
        "Ni una menos.",
        "El feminismo es la idea radical de que las mujeres son personas. — Marie Shear",
        "Una mujer sin un hombre es como un pez sin bicicleta. — Irina Dunn",
        "Las mujeres que se portan bien rara vez hacen historia. — Laurel Thatcher Ulrich",
        "No soy libre mientras otra mujer no lo sea. — Audre Lorde",
        "Una mujer necesita dinero y un cuarto propio para escribir. — Virginia Woolf",
        "Ya no acepto las cosas que no puedo cambiar: cambio las que no puedo aceptar. — Angela Davis",
        "Todos deberíamos ser feministas. — Chimamanda Ngozi Adichie",
        "Que sea ley.",
        "Mi cuerpo, mi decisión.");

    private final RellenoItems items;
    private final List<String> phrases;
    private final LongSupplier clock;
    private final RandomGenerator random;
    private final Map<UUID, Long> lastRead = new HashMap<>();
    private final Map<UUID, Integer> lastPhrase = new HashMap<>();

    RellenoLibro(RellenoItems items, List<String> phrases, LongSupplier clock, RandomGenerator random) {
        this.items = items;
        this.phrases = phrases.isEmpty() ? DEFAULT_PHRASES : List.copyOf(phrases);
        this.clock = clock;
        this.random = random;
    }

    static RellenoLibro create(RellenoItems items, ConfigurationSection config) {
        return new RellenoLibro(items, phrases(config), System::currentTimeMillis, ThreadLocalRandom.current());
    }

    /** Las frases de {@code relleno.libro.frases}; sin la lista (o vacía) quedan las de siempre. */
    static List<String> phrases(ConfigurationSection config) {
        if (config == null) {
            return DEFAULT_PHRASES;
        }
        List<String> configured = config.getStringList("relleno.libro.frases").stream()
            .map(String::strip).filter(phrase -> !phrase.isEmpty()).distinct().toList();
        return configured.isEmpty() ? DEFAULT_PHRASES : configured;
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (event.useItemInHand() == Event.Result.DENY) {
            return;
        }
        if (items.identify(event.getItem()).filter(item -> item.kind() == RellenoItem.Kind.READ).isEmpty()) {
            return;
        }
        Player player = event.getPlayer();
        Block clicked = event.getClickedBlock();
        // con un cofre, una puerta o una mesa adelante se usa el bloque, no se lee
        if (clicked != null && clicked.getType().isInteractable() && !player.isSneaking()) {
            return;
        }
        read(player.getUniqueId()).ifPresent(phrase -> player.sendMessage(Component.text("📖 ", NamedTextColor.LIGHT_PURPLE)
            .append(Component.text(phrase, NamedTextColor.LIGHT_PURPLE).decorate(TextDecoration.ITALIC))));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastRead.remove(event.getPlayer().getUniqueId());
        lastPhrase.remove(event.getPlayer().getUniqueId());
    }

    /** La frase que le toca al jugador, o nada si leyó hace menos de un segundo. Nunca repite la anterior. */
    Optional<String> read(UUID player) {
        long now = clock.getAsLong();
        Long previous = lastRead.get(player);
        if (previous != null && now - previous < COOLDOWN_MILLIS) {
            return Optional.empty();
        }
        lastRead.put(player, now);
        int index = random.nextInt(phrases.size());
        Integer last = lastPhrase.get(player);
        if (last != null && phrases.size() > 1 && index == last) {
            index = (index + 1 + random.nextInt(phrases.size() - 1)) % phrases.size();
        }
        lastPhrase.put(player, index);
        return Optional.of(phrases.get(index));
    }
}
