package dev.linqfy.bigCasares.modules.geyser;

/**
 * @param consumption how the Bedrock client consumes the item, or {@code null} when it is not consumable; the Java
 *                    item must carry the matching consumable component
 * @param wearableSlot the Bedrock equipment slot, or {@code null} for items without an equipment slot
 */
public record GeyserCustomItemDefinition(
    String javaBaseIdentifier,
    String javaModelIdentifier,
    String bedrockIdentifier,
    String icon,
    String displayName,
    GeyserItemConsumption consumption,
    WearableSlot wearableSlot
) {
    public enum WearableSlot {
        HEAD, LEGS
    }

    public GeyserCustomItemDefinition(String javaBaseIdentifier, String javaModelIdentifier,
                                      String bedrockIdentifier, String icon, String displayName,
                                      GeyserItemConsumption consumption, boolean wornOnLegs) {
        this(javaBaseIdentifier, javaModelIdentifier, bedrockIdentifier, icon, displayName, consumption,
            wornOnLegs ? WearableSlot.LEGS : null);
    }

    public GeyserCustomItemDefinition(String javaBaseIdentifier, String javaModelIdentifier,
                                      String bedrockIdentifier, String icon, String displayName,
                                      GeyserItemConsumption consumption) {
        this(javaBaseIdentifier, javaModelIdentifier, bedrockIdentifier, icon, displayName, consumption, null);
    }

    public GeyserCustomItemDefinition(String javaBaseIdentifier, String javaModelIdentifier,
                                      String bedrockIdentifier, String icon, String displayName) {
        this(javaBaseIdentifier, javaModelIdentifier, bedrockIdentifier, icon, displayName, null);
    }

    public GeyserCustomItemDefinition {
        javaBaseIdentifier = requireText(javaBaseIdentifier, "javaBaseIdentifier");
        javaModelIdentifier = requireText(javaModelIdentifier, "javaModelIdentifier");
        bedrockIdentifier = requireText(bedrockIdentifier, "bedrockIdentifier");
        icon = requireText(icon, "icon");
        displayName = requireText(displayName, "displayName");
    }

    public boolean wornOnLegs() {
        return wearableSlot == WearableSlot.LEGS;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.strip();
    }
}
