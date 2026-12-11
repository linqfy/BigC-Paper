package dev.linqfy.bigCasares.modules.worldpacks;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldPackPatcherTest {

    @Test
    void incendiumArtifactTablesAndToastAreNeutralized(@TempDir Path temp) throws IOException {
        Path artifact = temp.resolve("data/incendium/loot_table/artifact/weapon/greatsword.json");
        Files.createDirectories(artifact.getParent());
        Files.writeString(artifact, "{\"pools\":[{\"rolls\":1,\"entries\":[]}]}");
        Path toast = temp.resolve("data/incendium/function/technical/toast.mcfunction");
        Files.createDirectories(toast.getParent());
        Files.writeString(toast, "say hello");
        Path recipe = temp.resolve("data/incendium/recipe/upgrade_elytra.json");
        Files.createDirectories(recipe.getParent());
        Files.writeString(recipe, "{}");

        new WorldPackPatcher(true, false).patch(
            WorldPackCatalog.byId(WorldPackCatalog.INCENDIUM).orElseThrow(), temp);

        assertEquals(0, JsonParser.parseString(Files.readString(artifact)).getAsJsonObject()
            .getAsJsonArray("pools").size());
        assertEquals("return 0" + System.lineSeparator(), Files.readString(toast));
        assertFalse(Files.exists(recipe));
    }


    @Test
    void hazmatSetIsKeptAsLeatherArmorWithPoisonProtection(@TempDir Path temp) throws IOException {
        Path hazmat = temp.resolve("data/incendium/loot_table/artifact/tool/hazmat_helm.json");
        write(hazmat, """
            {"pools":[{"rolls":1,"entries":[{
              "type":"minecraft:item",
              "name":"minecraft:leather_helmet",
              "functions":[
                {"function":"minecraft:set_name","name":{"fallback":"Hazmat Helmet"}},
                {"function":"minecraft:set_attributes","modifiers":[
                  {"attribute":"minecraft:armor","amount":3,"operation":"add_value","slot":"head"}
                ]},
                {"function":"minecraft:set_components","components":{
                  "minecraft:custom_data":{"incendium":{"item":"hazmat_suit"}},
                  "minecraft:enchantments":{"incendium:poison_protection":1}
                }}
              ]
            }]}]}
            """);

        new WorldPackPatcher(true, false).patch(
            WorldPackCatalog.byId(WorldPackCatalog.INCENDIUM).orElseThrow(), temp);

        String patched = Files.readString(hazmat);
        assertEquals(1, JsonParser.parseString(patched).getAsJsonObject()
            .getAsJsonArray("pools").size());
        assertFalse(patched.contains("set_attributes"));
        assertTrue(patched.contains("hazmat_suit"));
        assertTrue(patched.contains("incendium:poison_protection"));
    }

    @Test
    void sanitizesDeclaredOverlayLoot(@TempDir Path temp) throws IOException {
        write(temp.resolve("pack.mcmeta"), """
            {"overlays":{"entries":[{"directory":"modern","min_format":107,"max_format":[107,1]}]}}
            """);
        Path loot = temp.resolve("modern/data/structory_towers/loot_table/top/ocean_pillar_top.json");
        write(loot, """
            {"pools":[{"rolls":1,"entries":[{"type":"minecraft:item","name":"minecraft:enchanted_golden_apple"},
            {"type":"minecraft:item","name":"minecraft:apple"}]}]}
            """);
        new WorldPackPatcher(true, false).patch(
            WorldPackCatalog.byId(WorldPackCatalog.STRUCTORY_TOWERS).orElseThrow(), temp);
        assertFalse(Files.readString(loot).contains("enchanted_golden_apple"));
        assertTrue(Files.readString(loot).contains("minecraft:apple"));
    }

    @Test
    void commonMapMetadataIsMergedIntoEveryPack(@TempDir Path temp) throws IOException {
        Path first = temp.resolve("first");
        Path second = temp.resolve("second");
        write(first.resolve("data/c/worldgen/biome_colors.json"), "{\"terralith:a\":{\"r\":1}}");
        write(second.resolve("data/c/worldgen/biome_colors.json"), "{\"incendium:b\":{\"r\":2}}");
        write(first.resolve("data/c/worldgen/structure_icons.json"), "{\"terralith:t\":{\"item\":\"stone\"}}");
        write(second.resolve("data/c/worldgen/structure_icons.json"), "{\"incendium:i\":{\"item\":\"gold\"}}");

        new WorldPackPatcher(true, false).mergeCommonMetadata(java.util.List.of(first, second));

        for (Path root : java.util.List.of(first, second)) {
            assertEquals(2, JsonParser.parseString(Files.readString(
                root.resolve("data/c/worldgen/biome_colors.json"))).getAsJsonObject().size());
            assertEquals(2, JsonParser.parseString(Files.readString(
                root.resolve("data/c/worldgen/structure_icons.json"))).getAsJsonObject().size());
        }
        assertTrue(Files.readString(first.resolve("data/c/worldgen/biome_colors.json"))
            .contains("incendium:b"));
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }
}
