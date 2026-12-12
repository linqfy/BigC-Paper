package dev.linqfy.bigCasares.modules.inventoryhistory;

import dev.linqfy.bigCasares.modules.inventoryhistory.InventoryHistoryStore.Entry;
import dev.linqfy.bigCasares.modules.inventoryhistory.InventoryHistoryStore.Metadata;
import dev.linqfy.bigCasares.modules.inventoryhistory.InventoryHistoryStore.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryHistoryStoreTest {
    @TempDir
    Path directory;

    @Test
    void storesMultipleSnapshotsAndListsByUtcDateAfterReopening() throws IOException {
        UUID player = UUID.randomUUID();
        Entry earlier = entry(player, "2026-12-09T23:59:59.999999999Z", Reason.BEFORE_CLEAR);
        Entry death = entry(player, "2026-12-10T00:00:00Z", Reason.PRE_DEATH);
        Entry later = entry(player, "2026-12-10T15:00:00Z", Reason.BEFORE_ADMIN_RESTORE);
        UUID otherPlayer = UUID.randomUUID();
        InventoryHistoryStore store = new InventoryHistoryStore(directory);
        store.save(later);
        store.save(earlier);
        store.save(death);
        store.save(entry(otherPlayer, "2026-12-10T15:00:00Z", Reason.BEFORE_REPLACE));

        InventoryHistoryStore reopened = new InventoryHistoryStore(directory);
        assertEquals(List.of(later.metadata(), death.metadata(), earlier.metadata()), reopened.list(player, null));
        assertEquals(List.of(later.metadata(), death.metadata()), reopened.list(player, LocalDate.parse("2026-12-10")));
        assertEquals(List.of(earlier.metadata()), reopened.list(player, LocalDate.parse("2026-12-09")));
        assertTrue(reopened.list(UUID.randomUUID(), null).isEmpty());
        assertTrue(reopened.load(otherPlayer, death.metadata().id()).isEmpty());

        Entry loaded = reopened.load(player, death.metadata().id()).orElseThrow();
        assertEquals(death.metadata(), loaded.metadata());
        assertArrayEquals(death.contents(), loaded.contents());
    }

    @Test
    void protectsPayloadFromCallerMutationAndDuplicateSave() throws IOException {
        UUID player = UUID.randomUUID();
        byte[] payload = {9, 8, 7};
        Entry original = new Entry(new Metadata(UUID.randomUUID(), player, "Jugador", Instant.EPOCH, Reason.BEFORE_REPLACE),
            payload);
        payload[0] = 0;
        original.contents()[1] = 0;
        InventoryHistoryStore store = new InventoryHistoryStore(directory);

        store.save(original);
        assertThrows(IOException.class, () -> store.save(new Entry(original.metadata(), new byte[]{0})));
        assertArrayEquals(new byte[]{9, 8, 7}, store.load(player, original.metadata().id()).orElseThrow().contents());
        assertThrows(IllegalArgumentException.class, () -> new Entry(original.metadata(), new byte[0]));
    }

    @Test
    void rejectsCorruptPayloadAndKeepsOtherSnapshotsBrowsable() throws IOException {
        UUID player = UUID.randomUUID();
        Entry good = entry(player, "2026-12-10T12:00:00Z", Reason.BEFORE_CLEAR);
        Entry damaged = entry(player, "2026-12-10T14:00:00Z", Reason.PRE_DEATH);
        InventoryHistoryStore store = new InventoryHistoryStore(directory);
        store.save(damaged);
        Path file;
        try (var files = Files.list(directory.resolve(player.toString()))) {
            file = files.findFirst().orElseThrow();
        }
        store.save(good);

        byte[] bytes = Files.readAllBytes(file);
        bytes[bytes.length - 1] ^= 1;
        Files.write(file, bytes);
        assertThrows(IOException.class, () -> store.load(player, damaged.metadata().id()));

        Files.write(file, Arrays.copyOf(bytes, bytes.length - 1));
        assertEquals(List.of(good.metadata()), store.list(player, null));
        assertThrows(IOException.class, () -> store.load(player, damaged.metadata().id()));
    }

    private static Entry entry(UUID player, String timestamp, Reason reason) {
        return new Entry(new Metadata(UUID.randomUUID(), player, "Jugadór", Instant.parse(timestamp), reason),
            new byte[]{1, 2, 3});
    }
}
