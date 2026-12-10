package dev.linqfy.bigCasares.modules.worldpacks;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LootTableSanitizerTest {

    private static final String TABLE = """
        {
          "pools": [
            {
              "rolls": 1,
              "entries": [
                {"type": "minecraft:item", "name": "netherite_chestplate"},
                {"type": "minecraft:item", "name": "minecraft:netherite_sword"},
                {"type": "minecraft:item", "name": "minecraft:enchanted_golden_apple"},
                {"type": "minecraft:item", "name": "minecraft:elytra"},
                {"type": "minecraft:item", "name": "minecraft:golden_apple"},
                {"type": "minecraft:item", "name": "minecraft:diamond_chestplate"},
                {"type": "minecraft:item", "name": "minecraft:iron_sword"},
                {"type": "minecraft:item", "name": "minecraft:trident"},
                {"type": "minecraft:item", "name": "minecraft:snowball", "functions": [
                  {"function": "minecraft:set_custom_data", "tag": "{incendium:{item:'restless_nature'}}"}
                ]},
                {"type": "minecraft:item", "name": "minecraft:potion", "functions": [
                  {"function": "minecraft:set_name", "name": {"fallback": "Elixir of Undying"}}
                ]}
              ]
            }
          ]
        }
        """;

    @Test
    void terralithSpireDropsNetheriteButDowngradesDiamond(@TempDir Path temp) throws IOException {
        Path table = temp.resolve("table.json");
        Files.writeString(table, TABLE);

        assertTrue(LootTableSanitizer.sanitizeTable(table, "terralith:loot_table/spire/treasure.json"));

        List<String> names = names(table);
        assertFalse(names.contains("minecraft:enchanted_golden_apple"));
        assertFalse(names.contains("minecraft:elytra"));
        assertFalse(names.contains("minecraft:trident"));
        assertFalse(names.contains("minecraft:snowball"));
        assertFalse(names.contains("minecraft:potion"));
        assertTrue(names.contains("minecraft:iron_chestplate"), "netherite and diamond become iron");
        assertTrue(names.contains("minecraft:iron_sword"));
        assertTrue(names.contains("minecraft:golden_apple"));
    }

    @Test
    void incendiumNetheriteGearAndCustomDataAreRemoved(@TempDir Path temp) throws IOException {
        Path table = temp.resolve("table.json");
        Files.writeString(table, TABLE);

        assertTrue(LootTableSanitizer.sanitizeTable(table, "incendium:loot_table/castle/stand/helmet.json"));

        List<String> names = names(table);
        assertFalse(names.contains("minecraft:netherite_helmet"));
        assertFalse(names.contains("minecraft:netherite_chestplate"));
        assertFalse(names.contains("minecraft:netherite_sword"));
        assertFalse(names.contains("minecraft:enchanted_golden_apple"));
        assertTrue(names.contains("minecraft:diamond_chestplate"), "diamond is not downgraded in Incendium");
        assertTrue(names.contains("minecraft:golden_apple"));
    }

    @Test
    void secondPassLeavesTheTableUntouched(@TempDir Path temp) throws IOException {
        Path table = temp.resolve("table.json");
        Files.writeString(table, TABLE);

        assertTrue(LootTableSanitizer.sanitizeTable(table, "terralith:loot_table/spire/treasure.json"));
        String once = Files.readString(table);
        assertFalse(LootTableSanitizer.sanitizeTable(table, "terralith:loot_table/spire/treasure.json"));
        assertEquals(once, Files.readString(table));
    }

    private static List<String> names(Path table) throws IOException {
        JsonObject root = JsonParser.parseString(Files.readString(table)).getAsJsonObject();
        List<String> names = new ArrayList<>();
        collect(root, names);
        return names;
    }

    private static void collect(JsonElement element, List<String> names) {
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                collect(child, names);
            }
        } else if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            JsonElement name = object.get("name");
            if (name != null && name.isJsonPrimitive() && name.getAsString().contains("minecraft:")) {
                names.add(name.getAsString());
            }
            for (JsonElement child : object.asMap().values()) {
                collect(child, names);
            }
        }
    }
}
