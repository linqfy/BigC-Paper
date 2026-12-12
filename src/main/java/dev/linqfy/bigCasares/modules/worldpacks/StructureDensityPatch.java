package dev.linqfy.bigCasares.modules.worldpacks;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Lowers the density of the structure sets that otherwise turn exploration into a loot
 * shower. Values are spacing/separation in chunks; frequency is the vanilla 0..1 roll.
 */
final class StructureDensityPatch {

    private record Density(int spacing, int separation, Double frequency) {
    }

    private static final Map<String, Map<String, Density>> VALUES = Map.of(
        "structory-towers", Map.of(
            "towers", new Density(55, 16, 0.35),
            "nether_towers", new Density(48, 14, 0.40),
            "rare_towers", new Density(60, 18, 0.40),
            "ultra_rare_towers", new Density(90, 45, 0.50),
            "end_towers", new Density(90, 20, 0.25)
        ),
        "incendium", Map.of(
            "nether_complexes", new Density(20, 10, null),
            "lesser_structures", new Density(24, 12, null),
            "greater_structures", new Density(32, 16, null)
        )
    );

    private StructureDensityPatch() {
    }

    static int apply(Path packRoot, String packId) throws IOException {
        Map<String, Density> sets = VALUES.get(packId);
        if (sets == null) {
            return 0;
        }
        Path directory = packId.equals(WorldPackCatalog.STRUCTORY_TOWERS)
            ? packRoot.resolve("data/structory_towers/worldgen/structure_set")
            : packRoot.resolve("data/" + packId + "/worldgen/structure_set");
        if (!Files.isDirectory(directory)) {
            return 0;
        }
        int changed = 0;
        for (Map.Entry<String, Density> entry : sets.entrySet()) {
            Path file = directory.resolve(entry.getKey() + ".json");
            if (!Files.isRegularFile(file)) {
                continue;
            }
            JsonObject root = WorldPackJson.readObject(file);
            JsonElement placementElement = root.get("placement");
            if (placementElement == null || !placementElement.isJsonObject()) {
                continue;
            }
            JsonObject placement = placementElement.getAsJsonObject();
            Density density = entry.getValue();
            boolean local = setInt(placement, "spacing", density.spacing());
            local |= setInt(placement, "separation", density.separation());
            if (density.frequency() != null) {
                local |= setDouble(placement, "frequency", density.frequency());
            }
            if (local) {
                WorldPackJson.write(file, root);
                changed++;
            }
        }
        return changed;
    }

    private static boolean setInt(JsonObject object, String key, int value) {
        JsonElement current = object.get(key);
        if (current != null && current.isJsonPrimitive()
            && current.getAsJsonPrimitive().isNumber()
            && current.getAsInt() == value) {
            return false;
        }
        object.addProperty(key, value);
        return true;
    }

    private static boolean setDouble(JsonObject object, String key, double value) {
        JsonElement current = object.get(key);
        if (current != null && current.isJsonPrimitive()
            && current.getAsJsonPrimitive().isNumber()
            && Math.abs(current.getAsDouble() - value) < 1.0E-9) {
            return false;
        }
        object.addProperty(key, value);
        return true;
    }
}
