package dev.linqfy.bigCasares.modules.caichet;

import org.bukkit.entity.Player;

/**
 * Lo que el modulo le cuenta a las misiones diarias y semanales: eventos con nombre ("caichet:jarra", "caichet:ojo"...).
 * Cada evento sale de algo que se hace una sola vez (tomar, abrir, matar), nunca de tener un objeto, que se podria
 * pasar entre jugadores o guardar para cobrar de nuevo. Las misiones estan en el config.yml con
 * {@code module: caichet}, asi que solo entran en la rotacion con el modulo prendido.
 */
final class CaiChetMissions {

    private CaiChetMissions() {
    }

    /** Suma uno al evento (sin el prefijo del modulo) para las misiones de ese jugador que lo piden. */
    static void record(Player player, String event) {
        var missions = CaiChetRuntime.plugin().getMissionModule();
        if (missions != null && missions.isEnabled()) {
            missions.recordModuleEvent(player, eventKey(event), 1);
        }
    }

    static String eventKey(String event) {
        return "caichet:" + event;
    }
}
