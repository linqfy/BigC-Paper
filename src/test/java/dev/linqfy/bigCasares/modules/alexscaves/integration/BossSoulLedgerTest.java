package dev.linqfy.bigCasares.modules.alexscaves.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Each player gets each boss's soul once, and that survives a restart. */
class BossSoulLedgerTest {
    private static final Logger LOGGER = Logger.getLogger("test");

    @Test
    void aBossGivesItsSoulOncePerPlayer(@TempDir File folder) {
        BossSoulLedger ledger = new BossSoulLedger(new File(folder, BossSoulLedger.FILE), LOGGER);
        UUID ana = UUID.randomUUID();
        UUID beto = UUID.randomUUID();
        assertTrue(ledger.claim(ana, "hullbreaker"));
        assertFalse(ledger.claim(ana, "hullbreaker"), "the same boss again");
        assertTrue(ledger.claim(ana, "forsaken"), "another boss");
        assertTrue(ledger.claim(beto, "hullbreaker"), "another player");
    }

    @Test
    void theRecordSurvivesARestart(@TempDir File folder) {
        File file = new File(folder, BossSoulLedger.FILE);
        UUID ana = UUID.randomUUID();
        assertTrue(new BossSoulLedger(file, LOGGER).claim(ana, "luxtructosaurus"));
        BossSoulLedger reloaded = new BossSoulLedger(file, LOGGER);
        assertTrue(reloaded.has(ana, "luxtructosaurus"));
        assertFalse(reloaded.claim(ana, "luxtructosaurus"));
    }

    @Test
    void nothingIsGivenWhenTheRecordCannotBeSaved(@TempDir File folder) {
        // The "file" sits under a regular file, so it can never be written.
        File blocker = new File(folder, "blocker");
        assertTrue(new File(folder, "blocker").mkdirs() || blocker.isDirectory());
        File wall = new File(folder, "wall");
        try {
            assertTrue(wall.createNewFile());
        } catch (java.io.IOException failure) {
            throw new AssertionError(failure);
        }
        BossSoulLedger ledger = new BossSoulLedger(new File(wall, BossSoulLedger.FILE), LOGGER);
        UUID ana = UUID.randomUUID();
        assertFalse(ledger.claim(ana, "tremorzilla"));
        assertFalse(ledger.has(ana, "tremorzilla"), "a soul not saved is not given, and can be given later");
    }
}
