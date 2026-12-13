package dev.linqfy.bigCasares.modules.tideframe;

import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/** Reversible tints allow the Java pack to fit only menu glyphs to the viewport. */
final class PanelColours {
    private PanelColours() {}

    static int marker(int rgb) {
        return (rgb & 0xffffff) ^ 0x010204;
    }

    /**
     * A tinted icon's colour: the tint with the two low bits of each channel set to 01, 10, 01, which the shader also
     * requires, so text of something else that happens to sit at a tinted glyph's shift is left alone. The change is at
     * most 3/255 per channel.
     */
    static int tint(int rgb) {
        return (rgb & 0xfcfcfc) | 0x010201;
    }

    static int iconMarker(int offset) {
        return 0xfdfaf0 + offset;
    }

    /** A block face: the shader projects the glyph onto face 0 (top), 1 (left) or 2 (right) of the cube. */
    static int cubeMarker(int face, int offset) {
        return 0xfdfaf4 + face * 4 + offset;
    }

    static String shaderCases() {
        var colours = new TreeSet<>(List.of(0, 0x7d7d79, 0x1b1b19, 0x0c0c0b, 0x1e2a16,
                0x1d1d1b, 0x56544f, 0x9dff22, 0x5ed10f, 0x3a8209, 0x4f9a41, 0x3c7a31,
                0x8fdc7c, 0x6dbd5b, 0x1e4718, 0x77777a, 0xa0a09c, 0x3a3a38));
        for (int text : new int[]{ScreenArt.WHITE, ScreenArt.GRAY, ScreenArt.GOLD, ScreenArt.GREEN,
                ScreenArt.RED, ScreenArt.YELLOW, ScreenArt.AQUA, 0x808080, 0x555555}) {
            colours.add(text & 0xffffff);
            colours.add((text & 0xfcfcfc) >>> 2);
        }
        for (int overlay : ScreenArt.OVERLAY_COLOURS) colours.add(overlay & 0xffffff);
        collect(colours, ScreenArt.closeHover());
        collect(colours, new PixelImage(11, 11).button(0, 0, 11, 11));
        // The rim of a tooltip is a gradient over its height: every height a panel draws needs its own colours.
        for (int lines = 1; lines <= ScreenArt.TOOLTIP_LINES; lines++) {
            collect(colours, ScreenArt.tooltip(Collections.nCopies(lines, "X"),
                    Collections.nCopies(lines, ScreenArt.WHITE)));
        }
        var cases = new StringBuilder();
        for (int rgb : colours) cases.append("        case ").append(marker(rgb)).append(":\n");
        return cases.toString();
    }

    private static void collect(TreeSet<Integer> colours, PixelImage image) {
        for (int y = 0; y < image.height(); y++) {
            for (int x = 0; x < image.width(); x++) {
                int argb = image.get(x, y);
                if ((argb >>> 24) != 0) colours.add(argb & 0xffffff);
            }
        }
    }
}
