package dev.linqfy.bigCasares.modules.worldpacks;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Server-local balance patches for the installed packs. The archive is unpacked into a
 * staging folder and patched there, so a crash never leaves a half-written datapack and
 * the upstream archive in the cache stays byte-identical to the official release.
 */
public final class WorldPackPatcher {

    /** Bump when a patch changes so already-installed packs are patched again. */
    public static final int REVISION = 2;

    private static final List<String> TOAST_FUNCTIONS = List.of(
        "data/terralith/function/toast.mcfunction",
        "data/terralith/functions/toast.mcfunction",
        "data/incendium/function/technical/toast.mcfunction",
        "data/nullscape/function/toast.mcfunction"
    );

    private static final List<String> COMMON_METADATA = List.of(
        "data/c/worldgen/biome_colors.json",
        "data/c/worldgen/structure_icons.json"
    );

    private final boolean lootPatch;
    private final boolean densityPatch;

    public WorldPackPatcher(boolean lootPatch, boolean densityPatch) {
        this.lootPatch = lootPatch;
        this.densityPatch = densityPatch;
    }

    public void patch(WorldPack pack, Path root) throws IOException {
        patchDirectory(pack, root);
        Path manifest = root.resolve("pack.mcmeta");
        if (!Files.isRegularFile(manifest)) return;
        JsonObject metadata = WorldPackJson.readObject(manifest);
        JsonObject overlays = metadata.getAsJsonObject("overlays");
        if (overlays == null || !overlays.has("entries")) return;
        for (JsonElement entry : overlays.getAsJsonArray("entries")) {
            String directory = entry.getAsJsonObject().get("directory").getAsString();
            Path overlay = root.resolve(directory).normalize();
            if (!overlay.startsWith(root.normalize()) || overlay.equals(root.normalize())) {
                throw new IOException("Overlay must be located inside the datapack: " + directory);
            }
            if (Files.isDirectory(overlay)) patchDirectory(pack, overlay);
        }
    }

    private void patchDirectory(WorldPack pack, Path root) throws IOException {
        silenceToast(root);
        if (lootPatch) {
            LootTableSanitizer.sanitize(root);
        }
        if (WorldPackCatalog.INCENDIUM.equals(pack.id())) {
            emptyArtifactTables(root);
            stripHazmatAttributes(root);
            Files.deleteIfExists(root.resolve("data/incendium/recipe/upgrade_elytra.json"));
        }
        if (densityPatch) {
            StructureDensityPatch.apply(root, pack.id());
        }
    }

    /**
     * The Stardust packs each replace {@code c:worldgen/biome_colors.json} and
     * {@code structure_icons.json}; these are plain JSON, not tags, so without a merge only
     * the last-loaded pack keeps its map metadata. Every installed pack receives the union.
     */
    public void mergeCommonMetadata(List<Path> installedRoots) throws IOException {
        if (installedRoots.size() < 2) {
            return;
        }
        for (String relative : COMMON_METADATA) {
            Map<String, JsonElement> union = new LinkedHashMap<>();
            for (Path root : installedRoots) {
                Path file = root.resolve(relative);
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                WorldPackJson.readObject(file).entrySet().forEach(entry -> union.put(entry.getKey(), entry.getValue()));
            }
            if (union.isEmpty()) {
                continue;
            }
            JsonObject merged = new JsonObject();
            union.forEach(merged::add);
            for (Path root : installedRoots) {
                Path file = root.resolve(relative);
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                JsonObject existing = WorldPackJson.readObject(file);
                if (!existing.equals(merged)) {
                    WorldPackJson.write(file, merged);
                }
            }
        }
    }

    private static void silenceToast(Path root) throws IOException {
        for (String relative : TOAST_FUNCTIONS) {
            Path file = root.resolve(relative);
            if (!Files.isRegularFile(file)) {
                continue;
            }
            String content = "return 0" + System.lineSeparator();
            if (!Files.readString(file, StandardCharsets.UTF_8).equals(content)) {
                Files.writeString(file, content, StandardCharsets.UTF_8);
            }
        }
    }

    private static void emptyArtifactTables(Path root) throws IOException {
        Path directory = root.resolve("data/incendium/loot_table/artifact");
        if (!Files.isDirectory(directory)) {
            return;
        }
        List<Path> tables;
        try (Stream<Path> files = Files.walk(directory)) {
            tables = files.filter(Files::isRegularFile)
                .filter(path -> path.getFileName().toString().endsWith(".json"))
                .filter(path -> !path.getFileName().toString().startsWith("hazmat_"))
                .toList();
        }
        JsonObject empty = new JsonObject();
        empty.add("pools", new com.google.gson.JsonArray());
        for (Path table : tables) {
            WorldPackJson.write(table, empty);
        }
    }

    /** Keeps the Hazmat set cosmetic/utility: leather armor stats plus Incendium's poison protection. */
    private static void stripHazmatAttributes(Path root) throws IOException {
        Path directory = root.resolve("data/incendium/loot_table/artifact/tool");
        if (!Files.isDirectory(directory)) {
            return;
        }
        List<Path> tables;
        try (Stream<Path> files = Files.list(directory)) {
            tables = files.filter(Files::isRegularFile)
                .filter(path -> path.getFileName().toString().startsWith("hazmat_"))
                .filter(path -> path.getFileName().toString().endsWith(".json"))
                .toList();
        }
        for (Path table : tables) {
            JsonObject json = WorldPackJson.readObject(table);
            if (removeSetAttributes(json)) {
                WorldPackJson.write(table, json);
            }
        }
    }

    private static boolean removeSetAttributes(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return false;
        }
        if (element.isJsonArray()) {
            com.google.gson.JsonArray array = element.getAsJsonArray();
            boolean changed = false;
            for (int index = array.size() - 1; index >= 0; index--) {
                JsonElement child = array.get(index);
                if (child.isJsonObject()) {
                    JsonObject object = child.getAsJsonObject();
                    JsonElement function = object.get("function");
                    if (function != null && function.isJsonPrimitive()
                        && function.getAsString().endsWith("set_attributes")) {
                        array.remove(index);
                        changed = true;
                        continue;
                    }
                }
                changed |= removeSetAttributes(child);
            }
            return changed;
        }
        if (element.isJsonObject()) {
            boolean changed = false;
            for (JsonElement child : element.getAsJsonObject().asMap().values()) {
                changed |= removeSetAttributes(child);
            }
            return changed;
        }
        return false;
    }
}
