package dev.linqfy.bigCasares.modules.relleno;

import dev.linqfy.bigCasares.modules.relleno.RellenoItem.Kind;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RellenoItemTest {

    private static Set<String> idsOf(Kind kind) {
        return Arrays.stream(RellenoItem.values()).filter(item -> item.kind() == kind)
            .map(RellenoItem::id).collect(Collectors.toSet());
    }

    @Test
    void theTwentySixItemsHaveUniqueIds() {
        assertEquals(26, RellenoItem.values().length);
        assertEquals(26, Arrays.stream(RellenoItem.values()).map(RellenoItem::id).distinct().count());
        for (RellenoItem item : RellenoItem.values()) {
            assertTrue(item.id().matches("[a-z_]+"), item.id());
            assertEquals("relleno:" + item.id(), item.itemModel());
            assertEquals("bigcasares.relleno_" + item.id(), item.bedrockIcon());
            assertEquals(item, RellenoItem.byId(item.id().toUpperCase()).orElseThrow());
        }
    }

    @Test
    void eachItemDoesWhatWasAskedFor() {
        assertEquals(Set.of("boina", "anteojos", "gorra", "gorro_judio"), idsOf(Kind.WEARABLE));
        assertEquals(Set.of("alfajor", "bizcochitos", "medialunas", "milanesa", "chorizo", "choripan", "facturas"),
            idsOf(Kind.FOOD));
        assertEquals(Set.of("matcha", "mate", "fernet", "manaos"), idsOf(Kind.DRINK));
        assertEquals(Set.of("porro"), idsOf(Kind.SMOKE));
        assertEquals(Set.of("libro_feminista"), idsOf(Kind.READ));
        assertEquals(9, idsOf(Kind.JUNK).size());
    }

    @Test
    void wearablesProtectLessThanLeatherAndFoodFillsLikeAnApple() {
        assertTrue(RellenoItems.WEARABLE_ARMOR > 0 && RellenoItems.WEARABLE_ARMOR < 1.0, "leather helmet gives 1");
        assertEquals(4, RellenoItems.FOOD_NUTRITION);
        assertEquals(2.4f, RellenoItems.FOOD_SATURATION);
    }

    @Test
    void whatDoesNothingSaysSo() {
        for (RellenoItem item : RellenoItem.values()) {
            boolean nothing = item.kind() == Kind.JUNK || item.kind() == Kind.DRINK;
            assertEquals(nothing, item.doesNothing(), item.id());
            assertEquals(nothing, RellenoItems.lore(item).equals(
                "No hace nada, es relleno para el server este cacoso"), item.id());
        }
        assertEquals(List.of(), RellenoItem.byId("nada").stream().toList());
    }
}
