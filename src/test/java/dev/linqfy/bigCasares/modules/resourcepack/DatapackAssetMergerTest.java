package dev.linqfy.bigCasares.modules.resourcepack;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatapackAssetMergerTest {

    @Test
    void mergesItemCasesAndLanguageAndForcesTextures(@TempDir Path temp) throws IOException {
        Path first = temp.resolve("a/assets");
        Path second = temp.resolve("b/assets");
        write(first.resolve("minecraft/items/trial_key.json"), """
            {"model":{"type":"minecraft:select","property":"minecraft:component","component":"minecraft:item_name",
            "cases":[{"when":"First Key","model":{"type":"minecraft:model","model":"first:key"}}],
            "fallback":{"type":"minecraft:model","model":"minecraft:item/trial_key"}}}
            """);
        write(second.resolve("minecraft/items/trial_key.json"), """
            {"model":{"type":"minecraft:select","property":"minecraft:component","component":"minecraft:item_name",
            "cases":[{"when":"Second Key","model":{"type":"minecraft:model","model":"second:key"}}],
            "fallback":{"type":"minecraft:model","model":"minecraft:item/trial_key"}}}
            """);
        write(first.resolve("minecraft/lang/en_us.json"), "{\"one\":\"One\"}");
        write(second.resolve("minecraft/lang/en_us.json"), "{\"two\":\"Two\"}");
        write(second.resolve("dnt/textures/item/key.png"), "png");

        Path javaRoot = temp.resolve("java");
        new DatapackAssetMerger().merge(List.of(first, second), javaRoot);

        var definition = JsonParser.parseString(Files.readString(
            javaRoot.resolve("assets/minecraft/items/trial_key.json"))).getAsJsonObject();
        assertEquals(2, definition.getAsJsonObject("model").getAsJsonArray("cases").size());
        var language = JsonParser.parseString(Files.readString(
            javaRoot.resolve("assets/minecraft/lang/en_us.json"))).getAsJsonObject();
        assertEquals("One", language.get("one").getAsString());
        assertEquals("Two", language.get("two").getAsString());
        assertTrue(Files.isRegularFile(javaRoot.resolve("assets/dnt/textures/item/key.png")));
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }
}
