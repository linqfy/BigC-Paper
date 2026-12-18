package dev.linqfy.bigCasares.modules.wheelchair;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Quién está girando y hasta qué tick. El final lo avisa la animación, pero si BetterModel cierra el modelo sin avisar
 * (una recarga en medio del giro), el plazo lo termina igual.
 */
final class Flips<T> {

    /** Concurrente porque BetterModel avisa el final de una animación desde su propio hilo. */
    private final Map<UUID, Flip<T>> flips = new ConcurrentHashMap<>();

    /** @return el giro anterior de ese jugador, que hay que cerrar, o {@code null} */
    T start(UUID rider, T flip, long until) {
        Flip<T> previous = flips.put(rider, new Flip<>(flip, until));
        return previous == null ? null : previous.value();
    }

    /** Termina ese giro, sólo si sigue siendo el actual: el aviso de uno viejo no corta uno nuevo. */
    boolean finish(UUID rider, T flip) {
        Flip<T> current = flips.get(rider);
        return current != null && current.value() == flip && flips.remove(rider, current);
    }

    T get(UUID rider) {
        Flip<T> current = flips.get(rider);
        return current == null ? null : current.value();
    }

    /** Saca y devuelve los que pasaron su plazo. */
    List<T> expire(long now) {
        List<T> expired = new ArrayList<>();
        flips.forEach((rider, flip) -> {
            if (now > flip.until() && flips.remove(rider, flip)) {
                expired.add(flip.value());
            }
        });
        return expired;
    }

    Set<UUID> riders() {
        return Set.copyOf(flips.keySet());
    }

    private record Flip<T>(T value, long until) {
    }
}
