package dev.linqfy.bigCasares.modules.netheritequest;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BossSoulTexturesTest {

    private static final Path ASSETS = Path.of("resourcepack", "java", "assets", "bigcasares");

    @Test
    void mythicBossSoulsUseTheirOwnModelAndOthersKeepTheEchoShard() {
        assertEquals(Optional.of("boss_soul_zeus"), BossSoulItem.modelFor("myth-zeus"));
        assertEquals(Optional.of("boss_soul_pachamama"), BossSoulItem.modelFor("myth-pachamama"));
        assertEquals(Optional.empty(), BossSoulItem.modelFor("myth-atlantis"));
        assertEquals(Optional.empty(), BossSoulItem.modelFor("don-pollo"));
        assertEquals(Optional.empty(), BossSoulItem.modelFor(null));
    }

    @Test
    void everyTexturedSoulHasItsItemModelAndTexture() throws IOException {
        for (String shortId : BossSoulItem.TEXTURED_MYTHIC_BOSSES) {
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
