package dev.linqfy.bigCasares.platform;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * The bookkeeping behind {@link TitleSlot}: who has each player's title on screen and until when. Plain data with a
 * clock, so the rules can be tested without a server.
 */
final class TitleLedger {
    /** Above this many players, expired entries are swept on the next hold (players who left while holding). */
    private static final int SWEEP_ABOVE = 256;

    private final LongSupplier clock;
    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();
    private final AtomicLong generations = new AtomicLong();

    TitleLedger(LongSupplier clock) {
        this.clock = clock;
    }

    /** A module's title went on screen, replacing whatever was there, and stays (fades included) {@code millis}. */
    void hold(UUID player, long millis) {
        long now = clock.getAsLong();
        entries.put(player, new Entry(now + Math.max(0L, millis), generations.incrementAndGet(), false));
        if (entries.size() > SWEEP_ABOVE) {
            entries.values().removeIf(entry -> !entry.passive() && entry.heldUntil() <= now);
        }
    }

    /** True while a module's title is still on screen. */
    boolean held(UUID player) {
        Entry entry = entries.get(player);
        return entry != null && !entry.passive() && entry.heldUntil() > clock.getAsLong();
    }

    /**
     * Passive art asks to go on screen: refused ({@code -1}) while a module holds the title, otherwise recorded and
     * given a token that only stays valid until something else is shown or cleared.
     */
    long showPassive(UUID player) {
        if (held(player)) return -1L;
        long token = generations.incrementAndGet();
        entries.put(player, new Entry(0L, token, true));
        return token;
    }

    /** True when the passive art of {@code token} is still what is on screen, so taking it away clears only it. */
    boolean releasePassive(UUID player, long token) {
        Entry entry = entries.get(player);
        return entry != null && entry.passive() && entry.generation() == token && entries.remove(player, entry);
    }

    /** The title was cleared: the screen is empty. */
    void cleared(UUID player) {
        entries.remove(player);
    }

    int size() {
        return entries.size();
    }

    private record Entry(long heldUntil, long generation, boolean passive) {
    }
}
