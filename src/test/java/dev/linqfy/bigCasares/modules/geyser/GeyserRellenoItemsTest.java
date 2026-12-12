package dev.linqfy.bigCasares.modules.geyser;

import dev.linqfy.bigCasares.modules.relleno.RellenoItem;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class GeyserRellenoItemsTest {

    @Test
    void everyFillerItemIsABedrockItemOnTopOfTheClock() {
        List<GeyserCustomItemDefinition> definitions = GeyserRellenoItems.definitions();
        assertEquals(RellenoItem.values().length, definitions.size());
        for (int i = 0; i < definitions.size(); i++) {
            RellenoItem item = RellenoItem.values()[i];
            GeyserCustomItemDefinition definition = definitions.get(i);
            assertEquals("minecraft:clock", definition.javaBaseIdentifier());
            assertEquals(item.itemModel(), definition.javaModelIdentifier());
            assertEquals(item.bedrockIcon(), definition.icon());
            assertEquals(item.kind() == RellenoItem.Kind.WEARABLE
                ? GeyserCustomItemDefinition.WearableSlot.HEAD : null, definition.wearableSlot());
            switch (item.kind()) {
                case FOOD -> assertEquals(new GeyserItemConsumption(1.6f, GeyserItemConsumption.Animation.EAT),
                    definition.consumption());
                case DRINK -> assertEquals(new GeyserItemConsumption(1.6f, GeyserItemConsumption.Animation.DRINK),
                    definition.consumption());
                case SMOKE -> assertEquals(new GeyserItemConsumption(2.4f, GeyserItemConsumption.Animation.EAT),
                    definition.consumption());
                default -> assertNull(definition.consumption(), item.id());
            }
        }
    }
}
