package dev.linqfy.bigCasares.platform;

import net.kyori.adventure.title.Title;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.UUID;

/**
 * Each player has one title on screen: a new title replaces it and a clear removes it, whoever sent it. Every title
 * BigCasares shows goes through here, so passive art drawn through the title (weather on the screen) never covers a
 * module's notice (a boss, a scare, a duel) and never clears one: a module's title holds the slot until it has faded,
 * and passive art is drawn only while nobody holds it and taken away only while it is still what is on screen.
 * Titles from other plugins cannot be seen and are not coordinated.
 */
public final class TitleSlot {
    private static final long TICK_MILLIS = 50L;
    private static final TitleLedger LEDGER = new TitleLedger(System::currentTimeMillis);

    private TitleSlot() {
    }

    /**
     * Shows a module's title and holds the slot until it has faded out. A title without times is sent with the default
     * ones: sent without, the client would keep whatever times the previous title had, and the slot could not know them.
     */
    public static void show(Player player, Title title) {
        Title sent = withTimes(title);
        player.showTitle(sent);
        LEDGER.hold(player.getUniqueId(), millis(sent.times()));
    }

    /** The title as it is sent: with its own times, or the defaults when it has none. */
    static Title withTimes(Title title) {
        return title.times() == null ? Title.title(title.title(), title.subtitle(), Title.DEFAULT_TIMES) : title;
    }

    /**
     * {@link Player#sendTitle(String, String, int, int, int)}, holding the slot like {@link #show}. A negative time is
     * sent as the game's default (10, 70 and 20 ticks) rather than passed on: the game reads a negative time as "keep the
     * previous title's", which the slot could not know.
     */
    @SuppressWarnings("deprecation")
    public static void send(Player player, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        int in = fadeIn < 0 ? 10 : fadeIn;
        int shown = stay < 0 ? 70 : stay;
        int out = fadeOut < 0 ? 20 : fadeOut;
        player.sendTitle(title, subtitle, in, shown, out);
        LEDGER.hold(player.getUniqueId(), ((long) in + shown + out) * TICK_MILLIS);
    }

    /** Holds the slot for a title sent in parts ({@code sendTitlePart}) with these times. */
    public static void hold(Player player, Title.Times times) {
        LEDGER.hold(player.getUniqueId(), millis(times));
    }

    /** Clears whatever title is on screen and frees the slot. */
    public static void clear(Player player) {
        player.clearTitle();
        LEDGER.cleared(player.getUniqueId());
    }

    /** True while a module's title is on screen: passive art waits. */
    public static boolean held(Player player) {
        return LEDGER.held(player.getUniqueId());
    }

    /**
     * Draws passive art unless a module's title holds the slot. Returns the token to take it away with
     * {@link #clearPassive}, or {@code -1} when nothing was drawn.
     */
    public static long showPassive(Player player, Title title) {
        long token = LEDGER.showPassive(player.getUniqueId());
        if (token >= 0) player.showTitle(title);
        return token;
    }

    /** Takes passive art away, unless something else has been shown or cleared since it was drawn. */
    public static void clearPassive(Player player, long token) {
        if (LEDGER.releasePassive(player.getUniqueId(), token) && player.isOnline()) player.clearTitle();
    }

    /** The player left. */
    public static void forget(UUID playerId) {
        LEDGER.cleared(playerId);
    }

    private static long millis(Title.Times times) {
        Title.Times shown = times == null ? Title.DEFAULT_TIMES : times;
        return total(shown.fadeIn(), shown.stay(), shown.fadeOut());
    }

    private static long total(Duration... parts) {
        long sum = 0L;
        for (Duration part : parts) sum += Math.max(0L, part.toMillis());
        return sum;
    }
}
