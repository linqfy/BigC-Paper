package dev.linqfy.bigCasares.modules.tideframe;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PanelPackTest {
    @Test
    void missingEditableFontCannotPublishAnUnreadableMenu(@TempDir Path root) {
        assertThrows(IOException.class, () -> PanelPack.assemble(root));
    }

    @Test
    void menuGlyphsFitThe26_2OverlayAndEachItemUsesItsActualRow(@TempDir Path root) throws IOException {
        Path font = Path.of("assets/bigcasares/textures/font/fuente.png");
        Files.createDirectories(root.resolve(font).getParent());
        Files.copy(Path.of("resourcepack/java").resolve(font), root.resolve(font));
        Files.copy(Path.of("resourcepack/java/pack.mcmeta"), root.resolve("pack.mcmeta"));
        PanelPack.assemble(root);

        JsonObject metadata = read(root.resolve("pack.mcmeta"));
        var entry = metadata.getAsJsonObject("overlays").getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals(88, entry.get("min_format").getAsInt());
        assertEquals(88, entry.get("max_format").getAsInt());
        String shader = Files.readString(root.resolve(entry.get("directory").getAsString())
                .resolve("assets/minecraft/shaders/core/text.vsh"));
        for (int rgb : new int[]{0xffffff, 0xffaa00, 0x5ed10f, 0x170f1d, 0xa83232}) {
            assertTrue(shader.contains("case " + PanelColours.marker(rgb) + ":"));
        }
        Map<Integer, JsonObject> glyphs = new HashMap<>();
        for (var element : read(root.resolve("assets/bigcasares/font/pantalla.json")).getAsJsonArray("providers")) {
            var provider = element.getAsJsonObject();
            if (provider.has("advances")) {
                var spaces = provider.getAsJsonObject("advances");
                assertEquals(5.0 / 32, spaces.get(PanelPack.glyph(PanelPack.TITLE_START)).getAsDouble() * 4);
                assertEquals(5.0 / 32, spaces.get(PanelPack.glyph(PanelPack.POINTER_START)).getAsDouble() * 2);
                // Inside the title's 40/256, a 32-wide run on row 2 of its group lands at (48 + 16 + 5)/256:
                // the shader reads row 2 and power 5 from it.
                assertEquals(29.0 / 256, spaces.get(PanelPack.glyph(PanelPack.runStart(2, 5))).getAsDouble() * 4);
                assertEquals(0.0, spaces.get(PanelPack.glyph(PanelPack.runStart(2, 5))).getAsDouble()
                        + spaces.get(PanelPack.glyph(PanelPack.runEnd(2, 5))).getAsDouble());
                // A tinted layer of a flat sprite (face 3) on row 1 of its group lands at (40 + 40 + 12 + 1)/256.
                assertEquals(53.0 / 256, spaces.get(PanelPack.glyph(PanelPack.tintStart(3, 1))).getAsDouble() * 4);
                assertEquals(0.0, spaces.get(PanelPack.glyph(PanelPack.tintStart(3, 1))).getAsDouble()
                        + spaces.get(PanelPack.glyph(PanelPack.tintEnd(3, 1))).getAsDouble());
            }
            if (provider.has("chars")) {
                for (var row : provider.getAsJsonArray("chars")) {
                    // Code 0 fills the rows of an animated texture's other frames; the game skips it.
                    row.getAsString().codePoints().filter(code -> code != 0).forEach(code -> assertNull(glyphs.put(code, provider)));
                }
            }
        }
        // Every icon at every height it is drawable has a glyph on that row; the item table only on the grid rows.
        int drawn = 0;
        for (int y : new int[]{53, 54, 73, 83, 92, 116}) {
            for (int index = 0; index < PanelPack.ICONS.size(); index++) {
                PanelPack.Icon icon = PanelPack.ICONS.get(index);
                if (!PanelPack.drawable(icon.id(), y)) continue;
                for (int face = 0; face < icon.faces(); face++) {
                    var sprite = glyphs.get(PanelPack.icon(index, face, y));
                    assertNotNull(sprite, icon.id() + " at " + y);
                    assertEquals("minecraft:" + icon.texture(face) + ".png", sprite.get("file").getAsString());
                    int top = 60 - 4 * sprite.get("ascent").getAsInt() + y % 4;
                    assertEquals(y, top);
                    drawn++;
                }
            }
        }
        assertTrue(drawn > 3000, "the item table is in the font: " + drawn);
        assertTrue(PanelPack.drawable("diamond_pickaxe", 53) && PanelPack.drawable("oak_log", 83));
        assertTrue(!PanelPack.drawable("diamond_pickaxe", 73) && PanelPack.drawable("stone", 73));
        // An animated texture keeps one row per frame; only the first frame has a glyph.
        var magma = glyphs.get(PanelPack.icon(PanelPack.iconIndex("magma_block"), 0, 53));
        assertEquals(3, magma.getAsJsonArray("chars").size());
        assertEquals("\u0000", magma.getAsJsonArray("chars").get(1).getAsString());
        for (int alpha : new int[]{56, 128, 242, 255}) {
            assertNotNull(glyphs.get(PanelPack.run(143, 7, PanelPack.opacity(alpha))));
        }
        // A barrel keeps its top distinct from its sides, a carved pumpkin its face; plain blocks share one texture.
        int barrel = PanelPack.iconIndex("barrel");
        assertEquals("minecraft:block/barrel_top.png", glyphs.get(PanelPack.icon(barrel, 0, 53)).get("file").getAsString());
        assertEquals("minecraft:block/barrel_side.png", glyphs.get(PanelPack.icon(barrel, 1, 53)).get("file").getAsString());
        assertEquals(PanelPack.icon(barrel, 1, 53), PanelPack.icon(barrel, 2, 53));
        int pumpkin = PanelPack.iconIndex("carved_pumpkin");
        // As in the vanilla inventory, the carved face is on the right.
        assertEquals("minecraft:block/pumpkin_side.png", glyphs.get(PanelPack.icon(pumpkin, 1, 83)).get("file").getAsString());
        assertEquals("minecraft:block/carved_pumpkin.png", glyphs.get(PanelPack.icon(pumpkin, 2, 83)).get("file").getAsString());
        int stone = PanelPack.iconIndex("stone");
        assertEquals(PanelPack.icon(stone, 0, 116), PanelPack.icon(stone, 2, 116));
        // The shader knows the three face markers it projects, and reads each vertex's corner from the glyph's
        // texture coordinates: the GUI shares one vertex buffer between formats, so gl_VertexID % 4 drifts with
        // whatever else is on screen and stretched every panel into blocks.
        assertTrue(shader.contains("0xfdfaf4") && shader.contains("int corner = glyphCorner();"));
        assertTrue(shader.contains("fract(UV0 * vec2(textureSize(Sampler0, 0)))") && !shader.contains("gl_VertexID %"));
        // Run cells are solid, so the shader can cut each quad to its run's row and width whatever the GUI scale.
        var strips = javax.imageio.ImageIO.read(root.resolve("assets/bigcasares/textures/font/pantalla/trazos_3.png").toFile());
        for (int y : new int[]{0, 63, 64 * 3 + 40}) {
            for (int x : new int[]{0, 127, 6 * 128 + 64, 8 * 128 - 1}) assertEquals(255, strips.getRGB(x, y) >>> 24);
        }
        assertTrue(PanelColours.cubeMarker(2, 3) <= 0xfdfaff);
    }

    @Test
    void tintedItemsKeepTheGamesColourOrTheItemsOwn() {
        // Leaves are tinted on every face, a grass block only on top; cherry leaves have their own colours.
        PanelPack.Icon leaves = PanelPack.ICONS.get(PanelPack.iconIndex("oak_leaves"));
        for (int face = 0; face < 3; face++) assertEquals(0x48b518, leaves.tint(face).colour(-1));
        assertEquals(0x48b518, leaves.tint(0).colour(0x123456), "a fixed tint ignores the item");
        PanelPack.Icon grass = PanelPack.ICONS.get(PanelPack.iconIndex("grass_block"));
        assertTrue(grass.tint(0).colour(-1) >= 0);
        assertEquals(-1, grass.tint(1).colour(-1));
        assertEquals(-1, PanelPack.ICONS.get(PanelPack.iconIndex("cherry_leaves")).tint(0).colour(-1));
        // A potion is its tinted liquid under the bottle: the game's water blue, or the potion's own colour.
        PanelPack.Icon potion = PanelPack.ICONS.get(PanelPack.iconIndex("potion"));
        assertEquals(List.of("item/potion_overlay", "item/potion"), potion.textures());
        assertEquals(0x385dc6, potion.tint(0).colour(-1));
        assertEquals(0xf82423, potion.tint(0).colour(0xf82423));
        assertEquals(-1, potion.tint(1).colour(0xf82423));
        // Leather is dyed under its untinted overlay; white dye is drawn as the plain texture.
        PanelPack.Icon boots = PanelPack.ICONS.get(PanelPack.iconIndex("leather_boots"));
        assertEquals(List.of("item/leather_boots", "item/leather_boots_overlay"), boots.textures());
        assertEquals(0xa06540, boots.tint(0).colour(-1));
        assertEquals(-1, boots.tint(0).colour(0xffffff));
        assertTrue(PanelPack.drawable("leather_boots", 116), "a hand-picked icon keeps every row with its layers");
        // The marks fit between the run marks and the backgrounds.
        assertTrue(PanelPack.tintStart(0, 0) > PanelPack.runEnd(3, 7) && PanelPack.tintEnd(3, 3) < 0xe500);

        // Drawn: the liquid in the potion's colour inside its face and row marks, the bottle with the icon marker.
        Panel panel = new Panel(true, 0, 1);
        panel.item("potion", 0xf82423, 25, 53);
        var parts = PanelText.body(panel).children().stream()
            .map(part -> (net.kyori.adventure.text.TextComponent) part).toList();
        assertEquals(0xf92621, PanelColours.tint(0xf82423), "the tint keeps its mark bits, 3/255 at most away");
        var liquid = parts.stream().filter(part -> part.color() != null
            && part.color().value() == PanelColours.tint(0xf82423)).toList();
        assertEquals(1, liquid.size());
        assertTrue(liquid.get(0).content().contains(PanelPack.glyph(PanelPack.tintStart(3, 53))));
        assertTrue(parts.stream().anyMatch(part -> part.color() != null
            && part.color().value() == PanelColours.iconMarker(53 % 4)));
    }

    /**
     * The game advances each glyph by its own texture's painted width, and the space after an icon takes back the width
     * the icon declares for that texture: a wrong width moves every later part of the panel sideways. Each texture has
     * one width in every icon, and where the 26.2 client jar is installed, it is the width measured in the jar.
     */
    @Test
    void everyIconTakesBackItsTexturesOwnWidth() throws IOException {
        Map<String, Integer> inks = new HashMap<>();
        for (PanelPack.Icon icon : PanelPack.ICONS) {
            for (int face = 0; face < icon.faces(); face++) {
                Integer before = inks.putIfAbsent(icon.texture(face), icon.ink(face));
                if (before != null) assertEquals(before, icon.ink(face), icon.id() + " " + icon.texture(face));
            }
        }
        Path jar = Path.of(System.getenv().getOrDefault("APPDATA", ""), ".minecraft", "versions", "26.2", "26.2.jar");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isRegularFile(jar), "no 26.2 client jar here");
        try (var zip = new java.util.zip.ZipFile(jar.toFile())) {
            for (var entry : inks.entrySet()) {
                var file = zip.getEntry("assets/minecraft/textures/" + entry.getKey() + ".png");
                assertNotNull(file, entry.getKey());
                java.awt.image.BufferedImage image;
                try (var input = zip.getInputStream(file)) { image = javax.imageio.ImageIO.read(input); }
                int frame = Math.min(image.getWidth(), image.getHeight()), ink = 0;
                for (int y = 0; y < frame; y++) {
                    for (int x = 0; x < frame; x++) if ((image.getRGB(x, y) >>> 24) != 0) ink = Math.max(ink, x + 1);
                }
                assertEquals(Math.min(16, Math.round(ink * 16f / frame)), entry.getValue(), entry.getKey());
            }
        }
    }

    @Test
    void theItemTableReadsTheSameWithWindowsLineEndsAndSkipsBrokenLines() {
        String lf = "# header\noak_leaves\tcube\t16\t1,1,1\tblock/oak_leaves,block/oak_leaves,block/oak_leaves\ta\t"
            + "c48b518,c48b518,c48b518\npotion\tflat\t12,13\t1,1\titem/potion_overlay,item/potion\t\tp385dc6,-\n";
        String crlf = lf.replace("\n", "\r\n");
        String broken = crlf + "stone\tcube\tsixteen\t1,1,1\tblock/stone,block/stone,block/stone\t\t-,-,-\r\n"
            + "dirt\tcube\t16\t1,1,1\tblock/dirt,block/dirt,block/dirt\t\tz000000,-,-\r\n"
            + "sand\tcube\t16\t1\tblock/sand\t\t-\r\n";
        for (String text : List.of(lf, crlf, broken)) {
            var rows = PanelPack.table(text);
            assertEquals(List.of("oak_leaves", "potion"), rows.stream().map(row -> row.icon().id()).toList());
            assertEquals(0x48b518, rows.get(0).icon().tint(2).colour(-1));
            assertEquals(-1, rows.get(1).icon().tint(1).colour(-1));
            assertEquals(List.of(12, 13), rows.get(1).icon().inks());
        }
    }

    @Test
    void anItemWithoutAnIconAtThatHeightIsDrawnAsABarrier() {
        Panel panel = new Panel(true, 0, 1);
        panel.item("diamond_pickaxe", 25, 53);
        panel.item("diamond_pickaxe", 25, 73);
        panel.item("not_an_item", 25, 83);
        var items = panel.paints.stream().map(paint -> ((Panel.Item) paint).id()).toList();
        assertEquals(List.of("diamond_pickaxe", "barrier", "barrier"), items);
    }

    @Test
    void theAuctionScreensHaveTheirOwnBackgroundsAndTheShopAndMissionsKeepTheirs() {
        Set<Integer> codes = new HashSet<>();
        for (int count = 0; count <= 7; count++) {
            for (int selected = -1; selected < count; selected++) assertTrue(codes.add(PanelPack.background(new Panel(true, selected, count))));
        }
        for (int selected = -1; selected < 2; selected++) assertTrue(codes.add(PanelPack.background(new Panel(false, selected, 2))));
        for (int selected = -1; selected < Panel.AUCTION_TABS; selected++) {
            for (boolean detail : new boolean[]{false, true}) {
                assertTrue(codes.add(PanelPack.background(new Panel(Panel.Kind.AUCTIONS, selected, Panel.AUCTION_TABS, detail))));
            }
        }
        for (int selected = -1; selected < Panel.LIVE_TABS; selected++) {
            assertTrue(codes.add(PanelPack.background(new Panel(Panel.Kind.LIVE, selected, Panel.LIVE_TABS, false))));
        }
        assertEquals("live", new Panel(Panel.Kind.LIVE, 0, Panel.LIVE_TABS, false).group());
        assertThrows(IllegalArgumentException.class, () -> new Panel(Panel.Kind.LIVE, 0, Panel.AUCTION_TABS, false));
        assertThrows(IllegalArgumentException.class, () -> new Panel(Panel.Kind.LIVE, 0, Panel.LIVE_TABS, true));
        // The shop and mission codes are the ones the #48 pack used.
        assertEquals(0xe500 + 3 * 9 + 2, PanelPack.background(new Panel(true, 1, 3)));
        assertEquals(0xe500 + 80 + 2, PanelPack.background(new Panel(false, 1, 2)));
        // The browse grid has the shop's slots; the detail page does not.
        PixelImage grid = new Panel(Panel.Kind.AUCTIONS, 0, Panel.AUCTION_TABS, false).background();
        PixelImage detail = new Panel(Panel.Kind.AUCTIONS, 0, Panel.AUCTION_TABS, true).background();
        assertEquals(PixelImage.rgb(0x1d1d1b), grid.get(30, 60));
        assertTrue(detail.get(30, 60) != grid.get(30, 60));
        assertThrows(IllegalArgumentException.class, () -> new Panel(Panel.Kind.AUCTIONS, 0, 2, false));
        assertThrows(IllegalArgumentException.class, () -> new Panel(Panel.Kind.SHOP, 0, 3, true));
        assertEquals("auctions", new Panel(Panel.Kind.AUCTIONS, 0, Panel.AUCTION_TABS, false).group());
    }

    @Test
    void tallTooltipsAndDisabledButtonsOnlyUseColoursTheShaderDraws() {
        Set<Integer> known = knownColours();
        for (int lines = 1; lines <= ScreenArt.TOOLTIP_LINES; lines++) {
            PixelImage tip = ScreenArt.tooltip(java.util.Collections.nCopies(lines, "Xy"),
                    java.util.Collections.nCopies(lines, ScreenArt.GRAY));
            assertKnown(tip, known, lines + " lines");
        }
        assertThrows(IllegalArgumentException.class, () -> ScreenArt.tooltip(java.util.Collections.nCopies(11, "X"),
                java.util.Collections.nCopies(11, ScreenArt.GRAY)));
        PixelImage disabled = ScreenArt.fitted(new PixelImage(58, 11).button(0, 0, 58, 11, 0x1b1b19, 0x0c0c0b, 0x56544f),
                "Reclamar todo", 0xFF555555);
        assertKnown(disabled, known, "disabled button");
        PixelImage hovered = ScreenArt.fitted(new PixelImage(46, 11).button(0, 0, 46, 11, 0x77777a, 0xa0a09c, 0x3a3a38),
                "Publicar", ScreenArt.WHITE);
        assertKnown(hovered, known, "hovered button");
    }

    private static Set<Integer> knownColours() {
        Set<Integer> known = new HashSet<>();
        Matcher cases = Pattern.compile("case (\\d+):").matcher(PanelColours.shaderCases());
        while (cases.find()) known.add(PanelColours.marker(Integer.parseInt(cases.group(1))));
        return known;
    }

    private static void assertKnown(PixelImage image, Set<Integer> known, String what) {
        for (int y = 0; y < image.height(); y++) {
            for (int x = 0; x < image.width(); x++) {
                int argb = image.get(x, y);
                if ((argb >>> 24) != 0) assertTrue(known.contains(argb & 0xffffff),
                        what + ": " + Integer.toHexString(argb & 0xffffff) + " at " + x + "," + y);
            }
        }
    }

    @Test
    void blocksAreCubesAndInventorySpritesStayFlat() {
        for (String block : new String[]{"stone", "cobblestone", "barrel", "carved_pumpkin", "sand", "bricks"}) {
            assertTrue(PanelPack.ICONS.get(PanelPack.iconIndex(block)).cube(), block);
        }
        for (String flat : new String[]{"ladder", "bread", "apple", "diamond_sword", "writable_book"}) {
            assertEquals(false, PanelPack.ICONS.get(PanelPack.iconIndex(flat)).cube(), flat);
        }
    }

    @Test
    void aHoveredSlotHighlightsBehindItsItemAndTheTooltipStaysInFront() {
        Panel panel = new Panel(true, 0, 1);
        PixelImage highlight = new PixelImage(18, 18).fill(0, 0, 18, 18, PixelImage.rgb(0x8b8b8b));
        PixelImage tooltip = new PixelImage(40, 10).fill(0, 0, 40, 10, PixelImage.rgb(0x170f1d));
        panel.item("stone", 25, 53);
        panel.highlight(24, 52, 18, 18, highlight, 24, 52);
        panel.hover(24, 52, 18, 18, tooltip, 44, 53);
        String drawn = flatten(PanelText.render(panel, 30, 60));
        int stoneFace = drawn.indexOf(PanelPack.glyph(PanelPack.icon(PanelPack.iconIndex("stone"), 0, 53)));
        int highlightRun = drawn.indexOf(PanelPack.glyph(PanelPack.run(52, 4, 3)));
        int tooltipRun = drawn.lastIndexOf(PanelPack.glyph(PanelPack.run(53, 5, 3)));
        assertTrue(highlightRun >= 0 && stoneFace > highlightRun, "highlight before the item");
        assertTrue(tooltipRun > stoneFace, "tooltip after the item");
    }

    @Test
    void aTooltipOverANeighboursCountOnlyUsesColoursTheShaderDraws() {
        // The shop's first two products, each with its "64", and the first one's tooltip over the second.
        Panel panel = new Panel(true, 0, 1);
        panel.item("stone", 25, 53);
        panel.text("64", 33, 61, ScreenArt.WHITE);
        panel.item("cobblestone", 52, 53);
        panel.text("64", 60, 61, ScreenArt.WHITE);
        panel.highlight(24, 52, 18, 18, ScreenArt.slotHover(), 24, 52);
        panel.hover(24, 52, 18, 18, ScreenArt.tooltip(List.of("Piedra x64", "Clic: comprar $ 64", "Clic der.: vender $ 4"),
                List.of(ScreenArt.WHITE, ScreenArt.GOLD, ScreenArt.GREEN)), 44, 53);
        Set<Integer> known = new HashSet<>();
        Matcher cases = Pattern.compile("case (\\d+):").matcher(PanelColours.shaderCases());
        while (cases.find()) known.add(Integer.parseInt(cases.group(1)));
        for (int marker = 0xfdfaf0; marker <= 0xfdfaff; marker++) known.add(marker);
        List<Integer> unknown = new ArrayList<>();
        collectColours(PanelText.render(panel, 30, 60), known, unknown);
        assertTrue(unknown.isEmpty(), "runs the shader would leave undrawn: " + unknown);
    }

    /**
     * A long mission objective filled a whole tooltip with white text, and its runs went out as one string the game
     * could not encode (65535 bytes at most): the server dropped the player. The worst case is a canvas of loose pixels
     * in one colour: it is split into spans the game can send, with every run still drawn once.
     */
    @Test
    void aCanvasOfLoosePixelsInOneColourGoesOutInSpansTheGameCanSend() {
        PixelImage loose = new PixelImage(256, 144);
        int pixels = 0;
        for (int y = 0; y < 144; y++) {
            for (int x = (y & 1); x < 256; x += 2) {
                loose.set(x, y, PixelImage.rgb(0xffffff));
                pixels++;
            }
        }
        Panel panel = new Panel(true, 0, 1);
        panel.image(loose, 0, 0);
        var drawn = PanelText.render(panel, -1, -1);
        List<String> spans = new ArrayList<>();
        collectTexts(drawn, spans);
        int runs = 0, longest = 0;
        for (String span : spans) {
            longest = Math.max(longest, modifiedUtf8Bytes(span));
            for (int y = 0; y < 144; y++) runs += count(span, PanelPack.glyph(PanelPack.run(y, 0, 3)));
        }
        assertTrue(longest <= 65535, "longest span: " + longest + " bytes");
        assertEquals(pixels, runs, "every loose pixel is drawn once");
        assertTrue(spans.size() > 3, "the white runs were split");
    }

    private static void collectTexts(net.kyori.adventure.text.Component component, List<String> texts) {
        if (component instanceof net.kyori.adventure.text.TextComponent plain && !plain.content().isEmpty()) {
            texts.add(plain.content());
        }
        for (var child : component.children()) collectTexts(child, texts);
    }

    /** What {@code DataOutput.writeUTF} (the game's NBT strings) needs for this text. */
    private static int modifiedUtf8Bytes(String text) {
        int bytes = 0;
        for (int index = 0; index < text.length(); index++) {
            char unit = text.charAt(index);
            bytes += unit != 0 && unit < 0x80 ? 1 : unit < 0x800 ? 2 : 3;
        }
        return bytes;
    }

    private static int count(String text, String glyph) {
        int found = 0;
        for (int at = text.indexOf(glyph); at >= 0; at = text.indexOf(glyph, at + glyph.length())) found++;
        return found;
    }

    private static void collectColours(net.kyori.adventure.text.Component component, Set<Integer> known, List<Integer> unknown) {
        if (component.color() != null && !known.contains(component.color().value())) unknown.add(component.color().value());
        for (var child : component.children()) collectColours(child, known, unknown);
    }

    private static String flatten(net.kyori.adventure.text.Component component) {
        StringBuilder text = new StringBuilder();
        if (component instanceof net.kyori.adventure.text.TextComponent plain) text.append(plain.content());
        for (var child : component.children()) text.append(flatten(child));
        return text.toString();
    }

    private static JsonObject read(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }
}
