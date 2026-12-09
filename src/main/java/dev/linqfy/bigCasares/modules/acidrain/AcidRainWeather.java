package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.modules.resourcepack.JavaPackDelivery;
import dev.linqfy.bigCasares.modules.resourcepack.ResourcePackGateway;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Sends the storm's weather layer to a player and takes it back, tracking requests (including those still
 * downloading), so leaving a storm also cancels an in-flight pack.
 *
 * <p>Every change reloads the client's resources for a few seconds, so reloads are kept apart (the layer taken off when
 * a storm ends and put back when the next warning starts a moment later would otherwise stack two): the layer is put on
 * only {@link #MIN_GAP_MILLIS} after the player's last change (callers ask again every tick). Taking it off is
 * immediate: leaving the storm's world or the storm ending must never leave its fog behind.
 *
 * <p>The client's answer counts too: a layer that failed to download or load is asked again after the gap, up to
 * {@link #MAX_FAILURES} times a storm, and one the player declined is not offered again until they rejoin.
 */
final class AcidRainWeather {
    static final long MIN_GAP_MILLIS = 20_000;
    static final int MAX_FAILURES = 2;

    /** What the client said about a pack, as far as the layer cares. */
    enum Answer { LOADED, FAILED, DECLINED, OTHER }

    private final ResourcePackGateway gateway;
    private final LongSupplier now;
    private final Map<UUID, UUID> requested = new HashMap<>();
    private final Map<UUID, Long> changedAt = new HashMap<>();
    private final Map<UUID, Integer> failures = new HashMap<>();
    private final Set<UUID> declined = new HashSet<>();

    AcidRainWeather(ResourcePackGateway gateway, LongSupplier now) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.now = Objects.requireNonNull(now, "now");
    }

    void update(UUID player, Optional<JavaPackDelivery> desired) {
        if (desired.isPresent() && (declined.contains(player) || failures.getOrDefault(player, 0) >= MAX_FAILURES)) {
            desired = Optional.empty();
        }
        UUID previous = requested.get(player);
        if (Objects.equals(previous, desired.map(JavaPackDelivery::id).orElse(null))) return;
        long time = now.getAsLong();
        Long last = changedAt.get(player);
        // Taking the layer off is never held back: a player out of the storm must not keep its fog. Only putting it
        // (back) on waits for the gap, so two reloads never come back to back.
        if (desired.isPresent() && last != null && time - last < MIN_GAP_MILLIS) return;
        if (previous != null) {
            gateway.removeJavaPack(player, previous);
            requested.remove(player);
        }
        desired.ifPresent(pack -> {
            gateway.requestJavaPack(player, pack.id(), pack.uri(), pack.sha1(), "", false);
            requested.put(player, pack.id());
        });
        changedAt.put(player, time);
    }

    /**
     * The client answered about a pack. Only the layer this player was sent counts: a failure forgets it (so
     * {@link #update} asks again after the gap) and a refusal also stops offering it for the rest of the session.
     */
    void answered(UUID player, UUID pack, Answer answer) {
        if (!Objects.equals(requested.get(player), pack)) return;
        if (answer != Answer.FAILED && answer != Answer.DECLINED) return;
        requested.remove(player);
        changedAt.put(player, now.getAsLong());
        if (answer == Answer.DECLINED) declined.add(player);
        else failures.merge(player, 1, Integer::sum);
    }

    /**
     * No storm now: the next one may try again a layer that failed in this one. Only here, never when a player merely
     * drops out of the layer for a moment (another world, the main pack sent again), or the cap would never hold.
     */
    void stormOver() {
        failures.clear();
    }

    /** True while the player has the layer (or it is on its way). */
    boolean holds(UUID player) {
        return requested.containsKey(player);
    }

    /** True while some player still has the layer (or it is on its way). */
    boolean anyRequested() {
        return !requested.isEmpty();
    }

    /** The player left: the client dropped its server packs, so there is nothing to take back. */
    void forget(UUID player) {
        requested.remove(player);
        changedAt.remove(player);
        failures.remove(player);
        declined.remove(player);
    }

    /** The module stops: every layer comes off now. */
    void clear() {
        requested.forEach(gateway::removeJavaPack);
        requested.clear();
        changedAt.clear();
        failures.clear();
        declined.clear();
    }
}
