package dev.linqfy.bigCasares.modules.resourcepack;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatapackAssetMergerTest {

    @Test
    void mergesItemCasesAndLanguageAndForcesTextures(@TempDir Path temp) throws IOException {
        Path first = temp.resolve("a/assets");
        Path second = temp.resolve("b/assets");
        write(first.resolve("minecraft/items/trial_key.json"), """
            {"model":{"type":"minecraft:select","property":"minecraft:component","component":"minecraft:item_name",
            "cases":[{"when":["First Key","Shared Key"],"model":{"type":"minecraft:model","model":"first:key"}}],
            "fallback":{"type":"minecraft:model","model":"minecraft:item/trial_key"}}}
            """);
        write(second.resolve("minecraft/items/trial_key.json"), """
            {"model":{"type":"minecraft:select","property":"minecraft:component","component":"minecraft:item_name",
            "cases":[{"when":"Second Key","model":{"type":"minecraft:model","model":"second:key"}},
            {"when":"Shared Key","model":{"type":"minecraft:model","model":"second:shared"}}],
            "fallback":{"type":"minecraft:model","model":"minecraft:item/trial_key"}}}
            """);
        write(first.resolve("minecraft/lang/en_us.json"), "{\"one\":\"One\"}");
        write(second.resolve("minecraft/lang/en_us.json"), "{\"two\":\"Two\"}");
        write(second.resolve("dnt/textures/item/key.png"), "png");

        Path javaRoot = temp.resolve("java");
        new DatapackAssetMerger().merge(List.of(second, first), javaRoot);

        var definition = JsonParser.parseString(Files.readString(
            javaRoot.resolve("assets/minecraft/items/trial_key.json"))).getAsJsonObject();
        var cases = definition.getAsJsonObject("model").getAsJsonArray("cases");
        Map<String, String> models = new LinkedHashMap<>();
        for (var entry : cases) {
            var selected = entry.getAsJsonObject();
            models.put(selected.get("when").getAsString(), selected.getAsJsonObject("model").get("model").getAsString());
        }
        assertEquals(Map.of("First Key", "first:key", "Second Key", "second:key", "Shared Key", "second:shared"), models);
        assertEquals(models.size(), cases.size());
        var language = JsonParser.parseString(Files.readString(
            javaRoot.resolve("assets/minecraft/lang/en_us.json"))).getAsJsonObject();
        assertEquals("One", language.get("one").getAsString());
        assertEquals("Two", language.get("two").getAsString());
        assertTrue(Files.isRegularFile(javaRoot.resolve("assets/dnt/textures/item/key.png")));
    }

    @Test
    void invalidDatapackDefinitionDoesNotOverwriteTheExistingOne(@TempDir Path temp) throws IOException {
        Path javaRoot = temp.resolve("java");
        Path asset = javaRoot.resolve("assets/minecraft/items/trial_key.json");
        String original = "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"minecraft:item/trial_key\"}}";
        write(asset, original);
        Path incoming = temp.resolve("pack/assets");
        write(incoming.resolve("minecraft/items/trial_key.json"), "{\"model\":");

        assertThrows(IOException.class, () -> new DatapackAssetMerger().merge(List.of(incoming), javaRoot));
        assertEquals(original, Files.readString(asset));
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }
}
