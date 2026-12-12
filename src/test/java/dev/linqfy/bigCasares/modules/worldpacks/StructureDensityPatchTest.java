package dev.linqfy.bigCasares.modules.worldpacks;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StructureDensityPatchTest {

    @Test
    void towersBecomeLessDenseAndIdempotent(@TempDir Path temp) throws IOException {
        Path file = temp.resolve("data/structory_towers/worldgen/structure_set/towers.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
            {"placement":{"type":"minecraft:random_spread","spacing":40,"separation":10,"frequency":0.725}}
            """);

        assertEquals(1, StructureDensityPatch.apply(temp, WorldPackCatalog.STRUCTORY_TOWERS));
        JsonObject placement = readPlacement(file);
        assertEquals(55, placement.get("spacing").getAsInt());
        assertEquals(16, placement.get("separation").getAsInt());
        assertEquals(0.35, placement.get("frequency").getAsDouble(), 1.0E-9);
        assertEquals(0, StructureDensityPatch.apply(temp, WorldPackCatalog.STRUCTORY_TOWERS));
    }

    @Test
    void incendiumCompexesAreSpreadOutButKeepNoFrequency(@TempDir Path temp) throws IOException {
        Path file = temp.resolve("data/incendium/worldgen/structure_set/nether_complexes.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
            {"placement":{"type":"minecraft:random_spread","spacing":16,"separation":8}}
            """);

        assertEquals(1, StructureDensityPatch.apply(temp, WorldPackCatalog.INCENDIUM));
        JsonObject placement = readPlacement(file);
        assertEquals(20, placement.get("spacing").getAsInt());
        assertEquals(10, placement.get("separation").getAsInt());
        assertEquals(null, placement.get("frequency"));
    }

    private static JsonObject readPlacement(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject()
            .getAsJsonObject("placement");
    }
}
