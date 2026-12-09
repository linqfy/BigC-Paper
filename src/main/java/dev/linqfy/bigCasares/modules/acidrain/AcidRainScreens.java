package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.modules.tideframe.PixelFont;
import dev.linqfy.bigCasares.modules.tideframe.PixelImage;
import dev.linqfy.bigCasares.modules.tideframe.ScreenArt;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The acid rain drawn on the screen (256 x 144 canvas, fitted to the window): the warning sign with its countdown, the
 * toxic haze that creeps in from the edges of the view while the player stands in the rain, and the scald when it
 * burns them. Only overlay colours placed with {@code put} at panel opacities, so the shader draws every pixel; few long
 * runs per row keep the title small. In a 16:9 window the visible canvas is x 12..243, y 7..136 (a 16:10 window shows
 * every row), so the haze is drawn from the very edge of the canvas and the centre of the view stays clear.
 */
final class AcidRainScreens {
    static final int LEFT = 12, RIGHT = 243, TOP = 7, BOTTOM = 136;
    private static final int FAINT = 56, SOFT = 128, STRONG = 242, SOLID = 255;
    private static final PixelFont FONT = PixelFont.get();
    private static final String TITLE = "LLUVIA ÁCIDA";
    private static final String HINT = "Buscá techo";

    /** A toxic cloud, 16 x 8: o outline, P lit puff, G shaded belly. The drops under it are drawn per frame. */
    private static final String[] CLOUD = {
        ".....oooo.......",
        "...ooPPPPoo.ooo.",
        "..oPPPPPPPPoPPPo",
        ".oPPPPPPPPPPPPPo",
        "oPPPPPPPPPPPPPPo",
        "oGGPPPPPPPPPPGGo",
        ".oGGGGGGGGGGGGo.",
        "..oooooooooooo..",
    };

    private AcidRainScreens() {}

    // ---------------------------------------------------------------- the warning

    /**
     * The sign at the top of the screen: a dark plate with a dripping toxic cloud, "LLUVIA ÁCIDA - Buscá techo", the
     * seconds left in their own box and a bar that drains with them. The last ten seconds turn the clock yellow and the
     * rim bright; the last five blink the clock.
     */
    static PixelImage warning(int seconds, int total, int frame) {
        PixelImage art = new PixelImage(256, 144);
        String time = clock(seconds);
        int textWidth = Math.max(FONT.width(TITLE), FONT.width(HINT));
        int boxWidth = Math.max(FONT.width("0:00"), FONT.width(time)) + 9;
        int w = 6 + 16 + 6 + textWidth + 9 + boxWidth + 5, h = 27;
        int x0 = 128 - w / 2, y0 = TOP + 3;
        boolean urgent = seconds <= 10;

        // The plate: a black outline with clipped corners, a lit rim (bright in the last seconds), a dark glass face.
        for (int y = y0; y < y0 + h; y++) {
            boolean edgeRow = y == y0 || y == y0 + h - 1;
            row(art, x0 + (edgeRow ? 1 : 0), x0 + w - (edgeRow ? 1 : 0), y, a(ScreenArt.HAZARD_INK, SOLID));
            if (!edgeRow) row(art, x0 + 1, x0 + w - 1, y, a(ScreenArt.TOXIC_PLATE, STRONG));
        }
        int lit = urgent && frame % 2 == 0 ? ScreenArt.ACID_NEON : ScreenArt.ACID;
        row(art, x0 + 2, x0 + w - 2, y0 + 1, a(lit, SOLID));
        for (int y = y0 + 2; y < y0 + h - 2; y++) art.put(x0 + 1, y, a(lit, SOLID));
        row(art, x0 + 2, x0 + w - 2, y0 + h - 2, a(ScreenArt.ACID_DEEP, SOLID));
        for (int y = y0 + 2; y < y0 + h - 2; y++) art.put(x0 + w - 2, y, a(ScreenArt.ACID_DEEP, SOLID));
        art.put(x0 + 1, y0 + 1, a(ScreenArt.HAZARD_INK, SOLID)).put(x0 + w - 2, y0 + 1, a(ScreenArt.HAZARD_INK, SOLID));
        art.put(x0 + 1, y0 + h - 2, a(ScreenArt.HAZARD_INK, SOLID)).put(x0 + w - 2, y0 + h - 2, a(ScreenArt.HAZARD_INK, SOLID));

        cloud(art, x0 + 6, y0 + 3, frame);

        int textX = x0 + 6 + 16 + 6;
        FONT.draw(art, TITLE, textX, y0 + 2, ScreenArt.WHITE, true);
        FONT.draw(art, HINT, textX, y0 + 12, ScreenArt.ACID_PALE, false);

        // The clock in its own inset box.
        int bx = x0 + w - 5 - boxWidth, by = y0 + 4, bh = 15;
        for (int y = by; y < by + bh; y++) {
            boolean edgeRow = y == by || y == by + bh - 1;
            row(art, bx, bx + boxWidth, y, a(edgeRow ? ScreenArt.ACID_DEEP : ScreenArt.HAZARD_INK, SOLID));
            if (!edgeRow) {
                art.put(bx, y, a(ScreenArt.ACID_DEEP, SOLID)).put(bx + boxWidth - 1, y, a(ScreenArt.ACID_DEEP, SOLID));
            }
        }
        int clockColour = seconds <= 5 ? (frame % 2 == 0 ? ScreenArt.HAZARD : ScreenArt.WHITE)
            : urgent ? ScreenArt.YELLOW : ScreenArt.ACID_NEON;
        FONT.draw(art, time, bx + (boxWidth - FONT.width(time) + 1) / 2, by + 2, clockColour, false);

        // The time left as a bar along the foot of the plate.
        int barFrom = x0 + 3, barTo = x0 + w - 3, barY = y0 + h - 4;
        int span = barTo - barFrom;
        int full = total <= 0 ? span : (int) Math.round(span * Math.max(0, Math.min(1, seconds / (double) total)));
        row(art, barFrom, barTo, barY, a(ScreenArt.ACID_DARK, SOLID));
        row(art, barFrom, barFrom + full, barY, a(urgent ? ScreenArt.HAZARD : ScreenArt.ACID, SOLID));
        return art;
    }

    /** The cloud with three drops that fall a step each second and start again under it. */
    private static void cloud(PixelImage art, int x, int y, int frame) {
        for (int r = 0; r < CLOUD.length; r++) {
            for (int c = 0; c < CLOUD[r].length(); c++) {
                int colour = switch (CLOUD[r].charAt(c)) {
                    case 'o' -> ScreenArt.ACID_DARK;
                    case 'P' -> ScreenArt.ACID_PALE;
                    case 'G' -> ScreenArt.ACID;
                    default -> 0;
                };
                if (colour != 0) art.put(x + c, y + r, a(colour, SOLID));
            }
        }
        int[] columns = {3, 8, 12};
        for (int i = 0; i < columns.length; i++) {
            int step = Math.floorMod(frame + i * 2, 4);
            int dy = y + 9 + step * 3;
            art.put(x + columns[i], dy, a(ScreenArt.ACID_PALE, SOLID));
            art.put(x + columns[i], dy + 1, a(ScreenArt.ACID_NEON, SOLID));
            if (step < 3) art.put(x + columns[i], dy + 2, a(ScreenArt.ACID_DEEP, SOLID));
        }
    }

    // ---------------------------------------------------------------- in the rain

    /** A puff of gas: centre and radius on the canvas, and its offset in the breathing cycle. */
    private record Puff(int x, int y, int r, int phase) {}

    /**
     * Toxic gas creeping in from the corners of the view: round puffs that overlap into clouds, a dark core, a lit
     * crown on each puff and a thin fringe, all breathing a little every second, with bubbles rising and popping in
     * them. Worse levels bring bigger clouds and more of them up the sides. A burn turns the gas into a red scald with
     * an orange crown for a moment. Puffs are centred outside the view, so only their rounded caps reach in.
     */
    static PixelImage exposed(AcidRainLevel level, int frame, boolean burned) {
        AcidRainLevel safe = level == null ? AcidRainLevel.ACID : level;
        PixelImage art = new PixelImage(256, 144);
        double grow = switch (safe) {
            case ACID -> 0;
            case TOXIC -> 4;
            case CHEMICAL -> 8;
        } + (burned ? 3 : 0);
        List<Puff> puffs = puffs(safe);
        int core = burned ? ScreenArt.DANGER : ScreenArt.ACID_DEEP;
        int body = burned ? ScreenArt.DANGER : ScreenArt.ACID;
        int crown = burned ? ScreenArt.SCALD : ScreenArt.ACID;
        for (int y = 0; y < 144; y++) {
            for (int x = 0; x < 256; x++) {
                double depth = -1, lit = 0;
                for (Puff puff : puffs) {
                    double r = puff.r() + grow + 1.3 * Math.sin(frame * 0.9 + puff.phase());
                    double dx = x - puff.x(), dy = y - puff.y();
                    double d = Math.sqrt(dx * dx + dy * dy);
                    double inside = r - d;
                    if (inside > depth) {
                        depth = inside;
                        // The side of a puff that faces the middle of the view catches the light.
                        double towardX = 128 - puff.x(), towardY = 40 - puff.y();
                        double norm = Math.max(1, Math.sqrt(towardX * towardX + towardY * towardY));
                        lit = d < 0.5 ? 0 : (dx * towardX + dy * towardY) / (d * norm);
                    }
                }
                if (depth <= 0) continue;
                // Three bands only (rim, body, core): every change of colour along a row costs the title more glyphs.
                int colour = depth < 1.5 ? a(crown, SOFT) : depth < 9 ? a(body, FAINT) : a(core, SOFT);
                art.put(x, y, colour);
            }
        }
        int bubbles = switch (safe) {
            case ACID -> 6;
            case TOXIC -> 9;
            case CHEMICAL -> 12;
        };
        for (int i = 0; i < bubbles; i++) {
            bubble(art, puffs.get(i % puffs.size()), i, frame, burned, safe == AcidRainLevel.CHEMICAL && i % 3 == 0);
        }
        return art;
    }

    /**
     * The clouds of a level: big puffs in the four corners (smaller at the top, where the sky stays open), and more up
     * the sides as it worsens.
     */
    private static List<Puff> puffs(AcidRainLevel level) {
        List<Puff> puffs = new ArrayList<>(List.of(
            // Bottom left and bottom right: the heaviest, beside the hotbar.
            new Puff(LEFT - 6, BOTTOM + 6, 30, 0), new Puff(LEFT + 22, BOTTOM + 14, 18, 2),
            new Puff(LEFT - 10, BOTTOM - 26, 16, 4),
            new Puff(RIGHT + 6, BOTTOM + 6, 30, 1), new Puff(RIGHT - 22, BOTTOM + 14, 18, 3),
            new Puff(RIGHT + 10, BOTTOM - 26, 16, 5),
            // Top left and top right, entering from the sides: the canvas ends above them in a 16:10 window, and a
            // puff cut there would show a straight edge.
            new Puff(LEFT - 14, TOP + 8, 21, 2), new Puff(LEFT + 4, TOP - 3, 12, 0),
            new Puff(RIGHT + 14, TOP + 8, 21, 3), new Puff(RIGHT - 4, TOP - 3, 12, 1)));
        if (level != AcidRainLevel.ACID) {
            puffs.add(new Puff(LEFT - 12, TOP + 34, 14, 5));
            puffs.add(new Puff(RIGHT + 12, TOP + 34, 14, 4));
            puffs.add(new Puff(LEFT - 14, BOTTOM - 52, 15, 1));
            puffs.add(new Puff(RIGHT + 14, BOTTOM - 52, 15, 0));
        }
        if (level == AcidRainLevel.CHEMICAL) {
            puffs.add(new Puff(LEFT - 14, 72, 15, 3));
            puffs.add(new Puff(RIGHT + 14, 72, 15, 2));
            puffs.add(new Puff(LEFT + 46, BOTTOM + 18, 16, 4));
            puffs.add(new Puff(RIGHT - 46, BOTTOM + 18, 16, 5));
        }
        return puffs;
    }

    /** A bubble rising in a puff: it swells over three seconds, pops and is gone a second. */
    private static void bubble(PixelImage art, Puff puff, int index, int frame, boolean burned, boolean yellow) {
        int phase = Math.floorMod(frame + hash(index, 41), 5);
        // Inside the part of the puff that shows: toward the middle of the view, a little to either side.
        double angle = Math.atan2(72 - puff.y(), 128 - puff.x()) + (hash(index, 31) % 90 - 45) * Math.PI / 180;
        double reach = puff.r() * 0.62 + hash(index, 37) % 4;
        int x = (int) Math.round(puff.x() + Math.cos(angle) * reach);
        int y = (int) Math.round(puff.y() + Math.sin(angle) * reach) - phase * 2;
        if (x < LEFT + 3 || x > RIGHT - 3 || y < TOP + 4 || y > BOTTOM - 4) return;
        if (x > 48 && x < 208 && y > 36 && y < 124) return;
        int colour = burned ? ScreenArt.SCALD : yellow ? ScreenArt.HAZARD : ScreenArt.ACID_NEON;
        switch (phase) {
            case 0 -> art.put(x, y, a(colour, SOFT));
            case 1 -> {
                ring(art, x, y, 1, a(colour, SOFT));
                art.put(x, y, a(ScreenArt.ACID_PALE, SOFT));
            }
            case 2 -> {
                ring(art, x, y, 2, a(colour, STRONG));
                art.put(x - 1, y - 1, a(ScreenArt.ACID_PALE, SOLID));
            }
            case 3 -> {
                // The pop: four specks flying off.
                art.put(x - 2, y - 3, a(colour, SOFT)).put(x + 2, y - 3, a(colour, SOFT));
                art.put(x - 3, y, a(colour, SOFT)).put(x + 3, y, a(colour, SOFT));
            }
            default -> { }
        }
    }

    private static void ring(PixelImage art, int cx, int cy, int r, int colour) {
        if (r == 1) {
            art.put(cx, cy - 1, colour).put(cx - 1, cy, colour).put(cx + 1, cy, colour).put(cx, cy + 1, colour);
            return;
        }
        for (int dx = -1; dx <= 1; dx++) {
            art.put(cx + dx, cy - 2, colour).put(cx + dx, cy + 2, colour);
        }
        for (int dy = -1; dy <= 1; dy++) {
            art.put(cx - 2, cy + dy, colour).put(cx + 2, cy + dy, colour);
        }
    }

    // ---------------------------------------------------------------- helpers

    private static int a(int colour, int alpha) {
        return PixelImage.rgba(colour & 0xffffff, alpha);
    }

    private static void row(PixelImage art, int from, int to, int y, int colour) {
        for (int x = Math.max(0, from); x < Math.min(256, to); x++) art.put(x, y, colour);
    }

    /** Smooth 1D value noise in -1..1, stable for a given input and salt. */
    private static double noise(double t, int salt) {
        int i = (int) Math.floor(t);
        double f = t - i;
        double u = f * f * (3 - 2 * f);
        double n0 = hash(i, salt) / (double) Integer.MAX_VALUE * 2 - 1;
        double n1 = hash(i + 1, salt) / (double) Integer.MAX_VALUE * 2 - 1;
        return n0 + (n1 - n0) * u;
    }

    /** A small stable number per index and salt, so bubbles and drops keep their place from frame to frame. */
    private static int hash(int index, int salt) {
        int h = index * 0x9E3779B1 + salt * 0x85EBCA77;
        h ^= h >>> 15;
        h *= 0x2C1B3C6D;
        h ^= h >>> 12;
        return h & 0x7fffffff;
    }

    static String clock(int seconds) {
        int safe = Math.max(0, seconds);
        return String.format(Locale.ROOT, "%d:%02d", safe / 60, safe % 60);
    }
}
