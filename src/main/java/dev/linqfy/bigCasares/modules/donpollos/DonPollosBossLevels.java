package dev.linqfy.bigCasares.modules.donpollos;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.Collection;
import java.util.function.ToDoubleFunction;

/**
 * Nivel de dificultad del boss (solo Bukkit, sin Adventure): el mas alto entre las victorias de quien lo invoco (leidas
 * al poner el bloque, aunque despues se desconecte) y las de cada jugador conectado cerca del lugar de invocacion.
 * Despues, si un jugador mas fuerte le pega, el boss sube a su nivel. Asi una cuenta nueva no puede invocar un boss
 * facil para que se lo lleve un veterano.
 */
final class DonPollosBossLevels {

    private DonPollosBossLevels() {
    }

    static int levelFor(int summonerWins, Collection<Integer> nearbyWins) {
        int level = Math.max(0, summonerWins);
        for (int wins : nearbyWins) {
            level = Math.max(level, wins);
        }
        return level;
    }

    /** Victorias guardadas en el jugador (se leen al poner el bloque del secreto). */
    static int winsOf(PersistentDataContainer player, NamespacedKey winsKey) {
        return player.getOrDefault(winsKey, PersistentDataType.INTEGER, 0);
    }

    /** Nivel al invocar: el invocador (ya capturado, este o no conectado) y los conectados en supervivencia/aventura cerca. */
    static int levelAt(Location spawn, int summonerWins, Collection<? extends Player> online, NamespacedKey winsKey,
                       double radius) {
        int level = Math.max(0, summonerWins);
        for (Player player : online) {
            if (player.isDead() || player.getGameMode() == GameMode.CREATIVE
                || player.getGameMode() == GameMode.SPECTATOR
                || player.getLocation().distanceSquared(spawn) > radius * radius) {
                continue;
            }
            level = Math.max(level, winsOf(player.getPersistentDataContainer(), winsKey));
        }
        return level;
    }

    /**
     * Nivel de equipo al invocar: el mas alto entre el invocador (si sigue conectado) y los mismos jugadores que cuentan
     * para las victorias. Asi tampoco sirve invocarlo desnudo para que lo pelee otro bien equipado.
     */
    static double gearAt(Location spawn, Player summoner, Collection<? extends Player> online, double radius,
                         ToDoubleFunction<Player> gearOf) {
        double gear = summoner == null ? 0.0 : gearOf.applyAsDouble(summoner);
        for (Player player : online) {
            if (player.isDead() || player.getGameMode() == GameMode.CREATIVE
                || player.getGameMode() == GameMode.SPECTATOR
                || player.getLocation().distanceSquared(spawn) > radius * radius) {
                continue;
            }
            gear = Math.max(gear, gearOf.applyAsDouble(player));
        }
        return gear;
    }

    /** Si quien le pega tiene mas victorias que el nivel del boss, el boss sube a ese nivel (nunca baja). */
    static int levelAfterHit(int current, int attackerWins) {
        return Math.max(current, attackerWins);
    }
}
