package dev.linqfy.bigCasares.modules.resourcepack;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimePackSourceSeederTest {
    private static final Path SOURCES = Path.of("resourcepack");
    private static final String LANG = "java/assets/bigcasares/lang/es_es.json";
    /** What the acid rain gear added to the shipped registry and lang files. */
    private static final List<String> ACID_ASSETS = List.of("acid-umbrella", "gas-mask", "acid-suit", "antacid",
        "acid-rain-flask");
    private static final List<String> ACID_KEYS = List.of("item.bigcasares.acid_umbrella", "item.bigcasares.gas_mask",
        "item.bigcasares.acid_suit", "item.bigcasares.antacid");

    @TempDir
    Path tempDir;

    @Test
    void extractsMissingFilesWithoutOverwritingOperatorEdits() throws Exception {
        Path destination = tempDir.resolve("content/pack");
        Files.createDirectories(destination.resolve("java"));
        Files.writeString(destination.resolve("java/pack.mcmeta"), "operator edit");
        byte[] seed = zip(Map.of(
            "java/pack.mcmeta", "default",
            "shared/registry.yml", "assets: {}"
        ));

        RuntimePackSeedResult first = new RuntimePackSourceSeeder().seed(
            new ByteArrayInputStream(seed), destination);
        RuntimePackSeedResult second = new RuntimePackSourceSeeder().seed(
            new ByteArrayInputStream(seed), destination);

        assertEquals("operator edit", Files.readString(destination.resolve("java/pack.mcmeta")));
        assertEquals("assets: {}", Files.readString(destination.resolve("shared/registry.yml")));
        assertEquals(1, first.copiedFiles());
        assertEquals(1, first.preservedFiles());
        assertEquals(0, second.copiedFiles());
        assertEquals(2, second.preservedFiles());
        assertEquals(List.of(), second.addedEntries());
        assertEquals(List.of(), second.needsReview());
    }

    /**
     * The review case: a server deployed before the acid rain gear keeps its registry and lang files, with its own
     * edits. The new entries are added, the edits stay, and the built pack carries the new items' Bedrock textures.
     */
    @Test
    void anExistingContentPackGetsTheNewRegistryAndLangEntriesAndKeepsItsEdits() throws Exception {
        Path pack = tempDir.resolve("content/pack");
        copyTree(SOURCES, pack);
        String shippedRegistry = Files.readString(SOURCES.resolve(PackSourceMerge.REGISTRY)).replace("\r\n", "\n");
        String shippedLang = Files.readString(SOURCES.resolve(LANG)).replace("\r\n", "\n");
        // The server's copies, from before the gear, written with Windows line endings and one edit of its own.
        String oldRegistry = withoutAssets(shippedRegistry, ACID_ASSETS)
            .replace("texture: item/nitric_acid", "texture: item/nitric_acid_server").replace("\n", "\r\n");
        String oldLang = withoutKeys(shippedLang, ACID_KEYS)
            .replace("\"Ácido Nítrico\"", "\"Ácido del server\"");
        Files.writeString(pack.resolve(PackSourceMerge.REGISTRY), oldRegistry);
        Files.writeString(pack.resolve(LANG), oldLang);
        Files.copy(pack.resolve("shared/textures/item/nitric_acid.png"),
            pack.resolve("shared/textures/item/nitric_acid_server.png"));
        Map<String, String> shippedFiles = new LinkedHashMap<>();
        shippedFiles.put(PackSourceMerge.REGISTRY, shippedRegistry);
        shippedFiles.put(LANG, shippedLang);
        byte[] seed = zip(shippedFiles);

        RuntimePackSeedResult result = new RuntimePackSourceSeeder().seed(new ByteArrayInputStream(seed), pack);

        assertEquals(List.of(PackSourceMerge.REGISTRY + ": " + String.join(", ", ACID_ASSETS),
            LANG + ": " + String.join(", ", ACID_KEYS)), result.addedEntries());
        assertEquals(List.of(), result.needsReview());
        String registry = Files.readString(pack.resolve(PackSourceMerge.REGISTRY));
        assertTrue(registry.startsWith(oldRegistry), "every line the server had stays as it was");
        assertFalse(registry.replace("\r\n", "").contains("\n"), "the added lines follow the file's line endings");
        Map<String, ResourcePackAsset> assets = new LinkedHashMap<>();
        ResourcePackRegistry.load(pack.resolve(PackSourceMerge.REGISTRY)).assets().forEach(a -> assets.put(a.id(), a));
        assertEquals("item/nitric_acid_server", assets.get("nitric-acid").texture(), "the server's edit stays");
        for (ResourcePackAsset shipped : ResourcePackRegistry.parse(shippedRegistry.lines().toList()).assets()) {
            if (ACID_ASSETS.contains(shipped.id())) assertEquals(shipped, assets.get(shipped.id()));
        }
        JsonObject lang = JsonParser.parseString(Files.readString(pack.resolve(LANG))).getAsJsonObject();
        assertEquals("Ácido del server", lang.get("item.bigcasares.nitric_acid").getAsString());
        assertEquals("Máscara Antigás", lang.get("item.bigcasares.gas_mask").getAsString());

        RuntimePackSeedResult again = new RuntimePackSourceSeeder().seed(new ByteArrayInputStream(seed), pack);
        assertEquals(List.of(), again.addedEntries(), "nothing is added twice");
        assertEquals(registry, Files.readString(pack.resolve(PackSourceMerge.REGISTRY)));

        Path output = tempDir.resolve("packs");
        new ResourcePackBuilder(pack, output).build();
        String bedrockTextures = Files.readString(output.resolve("assembled/bedrock/textures/item_texture.json"));
        for (String id : ACID_ASSETS) {
            assertTrue(bedrockTextures.contains("\"bigcasares." + id.replace('-', '_') + "\""), id);
        }
    }

    @Test
    void aCopyItCannotExtendSafelyIsLeftForTheOperator() throws Exception {
        Path pack = tempDir.resolve("content/pack");
        Files.createDirectories(pack.resolve("shared"));
        Files.createDirectories(pack.resolve("java/assets/bigcasares/lang"));
        String customRegistry = "assets:\n  celular:\n    type: item-model\n    texture: item/celular\nextras:\n  a: b\n";
        String brokenLang = "{\"item.bigcasares.celular\": \"Celular\",";
        Files.writeString(pack.resolve(PackSourceMerge.REGISTRY), customRegistry);
        Files.writeString(pack.resolve(LANG), brokenLang);
        byte[] seed = zip(Map.of(
            PackSourceMerge.REGISTRY, "assets:\n  celular:\n    type: item-model\n    texture: item/celular\n"
                + "  gas-mask:\n    type: item-model\n    texture: item/gas_mask\n",
            LANG, "{\n  \"item.bigcasares.celular\": \"Celular\",\n  \"item.bigcasares.gas_mask\": \"Máscara Antigás\"\n}\n"));

        RuntimePackSeedResult result = new RuntimePackSourceSeeder().seed(new ByteArrayInputStream(seed), pack);

        assertEquals(Set.of(PackSourceMerge.REGISTRY, LANG), Set.copyOf(result.needsReview()));
        assertEquals(List.of(), result.addedEntries());
        assertEquals(customRegistry, Files.readString(pack.resolve(PackSourceMerge.REGISTRY)));
        assertEquals(brokenLang, Files.readString(pack.resolve(LANG)));
    }

    @Test
    void anEmptyLangObjectGetsItsFirstKeysWithoutAStrayComma() {
        PackSourceMerge.Outcome outcome = PackSourceMerge.lang("{}\n", "{\"a\": \"1\", \"b\": \"<2>\"}");
        assertEquals("{\n  \"a\": \"1\",\n  \"b\": \"<2>\"\n}\n", outcome.text());
        assertEquals(List.of("a", "b"), outcome.added());
    }

    @Test
    void rejectsTraversalWithoutWritingOutsideDestination() throws Exception {
        byte[] seed = zip(Map.of("../escape.txt", "bad"));

        assertThrows(IllegalArgumentException.class, () -> new RuntimePackSourceSeeder().seed(
            new ByteArrayInputStream(seed), tempDir.resolve("content/pack")));

        assertFalse(Files.exists(tempDir.resolve("escape.txt")));
    }

    @Test
    void rejectsDuplicateSeedEntries() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("java\\pack.mcmeta"));
            zip.write("one".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("java/pack.mcmeta"));
            zip.write("two".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        assertThrows(IllegalArgumentException.class, () -> new RuntimePackSourceSeeder().seed(
            new ByteArrayInputStream(bytes.toByteArray()), tempDir.resolve("content/pack")));
    }

    /** The registry without the given asset entries (their id line and every deeper line). */
    private static String withoutAssets(String registry, List<String> ids) {
        List<String> kept = new ArrayList<>();
        boolean skipping = false;
        for (String line : registry.split("\n", -1)) {
            boolean idLine = line.startsWith("  ") && !line.startsWith("   ");
            if (idLine) skipping = ids.contains(line.trim().replace(":", ""));
            if (!skipping) kept.add(line);
        }
        String result = String.join("\n", kept);
        for (String id : ids) assertFalse(result.contains("  " + id + ":"), id);
        return result;
    }

    private static String withoutKeys(String lang, List<String> keys) {
        List<String> kept = new ArrayList<>();
        for (String line : lang.split("\n", -1)) {
            if (keys.stream().noneMatch(key -> line.trim().startsWith("\"" + key + "\""))) kept.add(line);
        }
        String result = String.join("\n", kept);
        assertEquals(JsonParser.parseString(lang).getAsJsonObject().size() - keys.size(),
            JsonParser.parseString(result).getAsJsonObject().size(), "the old lang must still be valid JSON");
        return result;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static byte[] zip(Map<String, String> entries) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> entry : new LinkedHashMap<>(entries).entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
