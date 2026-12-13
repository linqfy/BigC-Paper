package dev.linqfy.bigCasares.modules.tideframe;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * Small icons and meter pieces for the action bar (font {@code bigcasares:hud}); {@link HudGlyphSheet} draws them into
 * the pack with the panels' font. The action bar is never used by the panels, so a HUD there survives an open menu.
 * Glyphs are white-coloured text, which leaves their own colours as drawn.
 */
public final class HudGlyphs {
    public static final Key FONT = Key.key("bigcasares:hud");

    public enum Icon {
        DROP(HudGlyphSheet.FIRST), ROOF(HudGlyphSheet.FIRST + 1), SHIELD(HudGlyphSheet.FIRST + 2),
        WARNING(HudGlyphSheet.FIRST + 3);
        final int code;
        Icon(int code) { this.code = code; }
    }

    public enum Segment {
        GREEN(HudGlyphSheet.FIRST + 4), YELLOW(HudGlyphSheet.FIRST + 5), RED(HudGlyphSheet.FIRST + 6),
        EMPTY(HudGlyphSheet.FIRST + 7), START(HudGlyphSheet.FIRST + 8), END(HudGlyphSheet.FIRST + 9);
        final int code;
        Segment(int code) { this.code = code; }
    }

    private HudGlyphs() {}

    public static Component icon(Icon icon) {
        return Component.text(Character.toString(icon.code)).font(FONT).color(NamedTextColor.WHITE);
    }

    /**
     * A meter of {@code total} pieces between two end caps, joined into one outlined bar, {@code filled} of them lit:
     * green up to a third, yellow up to two thirds, red beyond, so the colour says how bad it is at a glance.
     */
    public static Component meter(int filled, int total) {
        int lit = Math.clamp(filled, 0, total);
        Segment colour = lit * 3 <= total ? Segment.GREEN : lit * 3 <= total * 2 ? Segment.YELLOW : Segment.RED;
        StringBuilder glyphs = new StringBuilder().appendCodePoint(Segment.START.code).appendCodePoint(HudGlyphSheet.JOIN);
        for (int i = 0; i < total; i++) {
            glyphs.appendCodePoint(i < lit ? colour.code : Segment.EMPTY.code).appendCodePoint(HudGlyphSheet.JOIN);
        }
        glyphs.appendCodePoint(Segment.END.code);
        return Component.text(glyphs.toString()).font(FONT).color(NamedTextColor.WHITE);
    }
}
