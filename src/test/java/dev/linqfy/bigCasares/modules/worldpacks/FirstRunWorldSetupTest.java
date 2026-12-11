package dev.linqfy.bigCasares.modules.worldpacks;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FirstRunWorldSetupTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-10T20:00:00Z"), ZoneOffset.UTC);

    @Test
    void recognisesOnlyWorldsWithNoPlayerHistory(@TempDir Path temp) throws IOException {
        Path fresh = freshWorld(temp.resolve("fresh"));
        assertTrue(FirstRunWorldSetup.isFresh(fresh));

        Path played = freshWorld(temp.resolve("played"));
        Files.createDirectories(played.resolve("playerdata"));
        Files.writeString(played.resolve("playerdata/00000000-0000-0000-0000-000000000000.dat"), "player");
        assertFalse(FirstRunWorldSetup.isFresh(played));

        Path advanced = freshWorld(temp.resolve("advanced"));
        Files.createDirectories(advanced.resolve("advancements"));
        Files.writeString(advanced.resolve("advancements/00000000-0000-0000-0000-000000000000.json"), "{}");
        assertFalse(FirstRunWorldSetup.isFresh(advanced));

        Path modern = freshWorld(temp.resolve("modern"));
        Files.createDirectories(modern.resolve("players/data"));
        Files.writeString(modern.resolve("players/data/player.dat"), "player");
        assertFalse(FirstRunWorldSetup.isFresh(modern));
    }

    @Test
    void copiesThePacksAndSwitchesLevelName(@TempDir Path temp) throws IOException {
        Path level = freshWorld(temp.resolve("world"));
        Files.createDirectories(level.resolve("region"));
        Files.writeString(level.resolve("region/r.0.0.mca"), "chunk");
        Files.createDirectories(level.resolve("datapacks/terralith"));
        Files.writeString(level.resolve("datapacks/terralith/pack.mcmeta"), "{}");
        Files.writeString(level.getParent().resolve("server.properties"), "motd=hi\nlevel-name=world\n");

        FirstRunWorldSetup setup = setup(temp.resolve("data"));
        assertTrue(prepare(setup, level, true));

        Path fresh = level.getParent().resolve("world-worldpacks");
        assertTrue(Files.isRegularFile(fresh.resolve("datapacks/terralith/pack.mcmeta")));
        assertFalse(Files.exists(fresh.resolve("level.dat")), "the restart must create the level");
        assertTrue(Files.isRegularFile(level.resolve("level.dat")), "the old world is untouched");
        assertEquals("level-name=world-worldpacks", secondLine(level.getParent().resolve("server.properties")));
        assertEquals("DONE", state(temp.resolve("data")).get("status").getAsString());
    }

    @Test
    void doesNothingWhenSomebodyAlreadyPlayed(@TempDir Path temp) throws IOException {
        Path level = freshWorld(temp.resolve("world"));
        Files.createDirectories(level.resolve("playerdata"));
        Files.writeString(level.resolve("playerdata/player.dat"), "player");
        Files.writeString(level.getParent().resolve("server.properties"), "level-name=world\n");

        FirstRunWorldSetup setup = setup(temp.resolve("data"));
        assertFalse(prepare(setup, level, true));
        assertFalse(Files.exists(level.getParent().resolve("world-worldpacks")));
    }

    @Test
    void neverPreparesTwice(@TempDir Path temp) throws IOException {
        Path level = freshWorld(temp.resolve("world"));
        Files.createDirectories(level.resolve("datapacks"));
        Files.writeString(level.getParent().resolve("server.properties"), "level-name=world\n");
        Path data = temp.resolve("data");

        FirstRunWorldSetup first = setup(data);
        assertTrue(prepare(first, level, true));
        assertFalse(prepare(setup(data), level, true));
    }


    @Test
    void retriesAnInterruptedPreparation(@TempDir Path temp) throws IOException {
        Path level = freshWorld(temp.resolve("world"));
        Files.createDirectories(level.resolve("datapacks/terralith"));
        Files.writeString(level.resolve("datapacks/terralith/pack.mcmeta"), "{}");
        Files.writeString(level.getParent().resolve("server.properties"), "level-name=world\n");
        Path data = temp.resolve("data");
        Path fresh = level.getParent().resolve("world-worldpacks");
        com.google.gson.JsonObject pending = new com.google.gson.JsonObject();
        pending.addProperty("status", "PENDING");
        pending.addProperty("old-level", level.toAbsolutePath().normalize().toString());
        pending.addProperty("new-level", fresh.toAbsolutePath().normalize().toString());
        WorldPackJson.write(data.resolve(FirstRunWorldSetup.STATE_FILE), pending);

        assertFalse(prepare(setup(data), level, false));
        assertTrue(prepare(setup(data), level, true));
        assertTrue(Files.isRegularFile(fresh.resolve("datapacks/terralith/pack.mcmeta")));
        assertEquals("DONE", state(data).get("status").getAsString());
    }

    @Test
    void leavesTheWorldAloneWithoutAFreshInstall(@TempDir Path temp) throws IOException {
        Path level = freshWorld(temp.resolve("world"));
        Files.createDirectories(level.resolve("datapacks"));
        Files.writeString(level.getParent().resolve("server.properties"), "level-name=world\n");

        assertFalse(prepare(setup(temp.resolve("data")), level, false));
    }

    private static boolean prepare(FirstRunWorldSetup setup, Path level, boolean packsReady) throws IOException {
        FirstRunWorldSetup.Prepared prepared = setup.stage(level, packsReady);
        return prepared != null && setup.activate(prepared);
    }

    private static FirstRunWorldSetup setup(Path data) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setLevel(Level.OFF);
        return new FirstRunWorldSetup(data, logger, CLOCK);
    }

    private static Path freshWorld(Path level) throws IOException {
        Files.createDirectories(level);
        Files.writeString(level.resolve("level.dat"), "level");
        return level;
    }

    private static String secondLine(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        return lines.get(1);
    }

    private static JsonObject state(Path data) throws IOException {
        return WorldPackJson.readObject(data.resolve(FirstRunWorldSetup.STATE_FILE));
    }
}
