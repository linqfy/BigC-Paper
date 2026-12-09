package dev.linqfy.bigCasares.items.catalog;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * How a catalog item looks when worn: the equipment slot, the worn model (an equipment asset,
 * {@code assets/<namespace>/equipment/<path>.json}) and, optionally, a texture drawn over the whole screen while it is
 * worn, like the carved pumpkin's ({@code assets/<namespace>/textures/<path>.png}).
 */
public record ItemEquippableDefinition(String slot, String model, String cameraOverlay) {

    private static final Set<String> SLOTS = Set.of("HEAD", "CHEST", "LEGS", "FEET");

    public ItemEquippableDefinition {
        slot = Objects.requireNonNull(slot, "slot").trim().toUpperCase(Locale.ROOT);
        if (!SLOTS.contains(slot)) {
            throw new IllegalArgumentException("equippable slot must be HEAD, CHEST, LEGS or FEET: " + slot);
        }
        model = normalizeKey(Objects.requireNonNull(model, "model"), "model");
        cameraOverlay = cameraOverlay == null || cameraOverlay.isBlank() ? null
            : normalizeKey(cameraOverlay, "cameraOverlay");
    }

    public Optional<String> cameraOverlayKey() {
        return Optional.ofNullable(cameraOverlay);
    }

    /** The equipment asset in the content pack, relative to its root. */
    public String modelFile() {
        String[] key = model.split(":", 2);
        return "java/assets/" + key[0] + "/equipment/" + key[1] + ".json";
    }

    /** The camera overlay texture in the content pack, relative to its root, if there is one. */
    public Optional<String> cameraOverlayFile() {
        return cameraOverlayKey().map(value -> {
            String[] key = value.split(":", 2);
            return "java/assets/" + key[0] + "/textures/" + key[1] + ".png";
        });
    }

    private static String normalizeKey(String value, String name) {
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9_.-]+:[a-z0-9_.-]+(/[a-z0-9_.-]+)*") || normalized.contains("..")) {
            throw new IllegalArgumentException(name + " must be a namespaced key: " + value);
        }
        return normalized;
    }
}
