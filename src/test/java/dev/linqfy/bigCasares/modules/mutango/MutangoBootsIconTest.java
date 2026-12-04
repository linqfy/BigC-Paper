package dev.linqfy.bigCasares.modules.mutango;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The boots item looks like a flat item everywhere: inventory, hand, ground and frames. */
class MutangoBootsIconTest {

    private static final Path ASSETS = Path.of("resourcepack/java/assets/mutango");

    @Test
    void theItemAlwaysUsesTheFlatIcon() throws IOException {
        JsonObject model = json(ASSETS.resolve("items/botas_neguechen.json")).getAsJsonObject("model");
        assertEquals("minecraft:model", model.get("type").getAsString(), "un solo modelo, sin variantes por lugar");
        assertEquals("mutango:item/botas_neguechen_icono", model.get("model").getAsString());
    }

    @Test
    void theIconUsesTheFlatTexture() throws IOException {
        JsonObject icon = json(ASSETS.resolve("models/item/botas_neguechen_icono.json"));
        assertEquals("minecraft:item/generated", icon.get("parent").getAsString());
        assertEquals("mutango:item/botas_neguechen", icon.getAsJsonObject("textures").get("layer0").getAsString());
        assertTrue(Files.isRegularFile(ASSETS.resolve("textures/item/botas_neguechen.png")));
    }

    private static JsonObject json(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
    }
}
