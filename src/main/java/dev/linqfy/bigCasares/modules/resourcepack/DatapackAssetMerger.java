package dev.linqfy.bigCasares.modules.resourcepack;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Merges the {@code assets/} folders of installed world datapacks into the served Java
 * resource pack. It runs only on this server, so all-rights-reserved packs never have
 * their files copied into the plugin or committed to Git.
 *
 * <p>Item definitions and language files are merged by key/case; every other duplicate
 * is resolved in sorted pack order (later pack wins). This keeps the trial-key models of
 * Dungeons and Taverns, Strongholds and Woodland Mansions in one item definition.</p>
 */
final class DatapackAssetMerger {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    void merge(List<Path> assetRoots, Path javaRoot) throws IOException {
        List<Path> roots = assetRoots.stream()
            .map(path -> path.toAbsolutePath().normalize())
            .filter(Files::isDirectory)
            .sorted(Comparator.comparing(Path::toString))
            .toList();
        Path assetsRoot = javaRoot.resolve("assets").toAbsolutePath().normalize();
        for (Path root : roots) {
            List<Path> files;
            try (Stream<Path> stream = Files.walk(root)) {
                files = stream.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(path -> root.relativize(path).toString()))
                    .toList();
            }
            for (Path source : files) {
                Path relative = root.relativize(source);
                Path destination = assetsRoot.resolve(relative).normalize();
                if (!destination.startsWith(assetsRoot)) {
                    throw new IOException("Datapack asset escapes the resource pack: " + relative);
                }
                Files.createDirectories(destination.getParent());
                if (!Files.isRegularFile(destination)) {
                    Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
                    continue;
                }
                String name = "assets/" + relative.toString().replace('\\', '/');
                if (name.endsWith(".json") && (name.startsWith("assets/minecraft/items/")
                    || name.startsWith("assets/minecraft/lang/"))) {
                    mergeJson(destination, source, name);
                } else {
                    Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void mergeJson(Path destination, Path source, String name) throws IOException {
        JsonObject existing = readObject(destination);
        JsonObject incoming = readObject(source);
        JsonObject merged = existing;
        if (name.startsWith("assets/minecraft/lang/")) {
            incoming.entrySet().forEach(entry -> existing.add(entry.getKey(), entry.getValue()));
        } else if (!mergeItemDefinition(existing, incoming)) {
            merged = incoming;
        }
        Files.writeString(destination, JSON.toJson(merged), StandardCharsets.UTF_8);
    }

    private static JsonObject readObject(Path file) throws IOException {
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement data = JsonParser.parseReader(reader);
            if (data.isJsonObject()) {
                return data.getAsJsonObject();
            }
            throw new IOException("Expected a JSON object in resource-pack asset " + file);
        } catch (JsonParseException failure) {
            throw new IOException("Invalid resource-pack asset " + file, failure);
        }
    }

    private static boolean mergeItemDefinition(JsonObject existing, JsonObject incoming) throws IOException {
        JsonElement existingModel = existing.get("model");
        JsonElement incomingModel = incoming.get("model");
        if (existingModel == null || !existingModel.isJsonObject()
            || incomingModel == null || !incomingModel.isJsonObject()) {
            return false;
        }
        JsonObject existingSelect = existingModel.getAsJsonObject();
        JsonObject incomingSelect = incomingModel.getAsJsonObject();
        JsonElement existingCases = existingSelect.get("cases");
        JsonElement incomingCases = incomingSelect.get("cases");
        if (existingCases == null || !existingCases.isJsonArray()
            || incomingCases == null || !incomingCases.isJsonArray()
            || !selectorFields(existingSelect).equals(selectorFields(incomingSelect))) {
            return false;
        }

        Map<JsonElement, JsonObject> bySelector = new LinkedHashMap<>();
        indexCases(existingCases.getAsJsonArray(), bySelector);
        indexCases(incomingCases.getAsJsonArray(), bySelector);
        JsonArray merged = new JsonArray();
        bySelector.forEach((selector, entry) -> {
            JsonObject selected = new JsonObject();
            entry.asMap().forEach(selected::add);
            selected.add("when", selector);
            merged.add(selected);
        });
        existingSelect.add("cases", merged);
        return true;
    }

    private static Map<String, JsonElement> selectorFields(JsonObject model) {
        Map<String, JsonElement> fields = new LinkedHashMap<>(model.asMap());
        fields.remove("cases");
        fields.remove("fallback");
        return fields;
    }

    private static void indexCases(JsonArray cases, Map<JsonElement, JsonObject> bySelector) throws IOException {
        for (JsonElement candidate : cases) {
            if (!candidate.isJsonObject() || !candidate.getAsJsonObject().has("when")) {
                throw new IOException("Resource-pack select case is missing its when selector");
            }
            JsonObject entry = candidate.getAsJsonObject();
            JsonElement selector = entry.get("when");
            if (selector.isJsonArray()) {
                selector.getAsJsonArray().forEach(value -> bySelector.put(value, entry));
            } else {
                bySelector.put(selector, entry);
            }
        }
    }
}
