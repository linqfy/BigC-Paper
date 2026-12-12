package dev.linqfy.bigCasares.modules.alexscaves;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The note block states go to Bedrock through Geyser's API, one custom block each, not through the mapping file. */
class NoteBlockOverridesTest {
    private static String mapping() throws IOException {
        try (InputStream stream = NoteBlockOverridesTest.class.getClassLoader()
            .getResourceAsStream("alexscaves/geyser/alexscaves-blocks.json")) {
            assertNotNull(stream);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void everyNoteBlockStateBecomesItsOwnBlock() throws IOException {
        List<NoteBlockOverrides.Override> overrides = NoteBlockOverrides.parse(mapping());
        assertEquals(461, overrides.size());
        Set<String> names = new HashSet<>();
        Set<String> states = new HashSet<>();
        for (NoteBlockOverrides.Override override : overrides) {
            assertTrue(names.add(override.name()), "unique Bedrock name: " + override.name());
            assertTrue(states.add(override.javaState()), "one block per state: " + override.javaState());
            assertTrue(override.javaState().matches(
                "minecraft:note_block\\[instrument=[a-z_]+,note=\\d+,powered=(true|false)]"), override.javaState());
            assertFalse(override.materials().isEmpty(), override.name());
            override.materials().values().forEach(material -> assertNotNull(material.texture()));
        }
        NoteBlockOverrides.Override bomb = overrides.stream()
            .filter(override -> override.javaState().equals("minecraft:note_block[instrument=bit,note=10,powered=true]"))
            .findFirst().orElseThrow();
        assertTrue(bomb.name().contains("nuclear_bomb"), bomb.name());
    }

    @Test
    void theInstalledMappingKeepsOnlyTheOtherBases() throws IOException {
        JsonObject blocks = JsonParser.parseString(NoteBlockOverrides.fileMappings(mapping(), true))
            .getAsJsonObject().getAsJsonObject("blocks");
        assertFalse(blocks.has("minecraft:note_block"));
        assertTrue(blocks.has("minecraft:tripwire"));
        assertTrue(blocks.has("minecraft:chorus_plant"));
        assertTrue(blocks.has("minecraft:petrified_oak_slab"));
    }

    @Test
    void fallbackLeavesVanillaTripwireAndChorusUnmapped() throws IOException {
        JsonObject blocks = JsonParser.parseString(NoteBlockOverrides.fileMappings(mapping(), false))
            .getAsJsonObject().getAsJsonObject("blocks");
        assertFalse(blocks.has("minecraft:note_block"));
        assertFalse(blocks.has("minecraft:tripwire"));
        assertFalse(blocks.has("minecraft:chorus_plant"));
        assertTrue(blocks.has("minecraft:petrified_oak_slab"));
    }
}
