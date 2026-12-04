package dev.linqfy.bigCasares.modules.netheritequest;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BossSoulPackTest {

    private static final Path JAVA = Path.of("resourcepack/java/assets/bigcasares");
    private static final Path BEDROCK = Path.of("resourcepack/bedrock");

    @Test
    void mutangoAndDonPolloSoulsHaveTheirOwnModel() {
        assertEquals("alma_mutango", BossSoulItem.modelFor("mutango").orElseThrow());
        assertEquals("alma_don_pollo", BossSoulItem.modelFor("don-pollo").orElseThrow());
        assertTrue(BossSoulItem.modelFor("another-boss").isEmpty());
    }

    @Test
    void bothPacksShipEverySoulTexture() throws IOException {
        var bedrockIcons = JsonParser.parseString(Files.readString(BEDROCK.resolve("textures/item_texture.json")))
            .getAsJsonObject().getAsJsonObject("texture_data");
        for (String model : List.of("alma_mutango", "alma_don_pollo")) {
            assertTrue(Files.readString(JAVA.resolve("items/" + model + ".json"))
                .contains("bigcasares:item/" + model), model);
            assertTrue(Files.readString(JAVA.resolve("models/item/" + model + ".json"))
                .contains("bigcasares:item/" + model), model);
            assertEquals(16, ImageIO.read(JAVA.resolve("textures/item/" + model + ".png").toFile()).getWidth(), model);
            assertTrue(Files.isRegularFile(BEDROCK.resolve("textures/item/" + model + ".png")), model);
            assertEquals("textures/item/" + model, bedrockIcons.getAsJsonObject("bigcasares." + model)
                .get("textures").getAsString());
        }
    }
}
