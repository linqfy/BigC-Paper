package dev.linqfy.bigCasares.modules.relleno;

import dev.linqfy.bigCasares.modules.resourcepack.ResourcePackAsset;
import dev.linqfy.bigCasares.modules.resourcepack.ResourcePackRegistry;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RellenoAssetsTest {

    private static final Path JAVA = Path.of("resourcepack/java/assets/relleno");

    @Test
    void everyItemHasATextureAModelAndABedrockIcon() throws IOException {
        Map<String, ResourcePackAsset> registry = ResourcePackRegistry.load(Path.of("resourcepack/shared/registry.yml"))
            .assets().stream().collect(Collectors.toMap(ResourcePackAsset::id, Function.identity()));
        for (RellenoItem item : RellenoItem.values()) {
            ResourcePackAsset asset = registry.get("relleno-" + item.id().replace('_', '-'));
            assertNotNull(asset, "registry entry for " + item.id());
            assertEquals("item/relleno_" + item.id(), asset.texture());
            assertEquals(item.bedrockIcon(), "bigcasares." + asset.id().replace('-', '_'));

            BufferedImage texture = ImageIO.read(
                Path.of("resourcepack/shared/textures/item/relleno_" + item.id() + ".png").toFile());
            assertEquals(16, texture.getWidth());
            assertEquals(16, texture.getHeight());

            String model = asset.javaModel().substring("relleno:item/".length());
            String json = Files.readString(JAVA.resolve("models/item/" + model + ".json"));
            assertTrue(json.contains("bigcasares:item/relleno_" + item.id()), json);
        }
    }

    @Test
    void wearablesShowTheirModelOnTheHeadAndTheIconEverywhereElse() throws IOException {
        for (RellenoItem item : RellenoItem.values()) {
            if (item.kind() != RellenoItem.Kind.WEARABLE) {
                continue;
            }
            String definition = Files.readString(JAVA.resolve("items/" + item.id() + ".json"));
            assertTrue(definition.contains("minecraft:display_context"), item.id());
            assertTrue(definition.contains("\"head\""), item.id());
            assertTrue(definition.contains("relleno:item/" + item.id() + "_puesto"), item.id());
            assertTrue(definition.contains("relleno:item/" + item.id() + "_icono"), item.id());
            assertTrue(Files.isRegularFile(JAVA.resolve("models/item/" + item.id() + "_puesto.json")), item.id());
            assertTrue(Files.isRegularFile(JAVA.resolve("textures/item/" + item.id() + "_puesto.png")), item.id());
        }
    }
}
