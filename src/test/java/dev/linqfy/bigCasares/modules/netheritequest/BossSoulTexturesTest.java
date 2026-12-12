package dev.linqfy.bigCasares.modules.netheritequest;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class BossSoulTexturesTest {

    private static final Path ASSETS = Path.of("resourcepack", "java", "assets", "bigcasares");

    @Test
    void everyTexturedSoulHasItsItemModelAndTexture() throws IOException {
        for (String shortId : List.of("zeus", "odin", "diablo", "horus", "enlil", "enma", "came", "iblis", "pachamama")) {
            String model = "boss_soul_" + shortId;
            Path item = ASSETS.resolve("items").resolve(model + ".json");
            Path raw = ASSETS.resolve("models").resolve("item").resolve(model + ".json");
            Path texture = ASSETS.resolve("textures").resolve("item").resolve(model + ".png");
            assertTrue(Files.readString(item).contains("\"bigcasares:item/" + model + "\""), model);
            assertTrue(Files.readString(raw).contains("\"bigcasares:item/" + model + "\""), model);
            assertTrue(Files.size(texture) > 0, model);
        }
    }
}
