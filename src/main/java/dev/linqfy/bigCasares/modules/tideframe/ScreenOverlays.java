package dev.linqfy.bigCasares.modules.tideframe;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Passive art over the game, for Java players with BigCasares' pack: drawn through the title on the panels' 256 x 144
 * canvas and fitted to the window by the same shader, with nothing behind it, no pointer and no input taken. A module
 * redraws it every half second or so while it applies (a title fades out on its own when it stops). An open panel owns
 * the title: no overlay is drawn over it, and the owner draws again once it closes.
 */
public final class ScreenOverlays {
    private static final Title.Times TIMES = Title.Times.times(Duration.ZERO, Duration.ofMillis(2500), Duration.ofMillis(300));

    private final NativeMenus menus;
    private final Predicate<UUID> packLoaded;
    private final Predicate<UUID> bedrock;
    private final Set<UUID> showing = new HashSet<>();
    private volatile boolean enabled;

    ScreenOverlays(NativeMenus menus, Predicate<UUID> packLoaded, Predicate<UUID> bedrock) {
        this.menus = Objects.requireNonNull(menus, "menus");
        this.packLoaded = Objects.requireNonNull(packLoaded, "packLoaded");
        this.bedrock = Objects.requireNonNull(bedrock, "bedrock");
    }

    void enable() {
        enabled = true;
    }

    void disable() {
        enabled = false;
        showing.clear();
    }

    /** True when the player can see pack art at all (Java, pack loaded, module on): glyphs in the action bar too. */
    public boolean drawable(Player player) {
        if (!enabled || player == null || !player.isOnline()) return false;
        UUID id = player.getUniqueId();
        return !bedrock.test(id) && packLoaded.test(id);
    }

    /** True when an overlay can be drawn now: {@link #drawable} and no panel open. */
    public boolean available(Player player) {
        return drawable(player) && !menus.anyOpen(player);
    }

    /** Draws {@code art} (256 x 144, overlay colours only) for the player; false when it cannot be drawn now. */
    public boolean show(Player player, PixelImage art) {
        if (!available(player)) {
            if (player != null) showing.remove(player.getUniqueId());
            return false;
        }
        player.showTitle(Title.title(PanelText.overlay(art), Component.empty(), TIMES));
        showing.add(player.getUniqueId());
        return true;
    }

    /** Takes the overlay away now (instead of letting it fade); leaves a panel's title alone. */
    public void clear(Player player) {
        if (player == null || !showing.remove(player.getUniqueId())) return;
        if (player.isOnline() && !menus.anyOpen(player)) player.clearTitle();
    }

    public boolean showing(Player player) {
        return player != null && showing.contains(player.getUniqueId());
    }

    /** The player left: forget them. */
    public void forget(UUID playerId) {
        showing.remove(playerId);
    }
}
