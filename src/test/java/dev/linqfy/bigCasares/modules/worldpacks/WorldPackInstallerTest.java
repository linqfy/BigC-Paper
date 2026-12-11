package dev.linqfy.bigCasares.modules.worldpacks;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldPackInstallerTest {

    @Test
    void freshWorldRequiresEveryEnabledPack(@TempDir Path level) {
        var settings = new WorldPackSettings(false, true, true, java.util.Set.of("terralith", "incendium"), List.of());
        var installed = new WorldPackInstaller.PackResult("terralith", WorldPackInstaller.Outcome.INSTALLED, level, "");
        var failed = new WorldPackInstaller.PackResult("incendium", WorldPackInstaller.Outcome.FAILED, level, "");
        var ready = new WorldPackInstaller.PackResult("incendium", WorldPackInstaller.Outcome.UNCHANGED, level, "");
        assertFalse(new WorldPackInstaller.InstallReport(List.of(installed, failed)).readyForNewWorld(settings));
        assertTrue(new WorldPackInstaller.InstallReport(List.of(installed, ready)).readyForNewWorld(settings));
    }

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-10T20:00:00Z"), ZoneOffset.UTC);

    @Test
    void installsPatchesAndSkipsOnSecondRun(@TempDir Path temp) throws IOException {
        Path archive = temp.resolve("source/test.zip");
        zip(archive, Map.of(
            "pack.mcmeta", "{\"pack\":{\"pack_format\":107}}",
            "data/terralith/loot_table/spire/treasure.json", """
                {"pools":[{"rolls":1,"entries":[
                  {"type":"minecraft:item","name":"minecraft:netherite_chestplate"},
                  {"type":"minecraft:item","name":"minecraft:enchanted_golden_apple"},
                  {"type":"minecraft:item","name":"minecraft:golden_apple"}
                ]}]}
                """
        ));
        WorldPack pack = pack(archive);
        Path data = temp.resolve("data");
        Path cache = data.resolve("world-packs/cache");
        Files.createDirectories(cache);
        Files.copy(archive, cache.resolve(pack.fileName()));

        WorldPackInstaller installer = installer(pack, false, (url, destination) -> {
        });

        WorldPackInstaller.InstallReport first = installer.install(temp.resolve("level"), data);
        assertEquals(WorldPackInstaller.Outcome.INSTALLED, first.results().getFirst().outcome());
        assertTrue(first.restartRequired());
        Path target = temp.resolve("level/datapacks/test-pack");
        assertTrue(Files.isRegularFile(target.resolve("pack.mcmeta")));
        assertTrue(Files.isRegularFile(target.resolve(WorldPackInstaller.MARKER_FILE)));
        String loot = Files.readString(target.resolve("data/terralith/loot_table/spire/treasure.json"));
        assertTrue(loot.contains("minecraft:iron_chestplate"));
        assertFalse(loot.contains("enchanted_golden_apple"));
        assertTrue(loot.contains("golden_apple"));

        WorldPackInstaller.InstallReport second = installer.install(temp.resolve("level"), data);
        assertEquals(WorldPackInstaller.Outcome.UNCHANGED, second.results().getFirst().outcome());
        assertFalse(second.restartRequired());
    }

    @Test
    void downloadsPinnedArchiveWhenCacheIsEmpty(@TempDir Path temp) throws IOException {
        Path archive = temp.resolve("source/test.zip");
        zip(archive, Map.of("pack.mcmeta", "{\"pack\":{\"pack_format\":107}}"));
        WorldPack pack = new WorldPack("test", "test-pack", "test.zip",
            "https://example.invalid/test.zip", WorldPackInstaller.digest(archive), Files.size(archive));

        WorldPackInstaller installer = installer(pack, true, (url, destination) -> Files.copy(archive, destination));
        WorldPackInstaller.InstallReport report = installer.install(temp.resolve("level"), temp.resolve("data"));

        assertEquals(WorldPackInstaller.Outcome.INSTALLED, report.results().getFirst().outcome());
        assertTrue(Files.isRegularFile(temp.resolve("level/datapacks/test-pack/pack.mcmeta")));
        assertTrue(Files.isRegularFile(temp.resolve("data/world-packs/cache/test.zip")));
    }

    @Test
    void refusesAnArchiveWithTheWrongDigest(@TempDir Path temp) throws IOException {
        Path archive = temp.resolve("source/test.zip");
        zip(archive, Map.of("pack.mcmeta", "{\"pack\":{\"pack_format\":107}}"));
        WorldPack pack = new WorldPack("test", "test-pack", "test.zip", "", "0".repeat(64), 10);
        Path data = temp.resolve("data");
        Path cache = data.resolve("world-packs/cache");
        Files.createDirectories(cache);
        Files.copy(archive, cache.resolve(pack.fileName()));

        WorldPackInstaller installer = installer(pack, false, (url, destination) -> {
        });
        WorldPackInstaller.InstallReport report = installer.install(temp.resolve("level"), data);

        assertEquals(WorldPackInstaller.Outcome.FAILED, report.results().getFirst().outcome());
        assertFalse(Files.exists(temp.resolve("level/datapacks/test-pack")));
    }

    @Test
    void rejectsArchiveEntriesThatEscapeThePackFolder(@TempDir Path temp) throws IOException {
        Path archive = temp.resolve("source/test.zip");
        zip(archive, Map.of(
            "pack.mcmeta", "{\"pack\":{\"pack_format\":107}}",
            "../escape.txt", "nope"
        ));
        WorldPack pack = pack(archive);
        Path data = temp.resolve("data");
        Path cache = data.resolve("world-packs/cache");
        Files.createDirectories(cache);
        Files.copy(archive, cache.resolve(pack.fileName()));

        WorldPackInstaller.InstallReport report = installer(pack, false, (url, destination) -> {
        }).install(temp.resolve("level"), data);

        assertEquals(WorldPackInstaller.Outcome.FAILED, report.results().getFirst().outcome());
        assertFalse(Files.exists(temp.resolve("level/escape.txt")));
        assertFalse(Files.exists(temp.resolve("level/datapacks/test-pack")));
    }


    @Test
    void overlaysAreExtractedOverTheirBaseAndRemovedWhenDisabled(@TempDir Path temp) throws IOException {
        Path baseArchive = temp.resolve("source/base.zip");
        zip(baseArchive, Map.of(
            "pack.mcmeta", "{\"pack\":{\"pack_format\":107}}",
            "data/base/a.txt", "base"
        ));
        Path overlayArchive = temp.resolve("source/overlay.zip");
        zip(overlayArchive, Map.of(
            "pack.mcmeta", "{\"pack\":{\"pack_format\":107}}",
            "data/base/a.txt", "overlay",
            "data/overlay/b.txt", "overlay"
        ));
        WorldPack base = new WorldPack("base", "test-pack", "base.zip", "",
            WorldPackInstaller.digest(baseArchive), Files.size(baseArchive));
        WorldPack overlay = new WorldPack("overlay", "test-pack", "overlay.zip", "",
            WorldPackInstaller.digest(overlayArchive), Files.size(overlayArchive),
            true, "base", true);
        Path data = temp.resolve("data");
        Path cache = data.resolve("world-packs/cache");
        Files.createDirectories(cache);
        Files.copy(baseArchive, cache.resolve(base.fileName()));
        Files.copy(overlayArchive, cache.resolve(overlay.fileName()));

        WorldPackInstaller both = installer(List.of(base, overlay), Set.of("base", "overlay"));
        WorldPackInstaller.InstallReport first = both.install(temp.resolve("level"), data);
        assertEquals(WorldPackInstaller.Outcome.INSTALLED, first.results().getFirst().outcome());
        Path target = temp.resolve("level/datapacks/test-pack");
        assertEquals("overlay", Files.readString(target.resolve("data/base/a.txt")));
        assertEquals("overlay", Files.readString(target.resolve("data/overlay/b.txt")));

        WorldPackInstaller.InstallReport second = both.install(temp.resolve("level"), data);
        assertEquals(WorldPackInstaller.Outcome.UNCHANGED, second.results().getFirst().outcome());

        WorldPackInstaller baseOnly = installer(List.of(base), Set.of("base"));
        baseOnly.install(temp.resolve("level"), data);
        assertFalse(Files.exists(target.resolve("data/overlay/b.txt")));
        assertEquals("base", Files.readString(target.resolve("data/base/a.txt")));
    }

    @Test
    void disablingAPackMovesItToBackups(@TempDir Path temp) throws IOException {
        Path archive = temp.resolve("source/test.zip");
        zip(archive, Map.of("pack.mcmeta", "{\"pack\":{\"pack_format\":107}}"));
        WorldPack pack = pack(archive);
        Path data = temp.resolve("data");
        Path cache = data.resolve("world-packs/cache");
        Files.createDirectories(cache);
        Files.copy(archive, cache.resolve(pack.fileName()));
        installer(pack, false, (url, destination) -> {
        }).install(temp.resolve("level"), data);

        WorldPackInstaller disabled = installer(pack, false, (url, destination) -> {
        }, Set.of());
        WorldPackInstaller.InstallReport report = disabled.install(temp.resolve("level"), data);

        assertEquals(WorldPackInstaller.Outcome.REMOVED, report.results().getFirst().outcome());
        assertTrue(report.restartRequired());
        assertFalse(Files.exists(temp.resolve("level/datapacks/test-pack")));
        assertTrue(Files.isDirectory(temp.resolve("data/world-packs/backups")));
    }

    private static WorldPackInstaller installer(
        WorldPack pack,
        boolean download,
        WorldPackDownloader downloader
    ) {
        return installer(pack, download, downloader, Set.of("test"));
    }

    private static WorldPackInstaller installer(
        WorldPack pack,
        boolean download,
        WorldPackDownloader downloader,
        Set<String> enabled
    ) {
        return installer(List.of(pack), download, downloader, enabled);
    }

    private static WorldPackInstaller installer(List<WorldPack> packs, Set<String> enabled) {
        return installer(packs, false, (url, destination) -> {
        }, enabled);
    }

    private static WorldPackInstaller installer(
        List<WorldPack> packs,
        boolean download,
        WorldPackDownloader downloader,
        Set<String> enabled
    ) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setLevel(Level.OFF);
        return new WorldPackInstaller(
            packs,
            new WorldPackSettings(download, true, false, enabled, List.of()),
            downloader,
            new WorldPackPatcher(true, false),
            CLOCK,
            logger
        );
    }

    private static WorldPack pack(Path archive) throws IOException {
        return new WorldPack("test", "test-pack", "test.zip", "",
            WorldPackInstaller.digest(archive), Files.size(archive));
    }

    private static void zip(Path archive, Map<String, String> entries) throws IOException {
        Files.createDirectories(archive.getParent());
        try (OutputStream output = Files.newOutputStream(archive);
             ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> entry : new LinkedHashMap<>(entries).entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }
}
