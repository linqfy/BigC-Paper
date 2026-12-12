package dev.linqfy.bigCasares.modules.worldpacks;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Rewrites the loot tables of the installed packs so exploration cannot skip BigCasares
 * progression. Netherite armor/ingots, elytra and enchanted golden apples are removed;
 * Incendium's custom-data artifacts and over-budget consumables are removed; common
 * diamond gear is downgraded to iron. The packs themselves stay unmodified on disk
 * everywhere else, and this runs only on the server that installed them.
 */
public final class LootTableSanitizer {

    private static final Set<String> REMOVED_ITEMS = Set.of(
        "minecraft:netherite_ingot",
        "minecraft:netherite_scrap",
        "minecraft:netherite_block",
        "minecraft:ancient_debris",
        "minecraft:netherite_upgrade_smithing_template",
        "minecraft:enchanted_golden_apple",
        "minecraft:elytra"
    );

    private static final Set<String> REMOVED_POTIONS = Set.of(
        "elixir of undying",
        "death potion",
        "suspicious brew",
        "miner's ale",
        "potion of bad omen",
        "splash potion of eternal glowing"
    );

    private LootTableSanitizer() {
    }

    /** Sanitizes every loot table under {@code data/<namespace>/loot_table/}. */
    public static int sanitize(Path packRoot) throws IOException {
        Path data = packRoot.resolve("data");
        if (!Files.isDirectory(data)) {
            return 0;
        }
        List<Path> tables;
        try (Stream<Path> namespaces = Files.list(data)) {
            tables = namespaces.filter(Files::isDirectory)
                .flatMap(namespace -> {
                    Path loot = namespace.resolve("loot_table");
                    if (!Files.isDirectory(loot)) {
                        return Stream.empty();
                    }
                    try (Stream<Path> files = Files.walk(loot)) {
                        return files.filter(Files::isRegularFile)
                            .filter(path -> path.getFileName().toString().endsWith(".json"))
                            .toList().stream();
                    } catch (IOException failure) {
                        throw new java.io.UncheckedIOException(failure);
                    }
                })
                .toList();
        } catch (java.io.UncheckedIOException failure) {
            throw failure.getCause();
        }
        int changed = 0;
        for (Path table : tables) {
            String namespace = packRoot.relativize(table).getName(1).toString();
            String path = packRoot.relativize(table).toString().replace('\\', '/').substring(
                ("data/" + namespace + "/").length());
            if (sanitizeTable(table, namespace + ":" + path)) {
                changed++;
            }
        }
        return changed;
    }

    /** @return whether the file changed. */
    public static boolean sanitizeTable(Path table, String tableId) throws IOException {
        JsonObject root = WorldPackJson.readObject(table);
        if (!sanitizeElement(root, tableId)) {
            return false;
        }
        WorldPackJson.write(table, root);
        return true;
    }

    private static boolean sanitizeElement(JsonElement element, String tableId) {
        if (element == null || element.isJsonNull()) {
            return false;
        }
        if (element.isJsonArray()) {
            return sanitizeArray(element.getAsJsonArray(), tableId);
        }
        if (!element.isJsonObject()) {
            return false;
        }
        JsonObject object = element.getAsJsonObject();
        boolean changed = false;
        for (String key : new ArrayList<>(object.keySet())) {
            changed |= sanitizeElement(object.get(key), tableId);
        }
        return changed;
    }

    private static boolean sanitizeArray(JsonArray array, String tableId) {
        boolean changed = false;
        for (int index = array.size() - 1; index >= 0; index--) {
            JsonElement child = array.get(index);
            if (child != null && child.isJsonObject()) {
                JsonObject object = child.getAsJsonObject();
                if (isItem(object) && shouldRemove(object, tableId)) {
                    array.remove(index);
                    changed = true;
                    continue;
                }
                changed |= convert(object, tableId);
            }
            changed |= sanitizeElement(child, tableId);
        }
        return changed;
    }

    private static boolean isItem(JsonObject object) {
        JsonElement type = object.get("type");
        if (type == null || !type.isJsonPrimitive()) {
            return false;
        }
        String value = type.getAsString();
        return "item".equals(value) || value.endsWith(":item");
    }

    private static boolean shouldRemove(JsonObject item, String tableId) {
        String name = itemName(item);
        if (REMOVED_ITEMS.contains(name)) {
            return true;
        }
        if (name.startsWith("minecraft:netherite_") && tableId.startsWith("incendium:")) {
            return true;
        }
        if ("minecraft:trident".equals(name)
            && (tableId.contains("spire/treasure") || tableId.contains("lighthouse_top"))) {
            return true;
        }
        if (hasIncendiumCustomData(item) && !isHazmat(item)) {
            return true;
        }
        String displayName = displayName(item);
        return displayName != null && REMOVED_POTIONS.contains(displayName.toLowerCase(Locale.ROOT));
    }

    private static boolean convert(JsonObject item, String tableId) {
        String name = itemName(item);
        String converted = convertName(name, tableId);
        if (converted == null || converted.equals(name)) {
            return false;
        }
        item.addProperty("name", converted);
        return true;
    }

    private static String convertName(String name, String tableId) {
        if (name.startsWith("minecraft:netherite_") && !tableId.startsWith("incendium:")) {
            if (downgradeDiamonds(tableId)) {
                return "minecraft:iron_" + name.substring("minecraft:netherite_".length());
            }
            return "minecraft:diamond_" + name.substring("minecraft:netherite_".length());
        }
        if (!downgradeDiamonds(tableId) || !name.startsWith("minecraft:diamond_")) {
            return null;
        }
        return "minecraft:iron_" + name.substring("minecraft:diamond_".length());
    }

    private static boolean downgradeDiamonds(String tableId) {
        if (tableId.startsWith("terralith:loot_table/spire/treasure")) {
            return true;
        }
        if (tableId.startsWith("terralith:loot_table/underground/chest")) {
            return true;
        }
        if (tableId.startsWith("terralith:loot_table/village/") && tableId.contains("/smith/")) {
            return true;
        }
        return tableId.startsWith("structory:loot_table/ruin/");
    }

    private static String itemName(JsonObject item) {
        JsonElement name = item.get("name");
        if (name == null || !name.isJsonPrimitive()) {
            return "";
        }
        String value = name.getAsString();
        return value.contains(":") ? value : "minecraft:" + value;
    }

    private static boolean hasIncendiumCustomData(JsonObject item) {
        JsonElement functions = item.get("functions");
        if (functions != null && functions.isJsonArray()) {
            for (JsonElement function : functions.getAsJsonArray()) {
                if (!function.isJsonObject()) {
                    continue;
                }
                JsonObject object = function.getAsJsonObject();
                JsonElement kind = object.get("function");
                if (kind != null && kind.isJsonPrimitive()
                    && kind.getAsString().endsWith("set_custom_data")) {
                    JsonElement tag = object.get("tag");
                    if (tag != null && mentionsIncendiumItem(tag.toString())) {
                        return true;
                    }
                }
            }
        }
        JsonElement components = item.get("components");
        return components != null && components.isJsonObject()
            && mentionsIncendiumItem(components.toString());
    }

    private static boolean mentionsIncendiumItem(String text) {
        return text.contains("incendium") && text.contains("item");
    }

    private static boolean isHazmat(JsonObject item) {
        return item.toString().contains("hazmat");
    }

    private static String displayName(JsonObject item) {
        JsonElement functions = item.get("functions");
        if (functions == null || !functions.isJsonArray()) {
            return null;
        }
        for (JsonElement function : functions.getAsJsonArray()) {
            if (!function.isJsonObject()) {
                continue;
            }
            JsonObject object = function.getAsJsonObject();
            JsonElement kind = object.get("function");
            if (kind == null || !kind.isJsonPrimitive()
                || !kind.getAsString().endsWith("set_name")) {
                continue;
            }
            String fallback = fallback(object.get("name"));
            if (fallback != null) {
                return fallback;
            }
        }
        return null;
    }

    private static String fallback(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            JsonElement fallback = object.get("fallback");
            if (fallback != null && fallback.isJsonPrimitive()) {
                return fallback.getAsString();
            }
            JsonElement text = object.get("text");
            if (text != null && text.isJsonPrimitive()) {
                return text.getAsString();
            }
            for (JsonElement child : object.asMap().values()) {
                String found = fallback(child);
                if (found != null) {
                    return found;
                }
            }
            return null;
        }
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                String found = fallback(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
