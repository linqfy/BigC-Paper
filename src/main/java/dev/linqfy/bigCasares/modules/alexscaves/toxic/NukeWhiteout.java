package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import dev.linqfy.bigCasares.platform.TitleSlot;
import dev.linqfy.bigCasares.modules.alexscaves.core.block.remap.BedrockPlayers;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The white screen of a nuclear blast, drawn over the whole screen (not an entity in front of them) of every player
 * in the bomb's world within {@link #RANGE_CHUNKS} chunks of it. Java players get a title made of one glyph of the pack's {@code alexscaves:nuke_white} font, a
 * white block far bigger than any screen; Bedrock players (through Geyser) get the client's own white camera fade.
 * Both are sent again while the white holds, and once more, without hold, when it starts to fade ({@link #update}
 * follows the opacity the explosion asks for). Players who come into range while it lasts get it too; players who
 * leave the range or the world lose it at once.
 * Bedrock players this server cannot fade (Geyser on a proxy) get nothing: the Java glyph would show them a button
 * icon of Bedrock's own font instead of the white.
 */
final class NukeWhiteout {
    /** How far from the bomb, in chunks on each axis, the screen goes white. */
    static final int RANGE_CHUNKS = 16;
    /** The white is sent again this often while it holds, before the last one runs out. */
    static final int RESEND_TICKS = 10;
    /** How long each sending holds the white: longer than {@link #RESEND_TICKS}, so it never thins between two. */
    static final float HOLD_SECONDS = 1.0F;
    private static final float FIRST_IN_SECONDS = 0.1F;
    private static final float CLOSE_OUT_SECONDS = 0.2F;
    /** The font glyph (resourcepack/java/assets/alexscaves/font/nuke_white.json) that fills the screen. */
    static final String FONT = "alexscaves:nuke_white";
    static final String GLYPH = "";

    /** Where the white is drawn: in, hold and out times in seconds. */
    interface Screen {
        void fade(Player player, float inSeconds, float holdSeconds, float outSeconds);
    }

    /** The Bedrock side of the white screen; {@link #NONE} without Geyser. */
    interface BedrockScreen extends Screen {
        BedrockScreen NONE = new BedrockScreen() {
            @Override
            public boolean isBedrock(Player player) {
                return false;
            }

            @Override
            public void fade(Player player, float inSeconds, float holdSeconds, float outSeconds) {
            }
        };

        boolean isBedrock(Player player);
    }

    /** Nothing: for Bedrock players without Geyser on this server. */
    static final Screen NOTHING = (player, in, hold, out) -> {
    };

    /** Java: the white glyph as a title, which the client fades in and out by itself. */
    static final Screen TITLE = (player, in, hold, out) -> TitleSlot.show(player, Title.title(
        Component.text(GLYPH).font(Key.key(FONT)).color(NamedTextColor.WHITE), Component.empty(),
        Title.Times.times(seconds(in), seconds(hold), seconds(out))));

    /** What a player's screen needs this tick. */
    enum Step { NONE, HOLD, FADE_OUT }

    /** A player's sendings so far: the tick of the last one ({@code -1} for none) and whether it faded out. */
    private static final class State {
        final Screen screen;
        int sentAt = -1;
        boolean fadedOut;

        State(Screen screen) {
            this.screen = screen;
        }
    }

    private final Plugin plugin;
    private final World world;
    private final int centerChunkX;
    private final int centerChunkZ;
    private final BedrockScreen bedrock;
    /** Bedrock players however they connect (Floodgate, Geyser or Floodgate's UUID shape). */
    private final Predicate<Player> anyBedrock;
    private final Map<UUID, State> players = new HashMap<>();
    /** White screens running now: one fading must not lift a white another still holds on the same player. */
    private static final java.util.Set<NukeWhiteout> LIVE = new java.util.HashSet<>();
    private int tick;
    private int previousAlpha;

    NukeWhiteout(Plugin plugin, Location center) {
        this(plugin, center, bedrockScreen(plugin), anyBedrock(plugin));
    }

    NukeWhiteout(Plugin plugin, Location center, BedrockScreen bedrock, Predicate<Player> anyBedrock) {
        this.plugin = plugin;
        this.world = center.getWorld();
        this.centerChunkX = center.getBlockX() >> 4;
        this.centerChunkZ = center.getBlockZ() >> 4;
        this.bedrock = bedrock;
        this.anyBedrock = anyBedrock;
        LIVE.add(this);
    }

    /** Whether another white screen still holds the white on this player. */
    private boolean heldElsewhere(UUID player) {
        for (NukeWhiteout other : LIVE) {
            State state = other == this ? null : other.players.get(player);
            if (state != null && state.sentAt >= 0 && !state.fadedOut) {
                return true;
            }
        }
        return false;
    }

    private static Predicate<Player> anyBedrock(Plugin plugin) {
        BedrockPlayers players = BedrockPlayers.lookup(plugin.getClass().getClassLoader());
        return player -> players.isBedrock(null, player.getUniqueId());
    }

    /** Where a player's white is drawn: Geyser's fade, nothing for other Bedrock players, else the title. */
    static Screen screenFor(Player player, BedrockScreen bedrock, Predicate<Player> anyBedrock) {
        if (bedrock.isBedrock(player)) {
            return bedrock;
        }
        return anyBedrock.test(player) ? NOTHING : TITLE;
    }

    /** Geyser's camera fade when Geyser is on this server; otherwise nothing (Bedrock players then see no white). */
    static BedrockScreen bedrockScreen(Plugin plugin) {
        if (!plugin.getServer().getPluginManager().isPluginEnabled("Geyser-Spigot")) {
            return BedrockScreen.NONE;
        }
        try {
            return new GeyserCameraFade();
        } catch (LinkageError | RuntimeException failure) {
            plugin.getLogger().warning("[AlexsCaves] Sin pantalla blanca nuclear para Bedrock: " + failure);
            return BedrockScreen.NONE;
        }
    }

    /**
     * The sending for this tick: the final fade out once the white starts to drop, otherwise a holding white when none
     * was sent yet or the last one is {@link #RESEND_TICKS} old.
     */
    static Step step(int alpha, int previousAlpha, int sinceSent, boolean fadedOut) {
        if (fadedOut || alpha <= 0 && previousAlpha <= 0) {
            return Step.NONE;
        }
        if (alpha < previousAlpha) {
            // Someone who never got the white (came into range during the fade) gets no flash of it either.
            return sinceSent < 0 ? Step.NONE : Step.FADE_OUT;
        }
        return sinceSent < 0 || sinceSent >= RESEND_TICKS ? Step.HOLD : Step.NONE;
    }

    /** Whether a block column is within {@link #RANGE_CHUNKS} chunks of the bomb's chunk on both axes. */
    static boolean inRange(int blockX, int blockZ, int centerChunkX, int centerChunkZ) {
        return Math.abs((blockX >> 4) - centerChunkX) <= RANGE_CHUNKS && Math.abs((blockZ >> 4) - centerChunkZ) <= RANGE_CHUNKS;
    }

    private boolean inRange(Player player) {
        return player.getWorld().equals(world)
            && inRange(player.getLocation().getBlockX(), player.getLocation().getBlockZ(), centerChunkX, centerChunkZ);
    }

    /** Follows the opacity (0 to 255) the explosion asks for, for everyone in range. */
    void update(int alpha) {
        tick++;
        players.entrySet().removeIf(entry -> {
            Player player = plugin.getServer().getPlayer(entry.getKey());
            if (player != null && inRange(player)) {
                return false;
            }
            // Out of range or out of the world: the white goes away at once.
            if (player != null) {
                lift(player, entry.getKey(), entry.getValue());
            }
            return true;
        });
        for (Player player : world.getPlayers()) {
            if (!inRange(player)) {
                continue;
            }
            State state = players.computeIfAbsent(player.getUniqueId(),
                id -> new State(screenFor(player, bedrock, anyBedrock)));
            int sinceSent = state.sentAt < 0 ? -1 : tick - state.sentAt;
            switch (step(alpha, previousAlpha, sinceSent, state.fadedOut)) {
                case HOLD -> {
                    state.screen.fade(player, state.sentAt < 0 ? FIRST_IN_SECONDS : 0.0F, HOLD_SECONDS, CLOSE_OUT_SECONDS);
                    state.sentAt = tick;
                }
                case FADE_OUT -> {
                    if (!heldElsewhere(player.getUniqueId())) {
                        state.screen.fade(player, 0.0F, 0.0F, NukeSchedule.WHITE_FADE_TICKS / 20.0F);
                    }
                    state.fadedOut = true;
                }
                case NONE -> {
                }
            }
        }
        previousAlpha = alpha;
    }

    /** Ends the white: a white still holding (the blast was cut short) goes away at once. */
    void close() {
        players.forEach((id, state) -> {
            Player player = plugin.getServer().getPlayer(id);
            if (player != null) {
                lift(player, id, state);
            }
        });
        players.clear();
        LIVE.remove(this);
    }

    /** Takes a white that still holds off a player's screen at once, unless another white screen holds it too. */
    private void lift(Player player, UUID id, State state) {
        if (state.sentAt >= 0 && !state.fadedOut && !heldElsewhere(id)) {
            state.screen.fade(player, 0.0F, 0.0F, CLOSE_OUT_SECONDS);
        }
    }

    private static Duration seconds(float seconds) {
        return Duration.ofMillis(Math.round(seconds * 1000.0F));
    }
}
