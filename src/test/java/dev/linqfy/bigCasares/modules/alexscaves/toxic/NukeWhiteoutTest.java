package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Proxy;

import static dev.linqfy.bigCasares.modules.alexscaves.toxic.NukeWhiteout.Step.FADE_OUT;
import static dev.linqfy.bigCasares.modules.alexscaves.toxic.NukeWhiteout.Step.HOLD;
import static dev.linqfy.bigCasares.modules.alexscaves.toxic.NukeWhiteout.Step.NONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NukeWhiteoutTest {
    @Test
    void aPlayerGetsTheWhiteAtOnce() {
        assertEquals(HOLD, NukeWhiteout.step(80, 0, -1, false));
    }

    @Test
    void theWhiteIsSentAgainBeforeItRunsOut() {
        assertEquals(NONE, NukeWhiteout.step(255, 255, NukeWhiteout.RESEND_TICKS - 1, false));
        assertEquals(HOLD, NukeWhiteout.step(255, 255, NukeWhiteout.RESEND_TICKS, false));
        assertTrue(NukeWhiteout.HOLD_SECONDS * 20 > NukeWhiteout.RESEND_TICKS, "each fade outlasts the gap");
    }

    @Test
    void theFadeOutIsSentOnceWhenTheWhiteDrops() {
        assertEquals(FADE_OUT, NukeWhiteout.step(200, 255, 3, false));
        assertEquals(NONE, NukeWhiteout.step(150, 200, 1, true));
        assertEquals(NONE, NukeWhiteout.step(0, 150, 2, true));
        assertEquals(NONE, NukeWhiteout.step(200, 255, -1, false), "came into range during the fade: no flash");
    }

    @Test
    void noWhiteMeansNoFade() {
        assertEquals(NONE, NukeWhiteout.step(0, 0, -1, false));
    }

    /** The title glyph is a white block of the pack's font, tall and wide enough to cover any screen. */
    @Test
    void theWhiteGlyphIsInThePack() throws IOException {
        String[] font = NukeWhiteout.FONT.split(":");
        Path assets = Path.of("resourcepack/java/assets", font[0]);
        JsonObject provider = JsonParser.parseString(Files.readString(assets.resolve("font/" + font[1] + ".json")))
            .getAsJsonObject().getAsJsonArray("providers").get(0).getAsJsonObject();
        assertEquals(NukeWhiteout.GLYPH, provider.getAsJsonArray("chars").get(0).getAsString());
        assertTrue(provider.get("height").getAsInt() >= 1024, "a title is drawn 4x: 1024 covers 4096 GUI pixels");
        assertEquals(provider.get("height").getAsInt() / 2, provider.get("ascent").getAsInt(), "centred on the screen");
        String file = provider.get("file").getAsString();
        assertTrue(Files.isRegularFile(assets.resolve("textures/" + file.substring(file.indexOf(':') + 1))));
    }

    /** Geyser here fades Bedrock players; Bedrock players it cannot reach get nothing, not the Java glyph. */
    @Test
    void eachPlayerGetsTheWhiteTheirClientCanDraw() {
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
            (proxy, method, args) -> method.getName().equals("hashCode") ? 1 : null);
        NukeWhiteout.BedrockScreen geyser = new NukeWhiteout.BedrockScreen() {
            @Override
            public boolean isBedrock(Player ignored) {
                return true;
            }

            @Override
            public void fade(Player ignored, float in, float hold, float out) {
            }
        };
        assertSame(geyser, NukeWhiteout.screenFor(player, geyser, ignored -> true));
        assertSame(NukeWhiteout.NOTHING, NukeWhiteout.screenFor(player, NukeWhiteout.BedrockScreen.NONE, ignored -> true));
        assertSame(NukeWhiteout.TITLE, NukeWhiteout.screenFor(player, NukeWhiteout.BedrockScreen.NONE, ignored -> false));
    }

    /** The white reaches 16 chunks from the bomb's chunk on each axis, no further. */
    @Test
    void theWhiteReachesSixteenChunks() {
        int bombChunkX = 100 >> 4;
        int bombChunkZ = -40 >> 4;
        assertTrue(NukeWhiteout.inRange(100, -40, bombChunkX, bombChunkZ));
        assertTrue(NukeWhiteout.inRange(100 + 16 * 16, -40 - 16 * 16, bombChunkX, bombChunkZ));
        assertFalse(NukeWhiteout.inRange((bombChunkX + 17) * 16, -40, bombChunkX, bombChunkZ));
        assertFalse(NukeWhiteout.inRange(100, (bombChunkZ - 17) * 16, bombChunkX, bombChunkZ));
    }
}
