package dev.linqfy.bigCasares.modules.relleno;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RellenoLibroTest {

    private final AtomicLong now = new AtomicLong(10_000L);

    private RellenoLibro libro(List<String> phrases) {
        return new RellenoLibro(null, phrases, now::get, new Random(7));
    }

    @Test
    void eachReadGivesAPhraseAndNeverTheSameTwiceInARow() {
        RellenoLibro libro = libro(RellenoLibro.DEFAULT_PHRASES);
        UUID player = UUID.randomUUID();
        Set<String> seen = new HashSet<>();
        String previous = null;
        for (int i = 0; i < 200; i++) {
            String phrase = libro.read(player).orElseThrow();
            assertNotEquals(previous, phrase, "no repite la frase anterior");
            seen.add(phrase);
            previous = phrase;
            now.addAndGet(RellenoLibro.COOLDOWN_MILLIS);
        }
        assertEquals(RellenoLibro.DEFAULT_PHRASES.size(), seen.size(), "salen todas las frases");
    }

    @Test
    void readingAgainBeforeOneSecondSaysNothing() {
        RellenoLibro libro = libro(RellenoLibro.DEFAULT_PHRASES);
        UUID player = UUID.randomUUID();
        assertTrue(libro.read(player).isPresent());
        now.addAndGet(RellenoLibro.COOLDOWN_MILLIS - 1);
        assertEquals(Optional.empty(), libro.read(player));
        assertTrue(libro.read(UUID.randomUUID()).isPresent(), "la espera es de cada jugador");
        now.addAndGet(1);
        assertTrue(libro.read(player).isPresent());
    }

    @Test
    void aSinglePhraseStillWorksAndAnEmptyListUsesTheDefaults() {
        assertEquals("Ni una menos.", libro(List.of("Ni una menos.")).read(UUID.randomUUID()).orElseThrow());
        assertTrue(RellenoLibro.DEFAULT_PHRASES.contains(libro(List.of()).read(UUID.randomUUID()).orElseThrow()));
    }

    @Test
    void theShippedConfigHasTheSamePhrasesAsTheCode() throws IOException {
        try (Reader reader = new InputStreamReader(
            RellenoLibroTest.class.getResourceAsStream("/config.yml"), StandardCharsets.UTF_8)) {
            assertNotNull(reader);
            YamlConfiguration config = YamlConfiguration.loadConfiguration(reader);
            assertEquals(RellenoLibro.DEFAULT_PHRASES, RellenoLibro.phrases(config));
        }
        YamlConfiguration custom = new YamlConfiguration();
        custom.set("relleno.libro.frases", List.of("  Que sea ley.  ", " "));
        assertEquals(List.of("Que sea ley."), RellenoLibro.phrases(custom));
        assertEquals(RellenoLibro.DEFAULT_PHRASES, RellenoLibro.phrases(null));
    }
}
