package dev.linqfy.bigCasares.modules.geyser;

import dev.linqfy.bigCasares.modules.relleno.RellenoItem;

import java.util.Arrays;
import java.util.List;

/** Geyser custom items for the filler items: each one keeps its own icon on Bedrock, on top of the same clock. */
final class GeyserRellenoItems {

    static final String BASE_ITEM = "minecraft:clock";
    static final float CONSUME_SECONDS = 1.6f;
    static final float SMOKE_SECONDS = 2.4f;

    private GeyserRellenoItems() {
    }

    static List<GeyserCustomItemDefinition> definitions() {
        return Arrays.stream(RellenoItem.values())
            .map(item -> new GeyserCustomItemDefinition(
                BASE_ITEM, item.itemModel(), item.itemModel(), item.bedrockIcon(), item.displayName(),
                consumption(item.kind()), item.kind() == RellenoItem.Kind.WEARABLE
                    ? GeyserCustomItemDefinition.WearableSlot.HEAD : null))
            .toList();
    }

    private static GeyserItemConsumption consumption(RellenoItem.Kind kind) {
        return switch (kind) {
            case FOOD -> new GeyserItemConsumption(CONSUME_SECONDS, GeyserItemConsumption.Animation.EAT);
            case DRINK -> new GeyserItemConsumption(CONSUME_SECONDS, GeyserItemConsumption.Animation.DRINK);
            // la misma animacion que en Java: se lleva a la boca como algo que se come
            case SMOKE -> new GeyserItemConsumption(SMOKE_SECONDS, GeyserItemConsumption.Animation.EAT);
            case WEARABLE, READ, JUNK -> null;
        };
    }
}
