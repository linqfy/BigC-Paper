package dev.linqfy.bigCasares.modules.caichet;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Poner una cama en las dimensiones de cai chet: el cartel pedido, el reloj en los dos packs y la muerte. */
class ForbiddenBedsTest {

    @Test
    void theMessageIsTheOneAskedFor() {
        assertEquals("Nunca duermas en los sueños", ForbiddenBeds.MESSAGE);
    }

    @Test
    void theClockIsInBothPacks() throws IOException {
        String font = Files.readString(Path.of("resourcepack/java/assets/caichet/font/reloj.json"));
        assertTrue(font.contains("caichet:font/reloj_sueno.png"));
        assertTrue(Files.isRegularFile(Path.of("resourcepack/java/assets/caichet/textures/font/reloj_sueno.png")));
        assertTrue(Files.isRegularFile(Path.of("resourcepack/bedrock/font/glyph_E2.png")));
    }

    @Test
    void theBedrockGlyphsDoNotShareLetters() {
        Set<String> glyphs = new HashSet<>();
        for (BackroomsKind kind : BackroomsKind.values()) {
            assertTrue(glyphs.add(JumpscareFrames.bedrockGlyph(kind)));
        }
        for (int frame = 0; frame < MemoryFrames.COUNT; frame++) {
            assertTrue(glyphs.add(MemoryFrames.bedrockGlyph(frame)));
        }
        assertTrue(glyphs.add(ForbiddenBeds.CLOCK_BEDROCK));
    }

    /** Si sale antes de morir se cobra al volver, cuando ya no es invulnerable por estar cargando. */
    @Test
    void theRejoinWaitsForTheClientToLoad() {
        assertTrue(ForbiddenBeds.REJOIN_DELAY > 60);
    }
}
