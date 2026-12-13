package dev.linqfy.bigCasares.modules.acidrain;

import dev.linqfy.bigCasares.modules.tideframe.PixelImage;
import dev.linqfy.bigCasares.modules.tideframe.ScreenArt;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The storm drawn on the screen goes through the panel shader, which only draws the colours and opacities it knows:
 * a pixel of any other colour would vanish or show as a stray block in the game.
 */
class AcidRainScreensTest {
    private static final Set<Integer> ALPHAS = Set.of(56, 128, 242, 255);

    @Test
    void everyPixelUsesAColourAndOpacityTheShaderDraws() {
        Set<Integer> known = new HashSet<>();
        for (int colour : ScreenArt.OVERLAY_COLOURS) known.add(colour & 0xffffff);
        for (int text : new int[] {ScreenArt.WHITE, ScreenArt.YELLOW}) {
            known.add(text & 0xffffff);
            known.add((text & 0xfcfcfc) >>> 2); // the text shadow
        }
        for (PixelImage art : allFrames()) {
            for (int y = 0; y < art.height(); y++) {
                for (int x = 0; x < art.width(); x++) {
                    int argb = art.get(x, y);
                    int alpha = argb >>> 24;
                    if (alpha == 0) continue;
                    assertTrue(ALPHAS.contains(alpha), "opacity " + alpha + " at " + x + "," + y);
                    assertTrue(known.contains(argb & 0xffffff),
                        "colour " + Integer.toHexString(argb & 0xffffff) + " at " + x + "," + y);
                }
            }
        }
    }

    @Test
    void theAcidStaysOnTheEdgesAndLeavesTheViewClear() {
        for (AcidRainLevel level : AcidRainLevel.values()) {
            PixelImage art = AcidRainScreens.exposed(level, 3, false);
            for (boolean burn : new boolean[] {false, true}) {
                PixelImage frame = AcidRainScreens.exposed(level, 3, burn);
                for (int y = 40; y < 120; y++) {
                    for (int x = 56; x < 200; x++) {
                        assertEquals(0, frame.get(x, y), "the sightline stays clear during a burn too");
                    }
                }
            }
            assertEquals(0, art.get(128, AcidRainScreens.TOP + 2), "no solid header");
            assertTrue(covered(art) > 0);
            assertFalse(java.util.Arrays.equals(pixels(art), pixels(AcidRainScreens.exposed(level, 8, false))));
        }
    }

    @Test
    void worseLevelsCoverMoreAndOnlyABurnShowsRed() {
        assertTrue(covered(AcidRainScreens.exposed(AcidRainLevel.CHEMICAL, 0, false))
            > covered(AcidRainScreens.exposed(AcidRainLevel.ACID, 0, false)));
        assertFalse(has(AcidRainScreens.exposed(AcidRainLevel.TOXIC, 2, false), ScreenArt.DANGER));
        assertTrue(has(AcidRainScreens.exposed(AcidRainLevel.TOXIC, 2, true), ScreenArt.DANGER));
    }

    @Test
    void theWarningHasReadableTextAndAnUrgentCountdownInsideBothViewportCrops() {
        PixelImage sign = AcidRainScreens.warning(25, 30, 0);
        assertTrue(has(sign, ScreenArt.WHITE) && has(sign, ScreenArt.ACID_PALE));
        assertTrue(has(AcidRainScreens.warning(4, 30, 0), ScreenArt.HAZARD));
        assertFalse(has(sign, ScreenArt.HAZARD));
        assertFalse(java.util.Arrays.equals(pixels(sign), pixels(AcidRainScreens.warning(24, 30, 0))));
        for (int y = 0; y < sign.height(); y++) {
            for (int x = 0; x < sign.width(); x++) {
                if (x < 12 || x > 243 || y < 7 || y > 36) assertEquals(0, sign.get(x, y));
            }
        }
        assertEquals("0:25", AcidRainScreens.clock(25));
        assertEquals("1:05", AcidRainScreens.clock(65));
        assertEquals("0:00", AcidRainScreens.clock(-3));
        assertFalse(java.util.Arrays.equals(pixels(sign), pixels(AcidRainScreens.warning(25, 30, 1))));
    }

    private static List<PixelImage> allFrames() {
        List<PixelImage> frames = new java.util.ArrayList<>();
        for (int frame = 0; frame < 4; frame++) {
            frames.add(AcidRainScreens.warning(30 - frame, 30, frame));
            frames.add(AcidRainScreens.warning(9 - frame, 30, frame));
            frames.add(AcidRainScreens.warning(4 - frame, 30, frame));
            for (AcidRainLevel level : AcidRainLevel.values()) {
                frames.add(AcidRainScreens.exposed(level, frame, false));
                frames.add(AcidRainScreens.exposed(level, frame, true));
            }
        }
        return frames;
    }

    private static int covered(PixelImage art) {
        int count = 0;
        for (int y = 0; y < art.height(); y++) {
            for (int x = 0; x < art.width(); x++) {
                if ((art.get(x, y) >>> 24) >= 128) count++;
            }
        }
        return count;
    }

    private static boolean has(PixelImage art, int colour) {
        for (int y = 0; y < art.height(); y++) {
            for (int x = 0; x < art.width(); x++) {
                int argb = art.get(x, y);
                if ((argb >>> 24) != 0 && (argb & 0xffffff) == (colour & 0xffffff)) return true;
            }
        }
        return false;
    }

    private static int[] pixels(PixelImage art) {
        int[] out = new int[art.width() * art.height()];
        for (int y = 0; y < art.height(); y++) {
            for (int x = 0; x < art.width(); x++) out[y * art.width() + x] = art.get(x, y);
        }
        return out;
    }
}
