package dev.linqfy.bigCasares.modules.worldpacks;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Small helpers for the JSON files of an installed datapack. */
final class WorldPackJson {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private WorldPackJson() {
    }

    static JsonObject readObject(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        try {
            JsonElement parsed = JsonParser.parseString(text);
            if (!parsed.isJsonObject()) {
                throw new IOException("Expected a JSON object in " + file);
            }
            return parsed.getAsJsonObject();
        } catch (JsonSyntaxException invalid) {
            throw new IOException("Invalid JSON in " + file + ": " + invalid.getMessage(), invalid);
        }
    }

    static void write(Path file, JsonElement element) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(element) + System.lineSeparator(), StandardCharsets.UTF_8);
    }
}
