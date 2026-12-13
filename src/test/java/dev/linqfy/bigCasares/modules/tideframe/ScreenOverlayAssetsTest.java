package dev.linqfy.bigCasares.modules.tideframe;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.text.TextComponent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the passive screen layer and the HUD glyphs need from the pack. */
class ScreenOverlayAssetsTest {
    @TempDir
    Path tempDir;

    @Test
    void theShaderKnowsEveryOverlayColour() {
        String cases = PanelColours.shaderCases();
        for (int colour : ScreenArt.OVERLAY_COLOURS) {
            assertTrue(cases.contains("case " + PanelColours.marker(colour & 0xffffff) + ":"),
                Integer.toHexString(colour));
        }
    }

    @Test
    void theMeterTurnsYellowThenRedAsItFills() {
        assertEquals(segments(3, 10), "G".repeat(3) + "E".repeat(7));
        assertEquals(segments(5, 10), "Y".repeat(5) + "E".repeat(5));
        assertEquals(segments(9, 10), "R".repeat(9) + "E");
        assertEquals(segments(12, 10), "R".repeat(10));
        assertEquals(segments(-1, 10), "E".repeat(10));
    }

    @Test
    void theHudFontIsWrittenWithOneCellPerGlyph() throws Exception {
        HudGlyphSheet.assemble(tempDir);
        JsonObject font = JsonParser.parseString(
            Files.readString(tempDir.resolve("font/hud.json"))).getAsJsonObject();
        JsonObject provider = font.getAsJsonArray("providers").get(0).getAsJsonObject();
        assertEquals("bitmap", provider.get("type").getAsString());
        assertEquals(9, provider.get("height").getAsInt());
        BufferedImage sheet = ImageIO.read(tempDir.resolve("textures/font/hud/hud.png").toFile());
        int glyphs = HudGlyphs.Icon.values().length + HudGlyphs.Segment.values().length;
        int cells = 0;
        for (var row : provider.getAsJsonArray("chars")) cells += row.getAsString().codePointCount(0, row.getAsString().length());
        assertEquals(glyphs, cells);
        assertEquals(sheet.getWidth() / 9 * (sheet.getHeight() / 9), cells);
    }

    @Test
    void thePackSideOfTheGlyphsNeedsNoAdventure() throws Exception {
        // The build assembles the pack in a plain JVM without Adventure (generateResourcePacks).
        var sheet = dev.linqfy.bigCasares.testsupport.CompiledClass.of(getClass(),
            "dev.linqfy.bigCasares.modules.tideframe.HudGlyphSheet");
        assertTrue(sheet.referencedClasses().stream().noneMatch(name -> name.startsWith("net/kyori")
            || name.startsWith("net.kyori")), sheet.referencedClasses().toString());
        var pack = dev.linqfy.bigCasares.testsupport.CompiledClass.of(getClass(),
            "dev.linqfy.bigCasares.modules.tideframe.PanelPack");
        assertTrue(pack.referencedClasses().stream().noneMatch(name -> name.contains("HudGlyphs")),
            "PanelPack must reach the glyphs through HudGlyphSheet only");
    }

    @Test
    void glyphCodesFollowTheSheetOrder() {
        int next = HudGlyphSheet.FIRST;
        for (HudGlyphs.Icon icon : HudGlyphs.Icon.values()) assertEquals(next++, icon.code);
        for (HudGlyphs.Segment segment : HudGlyphs.Segment.values()) assertEquals(next++, segment.code);
        assertEquals(HudGlyphSheet.GLYPHS.length, next - HudGlyphSheet.FIRST);
    }

    @Test
    void theMeterIsOneBarBetweenItsCaps() {
        String text = ((TextComponent) HudGlyphs.meter(3, 4)).content();
        int[] codes = text.codePoints().toArray();
        assertEquals(HudGlyphs.Segment.START.code, codes[0]);
        assertEquals(HudGlyphs.Segment.END.code, codes[codes.length - 1]);
        // Every glyph but the last is followed by the one-pixel step back that joins it to the next.
        for (int i = 1; i < codes.length - 1; i += 2) assertEquals(HudGlyphSheet.JOIN, codes[i]);
    }

    private static String segments(int filled, int total) {
        String text = ((TextComponent) HudGlyphs.meter(filled, total)).content();
        StringBuilder out = new StringBuilder();
        text.codePoints().forEach(code -> {
            if (code == HudGlyphs.Segment.GREEN.code) out.append('G');
            else if (code == HudGlyphs.Segment.YELLOW.code) out.append('Y');
            else if (code == HudGlyphs.Segment.RED.code) out.append('R');
            else if (code == HudGlyphs.Segment.EMPTY.code) out.append('E');
            else if (code != HudGlyphs.Segment.START.code && code != HudGlyphs.Segment.END.code
                && code != HudGlyphSheet.JOIN) out.append('?');
        });
        return out.toString();
    }
}
