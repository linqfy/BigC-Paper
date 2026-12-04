package dev.linqfy.bigCasares.modules.customcrossbow;

import dev.linqfy.bigCasares.modules.copperapple.CopperAppleItem;
import dev.linqfy.bigCasares.modules.keepinventorytotem.KeepInventoryTotemItem;
import dev.linqfy.bigCasares.modules.nexus.NexusItem;
import dev.linqfy.bigCasares.modules.smokebomb.SmokeBombItem;
import dev.linqfy.bigCasares.modules.specialitems.NukeShotItem;
import dev.linqfy.bigCasares.modules.specialitems.TrackerCompassItem;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El registro de items rechaza dos items con el mismo CustomModelData: con eso el plugin no arranca. */
class CustomModelDataUniquenessTest {

    private static final Pattern LEGACY = Pattern.compile("(?m)^legacy-custom-model-data:\\s*(\\d+)");

    @Test
    void crossbowBooksDoNotReuseAnotherItemsModelData() throws IOException {
        // los items Java y los del catalogo (el catalogo repite los numeros de los mismos items Java)
        Set<Integer> taken = new HashSet<>(List.of(CopperAppleItem.MODEL_DATA, EchoArrowItem.MODEL_DATA,
            GoldenTippedAmethystArrowItem.MODEL_DATA, PrismarineArrowItem.MODEL_DATA,
            KeepInventoryTotemItem.MODEL_DATA, NexusItem.MODEL_DATA, SmokeBombItem.MODEL_DATA,
            NukeShotItem.MODEL_DATA, TrackerCompassItem.MODEL_DATA));
        try (Stream<Path> files = Files.list(Path.of("src/main/resources/content/items"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".yml")).toList()) {
                Matcher matcher = LEGACY.matcher(Files.readString(file));
                if (matcher.find()) {
                    taken.add(Integer.parseInt(matcher.group(1)));
                }
            }
        }
        Set<Integer> books = new HashSet<>();
        for (CrossbowEnchantment enchantment : CrossbowEnchantment.values()) {
            assertTrue(books.add(enchantment.modelData()), enchantment + " shares its model data with another book");
            assertFalse(taken.contains(enchantment.modelData()),
                enchantment + " reuses model data " + enchantment.modelData());
        }
    }
}
