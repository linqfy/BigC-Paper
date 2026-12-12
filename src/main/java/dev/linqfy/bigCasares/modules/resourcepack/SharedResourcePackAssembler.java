package dev.linqfy.bigCasares.modules.resourcepack;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;

final class SharedResourcePackAssembler {
    private static final Gson ATLAS_JSON = new GsonBuilder().setPrettyPrinting().create();

    void assemble(Path sourceRoot, Path javaRoot, Path bedrockRoot, ResourcePackRegistry registry) throws IOException {
        Path shared = sourceRoot.resolve("shared");
        for (ResourcePackAsset asset : registry.assets()) {
            copySharedTexture(shared, javaRoot, bedrockRoot, asset);
        }
        copySharedSounds(shared.resolve("sounds"), javaRoot.resolve("assets/bigcasares/sounds"));
        copySharedSounds(shared.resolve("sounds"), bedrockRoot.resolve("sounds"));
        generateJavaItemDefinitions(javaRoot, registry);
        generateBedrockItemTextures(bedrockRoot, registry);
        createEntityLayouts(javaRoot, bedrockRoot);
    }

    private void copySharedTexture(Path shared, Path javaRoot, Path bedrockRoot, ResourcePackAsset asset)
        throws IOException {
        if (asset.texture() == null || asset.usesBuiltinTexture()) return;
        Path source = shared.resolve("textures").resolve(asset.texturePath() + ".png");
        if (!Files.isRegularFile(source)) return;
        copy(source, javaRoot.resolve("assets/bigcasares/textures").resolve(asset.texturePath() + ".png"));
        copy(source, bedrockRoot.resolve("textures").resolve(asset.texturePath() + ".png"));
    }

    private void generateJavaItemDefinitions(Path javaRoot, ResourcePackRegistry registry) throws IOException {
        for (ResourcePackAsset asset : registry.assets()) {
            if (!"item-model".equals(asset.type()) || asset.javaModel() == null) continue;
            String[] model = asset.javaModel().split(":", 2);
            String itemName = model[1].startsWith("item/") ? model[1].substring(5) : model[1];
            Path definition = javaRoot.resolve("assets").resolve(model[0]).resolve("items").resolve(itemName + ".json");
            Files.createDirectories(definition.getParent());
            Files.writeString(definition, """
                {
                  "model": {"type": "minecraft:model", "model": "%s"}
                }
                """.formatted(asset.javaModel()), StandardCharsets.UTF_8);
        }
    }

    private void generateBedrockItemTextures(Path bedrockRoot, ResourcePackRegistry registry) throws IOException {
        Path output = bedrockRoot.resolve("textures/item_texture.json");
        JsonObject atlas = new JsonObject();
        if (Files.isRegularFile(output)) {
            try (var reader = Files.newBufferedReader(output, StandardCharsets.UTF_8)) {
                atlas = JsonParser.parseReader(reader).getAsJsonObject();
            }
        }
        if (!atlas.has("resource_pack_name")) atlas.addProperty("resource_pack_name", "bigcasares");
        if (!atlas.has("texture_name")) atlas.addProperty("texture_name", "atlas.items");
        JsonObject textures = atlas.getAsJsonObject("texture_data");
        if (textures == null) {
            textures = new JsonObject();
            atlas.add("texture_data", textures);
        }
        for (ResourcePackAsset asset : registry.assets()) {
            if (!"item-model".equals(asset.type()) || asset.texture() == null) continue;
            String key = "bigcasares." + asset.id().replace('-', '_');
            JsonObject entry = new JsonObject();
            entry.addProperty("textures", "textures/" + asset.texturePath());
            // The shared registry owns its generated keys. Keep the other Bedrock entries intact.
            textures.add(key, entry);
        }
        // Module fragments (textures/item_texture.<module>.json) add their own icon keys; the
        // fragment files are consumed here so they do not ship in the pack.
        Path texturesRoot = bedrockRoot.resolve("textures");
        if (Files.isDirectory(texturesRoot)) {
            try (var fragments = Files.list(texturesRoot)) {
                for (Path fragment : fragments.filter(path -> path.getFileName().toString().matches("item_texture\\.[a-z0-9_-]+\\.json"))
                    .sorted(Comparator.naturalOrder()).toList()) {
                    JsonObject data = JsonParser.parseString(Files.readString(fragment, StandardCharsets.UTF_8))
                        .getAsJsonObject().getAsJsonObject("texture_data");
                    for (var entry : data.entrySet()) {
                        if (textures.has(entry.getKey())) {
                            throw new IOException("Duplicate Bedrock icon " + entry.getKey() + " in " + fragment);
                        }
                        textures.add(entry.getKey(), entry.getValue());
                    }
                    Files.delete(fragment);
                }
            }
        }
        Files.createDirectories(output.getParent());
        Files.writeString(output, ATLAS_JSON.toJson(atlas) + "\n", StandardCharsets.UTF_8);
    }

    private void createEntityLayouts(Path javaRoot, Path bedrockRoot) throws IOException {
        for (Path directory : java.util.List.of(
            javaRoot.resolve("assets/bigcasares/models/entity"),
            javaRoot.resolve("assets/bigcasares/textures/entity"),
            bedrockRoot.resolve("entity"), bedrockRoot.resolve("models/entity"),
            bedrockRoot.resolve("textures/entity"), bedrockRoot.resolve("animations"),
            bedrockRoot.resolve("animation_controllers"), bedrockRoot.resolve("render_controllers")
        )) Files.createDirectories(directory);
    }

    private void copySharedSounds(Path source, Path destination) throws IOException {
        if (!Files.isDirectory(source)) return;
        try (var files = Files.walk(source)) {
            for (Path file : files.filter(Files::isRegularFile).sorted(Comparator.naturalOrder()).toList()) {
                copy(file, destination.resolve(source.relativize(file)));
            }
        }
    }

    private void copy(Path source, Path destination) throws IOException {
        Files.createDirectories(destination.getParent());
        Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
    }
}
