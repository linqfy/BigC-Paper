package dev.linqfy.bigCasares.modules.wheelchair;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Un pedido de skin por jugador a la vez. BetterModel sólo guarda las que ya bajó: sin esto, mientras una baja o si
 * el servidor no llega a internet, cada salto sería otro pedido.
 */
final class SkinRequests {

    /** Después de un fallo se espera esto antes de volver a pedir. */
    static final long RETRY_AFTER_MILLIS = 60_000L;

    private final Map<UUID, Request> requests = new ConcurrentHashMap<>();

    /**
     * @param skin  qué skin le toca ahora (cambia si se pone una propia)
     * @param fetch el pedido, que termina en {@code true} si la skin quedó lista
     * @return si ya se puede mostrar
     */
    boolean ready(UUID player, UUID skin, Supplier<CompletableFuture<Boolean>> fetch, long nowMillis) {
        Request request = requests.get(player);
        if (request == null || !request.skin().equals(skin) || request.failed(nowMillis)) {
            CompletableFuture<Boolean> loading = Objects.requireNonNull(fetch.get(), "fetch")
                .exceptionally(error -> false);
            request = new Request(skin, loading, nowMillis);
            requests.put(player, request);
        }
        return request.loaded();
    }

    void forget(UUID player) {
        requests.remove(player);
    }

    int pending() {
        return requests.size();
    }

    private record Request(UUID skin, CompletableFuture<Boolean> loading, long startedMillis) {

        boolean loaded() {
            return loading.isDone() && Boolean.TRUE.equals(loading.join());
        }

        boolean failed(long nowMillis) {
            return loading.isDone() && !loaded() && nowMillis - startedMillis >= RETRY_AFTER_MILLIS;
        }
    }
}
