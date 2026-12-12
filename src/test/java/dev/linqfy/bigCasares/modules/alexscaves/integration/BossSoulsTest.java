package dev.linqfy.bigCasares.modules.alexscaves.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every boss of the module has a soul, and every soul its texture, model, Bedrock icon and Geyser mapping. */
class BossSoulsTest {
    @Test
    void everyBossHasASoul() {
        assertEquals(BossIntegrationRules.BOSS_IDS, BossSouls.SOULS.keySet());
    }

    @Test
    void everySoulHasItsJavaAndBedrockAssets() throws IOException {
        Path pack = Path.of("resourcepack");
        JsonObject icons = JsonParser.parseString(Files.readString(
            pack.resolve("bedrock/textures/item_texture.alexscaves_almas.json"))).getAsJsonObject()
            .getAsJsonObject("texture_data");
        Set<String> mapped = new HashSet<>();
        try (InputStream stream = getClass().getClassLoader().getResourceAsStream("alexscaves/geyser/alexscaves-souls.json")) {
            assertNotNull(stream);
            JsonArray definitions = JsonParser.parseString(new String(stream.readAllBytes(), StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonObject("items").getAsJsonArray("minecraft:echo_shard");
            for (JsonElement definition : definitions) {
                mapped.add(definition.getAsJsonObject().get("model").getAsString());
            }
        }
        for (String boss : BossSouls.SOULS.keySet()) {
            String key = "soul_" + boss;
            assertEquals("alexscaves:" + key, BossSouls.SOULS.get(boss).itemModel(boss).toString());
            assertTrue(Files.isRegularFile(pack.resolve("java/assets/alexscaves/items/" + key + ".json")), key);
            assertTrue(Files.isRegularFile(pack.resolve("java/assets/alexscaves/models/item/" + key + ".json")), key);
            assertTrue(Files.isRegularFile(pack.resolve("java/assets/alexscaves/textures/item/" + key + ".png")), key);
            assertTrue(Files.isRegularFile(pack.resolve("bedrock/textures/alexscaves/item/" + key + ".png")), key);
            assertTrue(icons.has("alexscaves_" + key), key);
            assertTrue(mapped.contains("alexscaves:" + key), key);
        }
    }
}
