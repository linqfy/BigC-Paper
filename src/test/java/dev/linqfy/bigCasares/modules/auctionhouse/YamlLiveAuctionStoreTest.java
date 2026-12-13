package dev.linqfy.bigCasares.modules.auctionhouse;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class YamlLiveAuctionStoreTest {
    @Test
    void noFileIsAnEmptyQueue(@TempDir Path dir) {
        var snapshot = new YamlLiveAuctionStore(dir.resolve("live.yml"), Logger.getAnonymousLogger()).load();
        assertTrue(snapshot.queue().isEmpty());
        assertTrue(snapshot.reviews().isEmpty());
        assertEquals(1, snapshot.nextId());
    }

    @Test
    void aLotWithoutItsItemIsSkippedButTheRestLoads(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("live.yml");
        Files.writeString(file, "next-id: 7\nqueue:\n- id: 3\n  base: 100\n  added-by: 00000000-0000-0000-0000-00000000000a\n");
        var snapshot = new YamlLiveAuctionStore(file, Logger.getAnonymousLogger()).load();
        assertTrue(snapshot.queue().isEmpty());
        assertEquals(7, snapshot.nextId());
    }

    @Test
    void anUnreadableSaleUnderReviewStopsTheLoad(@TempDir Path dir) throws Exception {
        // A sale under review holds money or an item: it must never be dropped silently.
        Path file = dir.resolve("live.yml");
        Files.writeString(file, "reviews:\n  receipt-1:\n    bidder: not-a-uuid\n    phase: CHARGING\n");
        YamlLiveAuctionStore store = new YamlLiveAuctionStore(file, Logger.getAnonymousLogger());
        assertThrows(RuntimeException.class, store::load);
    }

    @Test
    void aBrokenFileStopsTheLoadInsteadOfBeingOverwritten(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("live.yml");
        Files.writeString(file, "queue: [\n");
        assertThrows(IllegalStateException.class, () -> new YamlLiveAuctionStore(file, Logger.getAnonymousLogger()).load());
    }
}
