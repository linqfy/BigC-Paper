package dev.linqfy.bigCasares.items.catalog;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The acid rain gear in the default catalog: worn models, the mask's view and recipes built on nitric acid. */
class AcidRainGearCatalogTest {
    @TempDir
    Path tempDir;

    @Test
    void maskAndSuitAreWornWithTheirOwnModelAndTheMaskHasAView() throws IOException {
        CustomItemCatalog catalog = defaults();
        new ItemCatalogValidator().validate(catalog, Path.of("resourcepack"));

        ItemEquippableDefinition mask = catalog.require("gas_mask").equippableDefinition().orElseThrow();
        assertEquals("HEAD", mask.slot());
        assertEquals("bigcasares:acid_gear", mask.model());
        assertEquals("bigcasares:misc/gas_mask", mask.cameraOverlay());
        assertTrue(Files.isRegularFile(Path.of("resourcepack").resolve(mask.cameraOverlayFile().orElseThrow())));

        ItemEquippableDefinition suit = catalog.require("acid_suit").equippableDefinition().orElseThrow();
        assertEquals("CHEST", suit.slot());
        assertEquals("bigcasares:acid_gear", suit.model());
        assertTrue(suit.cameraOverlayKey().isEmpty());
        assertTrue(Files.isRegularFile(Path.of("resourcepack").resolve(suit.modelFile())));
        assertTrue(Files.isRegularFile(Path.of("resourcepack/java/assets/bigcasares/textures/entity/equipment/humanoid/acid_gear.png")));
    }

    @Test
    void theGearIsMadeWithNitricAcidAndTheAntacidCanAlwaysBeDrunk() throws IOException {
        CustomItemCatalog catalog = defaults();
        for (String id : List.of("acid_umbrella", "gas_mask", "acid_suit")) {
            ItemRecipeDefinition recipe = catalog.require(id).recipeDefinition().orElseThrow();
            assertTrue(recipe.ingredients().containsValue("bigcasares:nitric_acid"), id + " needs nitric acid");
            assertEquals(null, recipe.resultMaterial(), id + " crafts the catalog item itself");
        }
        assertEquals(300, catalog.require("acid_umbrella").maxDamage());
        assertEquals(1, catalog.require("acid_umbrella").maxStackSize());
        assertTrue(catalog.require("antacid").foodDefinition().orElseThrow().canAlwaysEat());
        assertTrue(catalog.require("antacid").recipeDefinition().isPresent());
    }

    @Test
    void theIconsTheBuildCopiesHaveTransparentBackgrounds() throws IOException {
        // The pack build copies shared/textures over the Java and Bedrock ones: that copy is what players see.
        for (String id : List.of("nitric_acid", "acid_rain_flask", "acid_umbrella", "gas_mask", "acid_suit", "antacid")) {
            Path shared = Path.of("resourcepack/shared/textures/item/" + id + ".png");
            java.awt.image.BufferedImage icon = javax.imageio.ImageIO.read(shared.toFile());
            assertEquals(16, icon.getWidth(), id);
            assertTrue(icon.getColorModel().hasAlpha(), id + " needs an alpha channel, not a black square");
            assertEquals(0, icon.getRGB(0, 0) >>> 24, id + " must have a transparent corner");
            assertTrue(java.util.Arrays.equals(Files.readAllBytes(shared),
                Files.readAllBytes(Path.of("resourcepack/java/assets/bigcasares/textures/item/" + id + ".png"))),
                id + ": the Java copy must match the shared one");
        }
    }

    @Test
    void aWornModelMissingFromThePackIsRejected() throws IOException {
        Path items = tempDir.resolve("items");
        Path pack = tempDir.resolve("pack");
        Files.createDirectories(items);
        Files.createDirectories(pack.resolve("java/assets/bigcasares/items"));
        Files.createDirectories(pack.resolve("bedrock/textures/item"));
        // Everything the mask and its recipe need is there except the worn model.
        for (String id : List.of("gas_mask", "nitric_acid")) {
            Files.writeString(pack.resolve("java/assets/bigcasares/items/" + id + ".json"), "{}");
            Files.copy(Path.of("resourcepack/bedrock/textures/item/" + id + ".png"),
                pack.resolve("bedrock/textures/item/" + id + ".png"));
            try (InputStream source = resource("content/items/" + id + ".yml")) {
                Files.copy(source, items.resolve(id + ".yml"));
            }
        }
        CustomItemCatalog catalog = new ItemCatalogLoader().load(items);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> new ItemCatalogValidator().validate(catalog, pack));
        assertTrue(error.getMessage().contains("equipment/acid_gear.json"), error.getMessage());
    }

    @Test
    void anEquippableNeedsAnArmourSlotAndNamespacedKeys() {
        assertThrows(IllegalArgumentException.class, () -> new ItemEquippableDefinition("HAND", "a:b", null));
        assertThrows(IllegalArgumentException.class, () -> new ItemEquippableDefinition("HEAD", "no-namespace", null));
        assertThrows(IllegalArgumentException.class, () -> new ItemEquippableDefinition("HEAD", "a:../b", null));
        ItemEquippableDefinition plain = new ItemEquippableDefinition("feet", "Mod:Boots", " ");
        assertEquals("FEET", plain.slot());
        assertEquals("mod:boots", plain.model());
        assertTrue(plain.cameraOverlayFile().isEmpty());
    }

    private CustomItemCatalog defaults() throws IOException {
        Path items = tempDir.resolve("defaults");
        Files.createDirectories(items);
        for (String name : List.of("nitric_acid.yml", "acid_umbrella.yml", "gas_mask.yml", "acid_suit.yml",
            "antacid.yml")) {
            try (InputStream source = resource("content/items/" + name)) {
                Files.copy(source, items.resolve(name));
            }
        }
        return new ItemCatalogLoader().load(items);
    }

    private InputStream resource(String name) {
        InputStream stream = getClass().getClassLoader().getResourceAsStream(name);
        if (stream == null) throw new IllegalStateException("missing resource " + name);
        return stream;
    }
}
