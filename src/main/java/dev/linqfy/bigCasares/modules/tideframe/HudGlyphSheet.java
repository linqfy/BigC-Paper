package dev.linqfy.bigCasares.modules.tideframe;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * The drawing of the action bar glyphs (font {@code bigcasares:hud}) and its place in the pack. Kept apart from
 * {@link HudGlyphs} and free of Adventure: the build assembles the pack in a plain JVM where Adventure is not on the
 * class path ({@code generateResourcePacks}).
 */
final class HudGlyphSheet {
    /** Bumped whenever the glyphs change, so the pack is rebuilt. */
    static final int VERSION = 3;
    /** The code point of the first glyph; the rest follow in the order of {@link #GLYPHS}. */
    static final int FIRST = 0xe700;
    /** A space one pixel back, put between meter pieces so they join into one bar. */
    static final int JOIN = 0xe7f0;

    private static final Map<Character, Integer> PALETTE = Map.ofEntries(
        Map.entry('k', 0xff0f1a12), Map.entry('w', 0xffffffff),
        // acid green: light, body, shade
        Map.entry('L', 0xffd8ff7a), Map.entry('G', 0xff8fe02a), Map.entry('D', 0xff4f9a18),
        // warning yellow
        Map.entry('Y', 0xfffff07a), Map.entry('y', 0xfff2c12e), Map.entry('o', 0xffb07d14),
        // danger red
        Map.entry('R', 0xffff9a86), Map.entry('r', 0xffe0402f), Map.entry('q', 0xff8e1f17),
        // empty meter well
        Map.entry('e', 0xff34463a), Map.entry('E', 0xff222e26),
        // roof tiles, walls, door
        Map.entry('c', 0xffd0603a), Map.entry('C', 0xff8f3a1c), Map.entry('p', 0xffe6d6b0), Map.entry('b', 0xff7a5532),
        // shield steel
        Map.entry('s', 0xffc4d2cc), Map.entry('S', 0xff7d8d87));

    /**
     * Each glyph is a 9 x 9 cell; a dot is transparent. In code point order: acid drop, house, shield and warning sign,
     * then the meter: lit pieces in green, yellow and red, the empty piece and the two end caps. Pieces are four columns
     * wide and drawn with a {@link #JOIN} after each, so the meter reads as one bar with an outline.
     */
    static final String[][] GLYPHS = {
        { // acid drop
            "....k....", "...kGk...", "...kLGk..", "..kLGGGk.", ".kLwGGGDk", ".kLGGGGDk", ".kGGGGDDk", "..kDDDDk.", "...kkkk.."},
        { // house
            "....k....", "...kck...", "..kccck..", ".kccccck.", "kCCCCCCCk", ".kpppppk.", ".kpbbppk.", ".kpbbppk.", ".kkkkkkk."},
        { // shield
            ".kkkkkkk.", ".kwsssSk.", ".kssGsSk.", ".ksGGGSk.", ".kssGsSk.", "..kssSk..", "..kssSk..", "...kSk...", "....k...."},
        { // warning sign
            "....k....", "...kyk...", "...kYk...", "..kYkyk..", "..kYkyk..", ".kYykyyk.", ".kYyyyok.", "kYyykyyok", "kkkkkkkkk"},
        {"....", "kkkk", "LLLL", "GGGG", "GGGG", "DDDD", "kkkk", "....", "...."},
        {"....", "kkkk", "YYYY", "yyyy", "yyyy", "oooo", "kkkk", "....", "...."},
        {"....", "kkkk", "RRRR", "rrrr", "rrrr", "qqqq", "kkkk", "....", "...."},
        {"....", "kkkk", "EEEE", "eeee", "eeee", "eeee", "kkkk", "....", "...."},
        {"..", ".k", "k.", "k.", "k.", "k.", ".k", "..", ".."},
        {"k.", ".k", ".k", ".k", ".k", ".k", "k.", "..", ".."},
    };

    private HudGlyphSheet() {}

    static BufferedImage sheet() {
        BufferedImage png = new BufferedImage(9 * GLYPHS.length, 9, BufferedImage.TYPE_INT_ARGB);
        for (int g = 0; g < GLYPHS.length; g++) {
            for (int y = 0; y < 9; y++) {
                String row = GLYPHS[g][y];
                for (int x = 0; x < row.length(); x++) {
                    Integer colour = PALETTE.get(row.charAt(x));
                    if (colour != null) png.setRGB(g * 9 + x, y, colour);
                }
            }
        }
        return png;
    }

    /** Writes {@code font/hud.json} and its sheet into {@code assets/bigcasares}. */
    static void assemble(Path assets) throws IOException {
        Path textures = assets.resolve("textures/font/hud");
        Files.createDirectories(textures);
        ImageIO.write(sheet(), "png", textures.resolve("hud.png").toFile());
        StringBuilder chars = new StringBuilder();
        for (int g = 0; g < GLYPHS.length; g++) chars.appendCodePoint(FIRST + g);
        JsonObject provider = new JsonObject();
        provider.addProperty("type", "bitmap");
        provider.addProperty("file", "bigcasares:font/hud/hud.png");
        provider.addProperty("height", 9);
        provider.addProperty("ascent", 8);
        JsonArray rows = new JsonArray();
        rows.add(chars.toString());
        provider.add("chars", rows);
        JsonArray providers = new JsonArray();
        providers.add(provider);
        JsonObject join = new JsonObject();
        join.addProperty("type", "space");
        JsonObject advances = new JsonObject();
        advances.addProperty(Character.toString(JOIN), -1);
        join.add("advances", advances);
        providers.add(join);
        JsonObject font = new JsonObject();
        font.add("providers", providers);
        Files.createDirectories(assets.resolve("font"));
        Files.writeString(assets.resolve("font/hud.json"), font.toString(), StandardCharsets.UTF_8);
    }
}
