package dev.linqfy.bigCasares.modules.resourcepack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.List;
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
        JsonElement existingElement;
        JsonElement incomingElement;
        try {
            existingElement = JsonParser.parseString(Files.readString(destination, StandardCharsets.UTF_8));
            incomingElement = JsonParser.parseString(Files.readString(source, StandardCharsets.UTF_8));
        } catch (RuntimeException invalid) {
            Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        if (!existingElement.isJsonObject() || !incomingElement.isJsonObject()) {
            Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        JsonObject existing = existingElement.getAsJsonObject();
        JsonObject incoming = incomingElement.getAsJsonObject();
        if (name.startsWith("assets/minecraft/lang/")) {
            incoming.entrySet().forEach(entry -> existing.add(entry.getKey(), entry.getValue()));
        } else {
            mergeItemDefinition(existing, incoming);
        }
        Files.writeString(destination, new com.google.gson.GsonBuilder()
            .setPrettyPrinting().disableHtmlEscaping().create().toJson(existing), StandardCharsets.UTF_8);
    }

    private static void mergeItemDefinition(JsonObject existing, JsonObject incoming) {
        JsonElement existingModel = existing.get("model");
        JsonElement incomingModel = incoming.get("model");
        if (existingModel == null || !existingModel.isJsonObject()
            || incomingModel == null || !incomingModel.isJsonObject()) {
            existing.asMap().clear();
            incoming.entrySet().forEach(entry -> existing.add(entry.getKey(), entry.getValue()));
            return;
        }
        JsonObject existingSelect = existingModel.getAsJsonObject();
        JsonObject incomingSelect = incomingModel.getAsJsonObject();
        JsonElement existingCases = existingSelect.get("cases");
        JsonElement incomingCases = incomingSelect.get("cases");
        if (existingCases == null || !existingCases.isJsonArray()
            || incomingCases == null || !incomingCases.isJsonArray()) {
            existing.asMap().clear();
            incoming.entrySet().forEach(entry -> existing.add(entry.getKey(), entry.getValue()));
            return;
        }
        JsonArray cases = existingCases.getAsJsonArray();
        for (JsonElement candidate : incomingCases.getAsJsonArray()) {
            boolean duplicate = false;
            for (JsonElement present : cases) {
                if (present.equals(candidate)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                cases.add(candidate);
            }
        }
    }
}
