package dev.linqfy.bigCasares.modules.resourcepack;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonParseException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Brings what a new plugin version adds to the shared files of a server's existing {@code content/pack}: the asset
 * entries of {@code shared/registry.yml} and the keys of the Java {@code lang} files. A seeded file is otherwise kept as
 * the server has it, so without this a new item would reach the pack without its Bedrock texture or its name. Only
 * entries the server's copy lacks are written, after the last one; every line already there, edited or not, stays.
 */
final class PackSourceMerge {
    static final String REGISTRY = "shared/registry.yml";
    private static final Pattern LANG = Pattern.compile("java/assets/[a-z0-9_.-]+/lang/[a-z0-9_]+\\.json");
    private static final Pattern FIRST_KEY = Pattern.compile("\\{\\s*?\\r?\\n([ \\t]+)\"");
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    /**
     * The result for one file: the new text and the entries added; nothing to add ({@code text} null); or a server copy
     * whose format this cannot extend safely ({@code unreadable}), left untouched for an operator to reconcile.
     */
    record Outcome(String text, List<String> added, boolean unreadable) {
        static final Outcome NOTHING = new Outcome(null, List.of(), false);
        static final Outcome UNREADABLE = new Outcome(null, List.of(), true);
    }

    private PackSourceMerge() {
    }

    static boolean merges(String entryName) {
        return entryName.equals(REGISTRY) || LANG.matcher(entryName).matches();
    }

    static Outcome merge(String entryName, String existing, String shipped) {
        return entryName.equals(REGISTRY) ? registry(existing, shipped) : lang(existing, shipped);
    }

    static Outcome registry(String existing, String shipped) {
        List<String> shippedLines = shipped.lines().toList();
        List<ResourcePackAsset> shippedAssets;
        try {
            shippedAssets = ResourcePackRegistry.parse(shippedLines).assets();
        } catch (IllegalArgumentException unknown) {
            return Outcome.NOTHING;
        }
        Map<String, ResourcePackAsset> present = new HashMap<>();
        try {
            for (ResourcePackAsset asset : ResourcePackRegistry.parse(existing.lines().toList()).assets()) {
                present.put(asset.id(), asset);
            }
        } catch (IllegalArgumentException unreadable) {
            return Outcome.UNREADABLE;
        }
        String eol = existing.contains("\r\n") ? "\r\n" : "\n";
        StringBuilder text = new StringBuilder(existing);
        if (!existing.isEmpty() && !existing.endsWith("\n")) text.append(eol);
        List<String> added = new ArrayList<>();
        Map<String, ResourcePackAsset> expected = new HashMap<>(present);
        for (ResourcePackAsset asset : shippedAssets) {
            if (present.containsKey(asset.id())) continue;
            for (String line : block(shippedLines, asset.id())) text.append(line).append(eol);
            added.add(asset.id());
            expected.put(asset.id(), asset);
        }
        if (added.isEmpty()) return Outcome.NOTHING;
        String merged = text.toString();
        // What was there must read exactly as before, and what was added exactly as shipped.
        try {
            Map<String, ResourcePackAsset> result = new HashMap<>();
            for (ResourcePackAsset asset : ResourcePackRegistry.parse(merged.lines().toList()).assets()) {
                result.put(asset.id(), asset);
            }
            if (!result.equals(expected)) return Outcome.UNREADABLE;
        } catch (IllegalArgumentException broken) {
            return Outcome.UNREADABLE;
        }
        return new Outcome(merged, List.copyOf(added), false);
    }

    /** The lines of one asset entry: its id line and every deeper line after it. */
    private static List<String> block(List<String> lines, String id) {
        List<String> block = new ArrayList<>();
        boolean inside = false;
        for (String line : lines) {
            if (!inside) {
                inside = line.stripTrailing().equals("  " + id + ":");
                if (inside) block.add(line.stripTrailing());
                continue;
            }
            if (!line.isBlank() && indent(line) <= 2) break;
            block.add(line.stripTrailing());
        }
        while (!block.isEmpty() && block.getLast().isBlank()) block.removeLast();
        return block;
    }

    static Outcome lang(String existing, String shipped) {
        JsonObject shippedKeys;
        try {
            shippedKeys = JsonParser.parseString(shipped).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException unknown) {
            return Outcome.NOTHING;
        }
        JsonObject present;
        try {
            present = JsonParser.parseString(existing).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException unreadable) {
            return Outcome.UNREADABLE;
        }
        List<String> added = new ArrayList<>();
        for (String key : shippedKeys.keySet()) {
            if (!present.has(key)) added.add(key);
        }
        if (added.isEmpty()) return Outcome.NOTHING;
        int close = existing.lastIndexOf('}');
        if (close < 0) return Outcome.UNREADABLE;
        String eol = existing.contains("\r\n") ? "\r\n" : "\n";
        Matcher first = FIRST_KEY.matcher(existing);
        String indent = first.find() ? first.group(1) : "  ";
        String head = existing.substring(0, close).stripTrailing();
        StringBuilder text = new StringBuilder(head);
        boolean comma = !head.endsWith("{");
        for (String key : added) {
            if (comma) text.append(',');
            comma = true;
            text.append(eol).append(indent).append(GSON.toJson(key)).append(": ").append(GSON.toJson(shippedKeys.get(key)));
        }
        text.append(eol).append(existing.substring(close));
        String merged = text.toString();
        try {
            JsonObject result = JsonParser.parseString(merged).getAsJsonObject();
            if (result.size() != present.size() + added.size()) return Outcome.UNREADABLE;
            for (Map.Entry<String, JsonElement> entry : present.entrySet()) {
                if (!entry.getValue().equals(result.get(entry.getKey()))) return Outcome.UNREADABLE;
            }
            for (String key : added) {
                if (!shippedKeys.get(key).equals(result.get(key))) return Outcome.UNREADABLE;
            }
        } catch (JsonParseException | IllegalStateException broken) {
            return Outcome.UNREADABLE;
        }
        return new Outcome(merged, List.copyOf(added), false);
    }

    private static int indent(String line) {
        int count = 0;
        while (count < line.length() && line.charAt(count) == ' ') count++;
        return count;
    }
}
