package dev.linqfy.bigCasares.modules.relleno;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RellenoCarasTest {

    private static final Path ASSETS = Path.of("resourcepack/java/assets/relleno");

    @Test
    void everyFaceFrameAndPlaceHasItsOwnLetter() {
        Set<Character> seen = new HashSet<>();
        for (int face = 0; face < RellenoCaras.FACES; face++) {
            for (int wobble = 0; wobble < RellenoCaras.WOBBLES; wobble++) {
                for (int place = 0; place < RellenoCaras.PLACES; place++) {
                    assertTrue(seen.add(RellenoCaras.glyph(face, wobble, place)));
                }
            }
        }
        assertEquals(RellenoCaras.FACES * RellenoCaras.WOBBLES * RellenoCaras.PLACES, seen.size());
        assertThrows(IllegalArgumentException.class, () -> RellenoCaras.glyph(RellenoCaras.FACES, 0, 0));
    }

    @Test
    void theFontDrawsEveryLetterTheTripUsesFromAnExistingImage() throws IOException {
        String font = Files.readString(ASSETS.resolve("font/caras.json"));
        for (int face = 0; face < RellenoCaras.FACES; face++) {
            for (int wobble = 0; wobble < RellenoCaras.WOBBLES; wobble++) {
                String file = "cara_" + face + "_" + wobble + ".png";
                assertTrue(font.contains("relleno:font/" + file), file);
                BufferedImage image = ImageIO.read(ASSETS.resolve("textures/font/" + file).toFile());
                assertTrue(image.getWidth() <= 256 && image.getHeight() <= 256, file);
                for (int place = 0; place < RellenoCaras.PLACES; place++) {
                    assertTrue(font.contains(escape(RellenoCaras.glyph(face, wobble, place))), file + " " + place);
                }
            }
        }
        assertTrue(font.contains(escape(RellenoCaras.NO_GAP)));
        for (char shift : RellenoCaras.SHIFTS) {
            assertTrue(font.contains(escape(shift)));
        }
    }

    /** El cliente descarta la fuente entera (y dibuja cuadrados) si una imagen tiene el ascent más alto que su altura. */
    @Test
    void everyImageOfTheFontIsValidForTheClient() throws IOException {
        JsonObject font = JsonParser.parseString(Files.readString(ASSETS.resolve("font/caras.json"))).getAsJsonObject();
        int bitmaps = 0;
        for (JsonElement element : font.getAsJsonArray("providers")) {
            JsonObject provider = element.getAsJsonObject();
            if (!"bitmap".equals(provider.get("type").getAsString())) {
                continue;
            }
            bitmaps++;
            int ascent = provider.get("ascent").getAsInt();
            int height = provider.get("height").getAsInt();
            assertTrue(ascent <= height, provider.get("file").getAsString() + ": ascent " + ascent + " > " + height);
            assertEquals(1, provider.getAsJsonArray("chars").size());
        }
        assertEquals(RellenoCaras.FACES * RellenoCaras.WOBBLES * RellenoCaras.PLACES, bitmaps);
    }

    @Test
    void aFrameShowsOneOrTwoDifferentFacesAndOnlyFontLetters() {
        Random random = new Random(7);
        Set<Character> allowed = new HashSet<>(RellenoCaras.SHIFTS);
        int first = RellenoCaras.FIRST_GLYPH;
        int last = first + RellenoCaras.FACES * RellenoCaras.WOBBLES * RellenoCaras.PLACES;
        for (int tick = 0; tick < 400; tick++) {
            String frame = RellenoCaras.frame(tick, random);
            Set<Integer> faces = new HashSet<>();
            int count = 0;
            for (char c : frame.toCharArray()) {
                if (c >= first && c < last) {
                    count++;
                    faces.add((c - first) / (RellenoCaras.WOBBLES * RellenoCaras.PLACES));
                } else {
                    assertTrue(allowed.contains(c), "letra suelta " + Integer.toHexString(c));
                }
            }
            assertTrue(count == 1 || count == 2, frame);
            assertEquals(count, faces.size(), "las dos caras son distintas");
        }
    }

    @Test
    void theFacesWobbleAndChangeTint() {
        assertFalse(RellenoCaras.wobbleAt(0) == RellenoCaras.wobbleAt(RellenoCaras.TICKS_PER_FRAME));
        assertEquals(RellenoCaras.wobbleAt(0), RellenoCaras.wobbleAt(RellenoCaras.TICKS_PER_FRAME * RellenoCaras.WOBBLES));
        Set<Integer> tints = new HashSet<>();
        for (int tick = 0; tick < 200; tick++) {
            tints.add(RellenoCaras.tintAt(tick));
        }
        assertEquals(RellenoCaras.TINTS.size(), tints.size());
    }

    @Test
    void tripSettingsHaveDefaultsAndLimits() {
        RellenoViajeSettings defaults = RellenoViajeSettings.from(null);
        assertEquals(new RellenoViajeSettings(20, 3, 2, 1, true), defaults, "20 s de náuseas III, lentitud II, hambre I");
        assertEquals(20 * 20, defaults.ticks());
        RellenoViajeSettings clamped = new RellenoViajeSettings(100_000, 99, -1, 4, false);
        assertEquals(RellenoViajeSettings.MAX_SECONDS, clamped.seconds());
        assertEquals(RellenoViajeSettings.MAX_LEVEL, clamped.nauseaLevel());
        assertEquals(0, clamped.slownessLevel());
        assertEquals(4, clamped.hungerLevel());
        assertEquals(0, new RellenoViajeSettings(-5, 3, 2, 1, true).seconds());
    }

    private static String escape(char c) {
        return "\\" + String.format("u%04x", (int) c);
    }
}
