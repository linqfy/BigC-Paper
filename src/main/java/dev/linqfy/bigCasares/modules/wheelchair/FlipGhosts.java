package dev.linqfy.bigCasares.modules.wheelchair;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Durante el giro el cuerpo vanilla del jugador queda invisible, y a los invisibles del propio equipo de scoreboard el
 * cliente los dibuja como una silueta. Se apaga eso en su equipo mientras gira y después se vuelve a prender.
 *
 * <p>El scoreboard principal se guarda con el mundo: los equipos apagados se anotan en el mundo principal, que se
 * guarda junto con él, y al arrancar se prenden los que quedaron así por un corte en medio de un giro.
 */
final class FlipGhosts {

    /** Dónde se anotan los equipos del scoreboard principal que están apagados. */
    interface Ledger {
        Set<String> load();

        void save(Set<String> teams);
    }

    private final Supplier<Scoreboard> main;
    private final Supplier<Collection<Scoreboard>> others;
    private final Ledger ledger;
    private final Set<Hidden> hidden = new HashSet<>();

    FlipGhosts(Supplier<Scoreboard> main, Supplier<Collection<Scoreboard>> others, Ledger ledger) {
        this.main = main;
        this.others = others;
        this.ledger = ledger;
    }

    static FlipGhosts bukkit(Plugin plugin) {
        NamespacedKey key = new NamespacedKey(plugin, "wheelchair_hidden_teams");
        Ledger ledger = new Ledger() {
            @Override
            public Set<String> load() {
                String stored = mainWorld() == null ? null
                    : mainWorld().getPersistentDataContainer().get(key, PersistentDataType.STRING);
                return stored == null || stored.isEmpty() ? Set.of()
                    : new LinkedHashSet<>(Arrays.asList(stored.split("\n")));
            }

            @Override
            public void save(Set<String> teams) {
                World world = mainWorld();
                if (world == null) {
                    return;
                }
                if (teams.isEmpty()) {
                    world.getPersistentDataContainer().remove(key);
                } else {
                    world.getPersistentDataContainer().set(key, PersistentDataType.STRING, String.join("\n", teams));
                }
            }
        };
        return new FlipGhosts(() -> Bukkit.getScoreboardManager().getMainScoreboard(),
            () -> Bukkit.getOnlinePlayers().stream().map(Player::getScoreboard).toList(), ledger);
    }

    private static World mainWorld() {
        List<World> worlds = Bukkit.getWorlds();
        return worlds.isEmpty() ? null : worlds.getFirst();
    }

    /** Al arrancar: prende los equipos que quedaron apagados, menos los de un giro que esté en curso. */
    void recover() {
        Set<String> left = ledger.load();
        if (left.isEmpty()) {
            return;
        }
        Scoreboard board = main.get();
        Set<String> flipping = recorded(board);
        for (String name : left) {
            Team team = board.getTeam(name);
            if (team != null && !flipping.contains(name)) {
                show(team, true);
            }
        }
        ledger.save(flipping);
    }

    /** Cada tick, en el hilo principal, con los nombres de los que están girando ahora. */
    void update(Collection<String> flipping) {
        if (flipping.isEmpty() && hidden.isEmpty()) {
            return;
        }
        Scoreboard mainBoard = main.get();
        Set<Hidden> wanted = new HashSet<>();
        if (!flipping.isEmpty()) {
            List<Scoreboard> boards = Stream.concat(Stream.of(mainBoard), others.get().stream()).distinct().toList();
            for (String name : flipping) {
                for (Scoreboard board : boards) {
                    Team team = board.getEntryTeam(name);
                    if (team != null) {
                        wanted.add(new Hidden(board, team.getName()));
                    }
                }
            }
        }
        Set<String> before = recorded(mainBoard);
        hidden.removeIf(entry -> {
            if (wanted.contains(entry)) {
                return false;
            }
            Team team = entry.board().getTeam(entry.team());
            if (team != null) {
                show(team, true);
            }
            return true;
        });
        for (Hidden entry : wanted) {
            Team team = entry.board().getTeam(entry.team());
            if (!hidden.contains(entry) && team != null && team.canSeeFriendlyInvisibles()) {
                show(team, false);
                hidden.add(entry);
            }
        }
        Set<String> after = recorded(mainBoard);
        if (!after.equals(before)) {
            ledger.save(after);
        }
    }

    /** Cuántos equipos hay apagados ahora. */
    int hiddenTeams() {
        return hidden.size();
    }

    private Set<String> recorded(Scoreboard mainBoard) {
        return hidden.stream().filter(entry -> entry.board() == mainBoard).map(Hidden::team)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static void show(Team team, boolean visible) {
        try {
            team.setCanSeeFriendlyInvisibles(visible);
        } catch (IllegalStateException unregistered) {
            // el equipo se borró en medio del giro: no hay nada que devolver
        }
    }

    private record Hidden(Scoreboard board, String team) {
    }
}
