package dev.linqfy.bigCasares.modules.auth;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryStashTest {

    @TempDir
    Path directory;

    @Test
    void keepsTheStashUntilTheLoadedPlayerDataAcknowledgesItsRevision() throws IOException {
        UUID playerId = UUID.randomUUID();
        UUID revision = UUID.randomUUID();
        Path file = directory.resolve(playerId + ".yml");
        Files.writeString(file, "revision: " + revision + "\n");

        InventoryStash stash = new InventoryStash(directory);
        assertFalse(stash.retireRestored(playerId, null));
        assertFalse(stash.retireRestored(playerId, UUID.randomUUID().toString()));
        assertTrue(stash.exists(playerId));
        assertTrue(stash.retireRestored(playerId, revision.toString()));
        assertFalse(stash.exists(playerId));
    }

    @Test
    void aLegacyStashHasAStableRevisionAcrossRestarts() throws IOException {
        UUID playerId = UUID.randomUUID();
        Path file = directory.resolve(playerId + ".yml");
        Files.writeString(file, "saved-at: 5\nitems: sample\n");

        InventoryStash stash = new InventoryStash(directory);
        String restored = stash.revision(playerId).orElseThrow();
        assertTrue(new InventoryStash(directory).retireRestored(playerId, restored));
        assertFalse(stash.exists(playerId));
    }

    @Test
    void writesReadsAndRetiresRawStashAsynchronously() throws Exception {
        UUID playerId = UUID.randomUUID();
        InventoryStash stash = new InventoryStash(directory);
        InventoryStash.RawStash raw = new InventoryStash.RawStash(
            UUID.randomUUID().toString(),
            "encoded-payload",
            41,
            new InventoryStash.StashLocation("world", 1.5, 64.0, -3.25, 90.0f, 15.0f)
        );
        try (AsyncPersistence persistence = new AsyncPersistence("auth-stash-test")) {
            persistence.run(playerId, () -> stash.writeRaw(playerId, raw)).get(5, TimeUnit.SECONDS);
            Optional<InventoryStash.RawStash> loaded = persistence.submit(playerId, () -> stash.readRaw(playerId))
                .get(5, TimeUnit.SECONDS);
            assertEquals(Optional.of(raw), loaded);
            assertTrue(persistence.submit(playerId, () -> stash.retireRestored(playerId, raw.revision()))
                .get(5, TimeUnit.SECONDS));
            assertFalse(stash.exists(playerId));
        }
    }
}
