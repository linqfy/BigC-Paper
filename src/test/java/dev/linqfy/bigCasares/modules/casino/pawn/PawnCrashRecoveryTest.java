package dev.linqfy.bigCasares.modules.casino.pawn;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.modules.casino.CasinoBank;
import dev.linqfy.bigCasares.modules.casino.CasinoSettings;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PawnCrashRecoveryTest {

    private static final long HOUR = 3_600_000L;

    private static CasinoSettings.Pawn settings() {
        return new CasinoSettings.Pawn(0.6, 1.25, 0.85, 48, Appraiser.defaultPrices());
    }

    private static final class FakeBank implements CasinoBank {
        final Map<UUID, Long> balances = new HashMap<>();
        boolean throwDeposit;
        boolean throwWithdraw;
        boolean denyDeposit;
        boolean denyWithdraw;

        @Override
        public long balance(UUID player) {
            return balances.getOrDefault(player, 0L);
        }

        @Override
        public boolean withdraw(UUID player, long amount) {
            if (throwWithdraw) {
                throw new IllegalStateException("vault timeout");
            }
            if (denyWithdraw || balance(player) < amount) {
                return false;
            }
            balances.put(player, balance(player) - amount);
            return true;
        }

        @Override
        public boolean deposit(UUID player, long amount) {
            if (throwDeposit) {
                throw new IllegalStateException("vault timeout");
            }
            if (denyDeposit) {
                return false;
            }
            balances.put(player, balance(player) + amount);
            return true;
        }

        @Override
        public String format(long amount) {
            return amount + " fichas";
        }
    }

    @Test
    void interruptedPayingLoanPromotesToPayoutUncertainAndResolvesSafely(@TempDir Path dir) {
        UUID owner = UUID.randomUUID();
        File file = dir.resolve("pawn.yml").toFile();
        FakeBank bank = new FakeBank();
        AtomicLong clock = new AtomicLong(1_000L);

        PawnService service = new PawnService(settings(), bank, file, Logger.getAnonymousLogger(), clock::get);
        PawnTransaction started = service.beginPawn(owner, "data-1", "elytra", 3000, "before");
        assertTrue(service.ownsInventory(owner));
        service.recordPawnTaken(owner, started.id(), "after");
        service.markPayingLoan(owner, started.id());

        // Simulate crash before bank.deposit completed: restart promotes PAYING_LOAN -> PAYOUT_UNCERTAIN.
        PawnService restarted = new PawnService(settings(), bank, file, Logger.getAnonymousLogger(), clock::get);
        PawnTransaction recovered = restarted.pendingTransaction(owner).orElseThrow();
        assertEquals(PawnTransaction.Phase.PAYOUT_UNCERTAIN, recovered.phase());
        assertTrue(recovered.needsAdminReview());
        assertTrue(restarted.hasPending(owner));
        assertThrows(IllegalStateException.class,
            () -> restarted.beginPawn(owner, "data-2", "diamond", 100, "b2"));

        // Case A: admin confirms payout was NOT credited -> transitions to RETURNING_ITEMS and claims custody.
        assertTrue(restarted.resolveTransaction(owner, false));
        PawnTransaction returning = restarted.pendingTransaction(owner).orElseThrow();
        assertEquals(PawnTransaction.Phase.RETURNING_ITEMS, returning.phase());
        assertTrue(restarted.ownsInventory(owner));
        assertTrue(restarted.pawnedBy(owner).isEmpty());
    }

    @Test
    void bankDepositFailureMovesPawnToReturningItemsWithoutLosingTicketItem(@TempDir Path dir) {
        UUID owner = UUID.randomUUID();
        File file = dir.resolve("pawn.yml").toFile();
        FakeBank bank = new FakeBank();
        bank.denyDeposit = true;
        PawnService service = new PawnService(settings(), bank, file, Logger.getAnonymousLogger(), () -> 2_000L);

        PawnTransaction tx = service.beginPawn(owner, "item-bytes", "netherite sword", 2000, "before");
        service.recordPawnTaken(owner, tx.id(), "after");
        service.markPayingLoan(owner, tx.id());

        Optional<PawnTicket> issued = service.completePawnPayout(owner, tx.id());
        assertTrue(issued.isEmpty());
        PawnTransaction returning = service.pendingTransaction(owner).orElseThrow();
        assertEquals(PawnTransaction.Phase.RETURNING_ITEMS, returning.phase());
        assertTrue(service.ownsInventory(owner));

        // Finish returning item across restart.
        PawnService restarted = new PawnService(settings(), bank, file, Logger.getAnonymousLogger(), () -> 2_100L);
        PawnTransaction afterRestart = restarted.pendingTransaction(owner).orElseThrow();
        assertEquals(PawnTransaction.Phase.RETURNING_ITEMS, afterRestart.phase());
        restarted.recordDelivery(owner, afterRestart.id(), "after-return");
        restarted.finishDelivery(owner, afterRestart.id());
        assertFalse(restarted.hasPending(owner));
        assertFalse(restarted.ownsInventory(owner));
    }

    @Test
    void interruptedWithdrawReservesTicketAgainstExpiryAndResolvesBothWays(@TempDir Path dir) {
        UUID owner = UUID.randomUUID();
        File file = dir.resolve("pawn.yml").toFile();
        FakeBank bank = new FakeBank();
        AtomicLong clock = new AtomicLong(1_000L);

        PawnService service = new PawnService(settings(), bank, file, Logger.getAnonymousLogger(), clock::get);
        PawnTransaction pawned = service.beginPawn(owner, "data-1", "elytra", 3000, "b");
        service.recordPawnTaken(owner, pawned.id(), "a");
        service.markPayingLoan(owner, pawned.id());
        PawnTicket ticket = service.completePawnPayout(owner, pawned.id()).orElseThrow();

        // Start redeeming before expiry; ticket is reserved and hidden.
        PawnTransaction withdrawing = service.beginWithdraw(owner, PawnTransaction.Kind.REDEEM, ticket.id(), "before");
        assertTrue(service.isTicketReserved(ticket.id()));
        assertTrue(service.pawnedBy(owner).isEmpty());

        // Advance clock past hold duration: reserved ticket MUST NOT expire to showcase.
        clock.set(1_000L + 49 * HOUR);
        assertEquals(0, service.expire());

        // Restart promotes WITHDRAWING -> PAYMENT_UNCERTAIN and keeps reservation.
        PawnService restarted = new PawnService(settings(), bank, file, Logger.getAnonymousLogger(), clock::get);
        assertEquals(PawnTransaction.Phase.PAYMENT_UNCERTAIN,
            restarted.pendingTransaction(owner).orElseThrow().phase());
        assertEquals(0, restarted.expire());

        // Reverting payment un-reserves the ticket; normal expiry can now move it.
        assertTrue(restarted.resolveTransaction(owner, false));
        assertFalse(restarted.hasPending(owner));
        assertFalse(restarted.isTicketReserved(ticket.id()));
        assertEquals(1, restarted.expire());
        assertEquals(1, restarted.showcase().size());
    }

    @Test
    void throwingWithdrawBecomesPaymentUncertainAndAdminConfirmStartsDelivery(@TempDir Path dir) {
        UUID buyer = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        File file = dir.resolve("pawn.yml").toFile();
        FakeBank bank = new FakeBank();
        bank.balances.put(buyer, 10_000L);
        PawnService service = new PawnService(settings(), bank, file, Logger.getAnonymousLogger(), () -> 5_000L);

        PawnTransaction p = service.beginPawn(seller, "data-x", "elytra", 3000, "b");
        service.recordPawnTaken(seller, p.id(), "a");
        service.markPayingLoan(seller, p.id());
        PawnTicket ticket = service.completePawnPayout(seller, p.id()).orElseThrow();

        // Expire to showcase.
        PawnService aged = new PawnService(settings(), bank, file, Logger.getAnonymousLogger(), () -> 5_000L + 49 * HOUR);
        assertEquals(1, aged.expire());

        bank.throwWithdraw = true;
        PawnTransaction withdraw = aged.beginWithdraw(buyer, PawnTransaction.Kind.BUY, ticket.id(), "b2");
        assertThrows(IllegalStateException.class, () -> aged.executeWithdraw(buyer, withdraw.id()));
        assertEquals(PawnTransaction.Phase.PAYMENT_UNCERTAIN, aged.pendingTransaction(buyer).orElseThrow().phase());

        // Admin confirms Vault DID charge buyer -> ticket removed & queued for delivery.
        assertTrue(aged.resolveTransaction(buyer, true));
        PawnTransaction delivery = aged.pendingTransaction(buyer).orElseThrow();
        assertEquals(PawnTransaction.Phase.DELIVERING_ITEMS, delivery.phase());
        assertTrue(aged.showcase().isEmpty());
        assertTrue(aged.ownsInventory(buyer));
    }

    @Test
    void corruptPawnFileFailsClosedWithoutOverwriting(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("pawn.yml");
        Files.writeString(file, "tickets:\n  bad: [unclosed");
        PawnService service = new PawnService(settings(), new FakeBank(), file.toFile(), Logger.getAnonymousLogger(), () -> 0L);

        assertTrue(service.storageFaulted());
        assertThrows(IllegalStateException.class,
            () -> service.beginPawn(UUID.randomUUID(), "data", "item", 100, "before"));
        assertEquals("tickets:\n  bad: [unclosed", Files.readString(file));
    }

    @Test
    void recoversConfirmedTakingAndDeliveryReceiptsFromPlayerDataFile(@TempDir Path dir) throws Exception {
        UUID playerId = UUID.randomUUID();
        File pawnFile = dir.resolve("pawn.yml").toFile();
        Path worldFolder = dir.resolve("world");
        Path datFile = worldFolder.resolve("playerdata").resolve(playerId + ".dat");
        Files.createDirectories(datFile.getParent());

        FakeBank bank = new FakeBank();
        try (AsyncPersistence persistence = new AsyncPersistence("pawn-recovery-test")) {
            PawnService service = new PawnService(settings(), bank, pawnFile, Logger.getAnonymousLogger(),
                () -> 1_000L, persistence, Runnable::run);
            PawnTransaction tx = service.beginPawn(playerId, "encoded-item", "elytra", 3000, "before");
            service.recordPawnTaken(playerId, tx.id(), "after");

            writeReceiptDat(datFile, "bigcasares:pawn_take_receipt", tx.receiptId());
            List<String> messages = new ArrayList<>();
            Player player = fakePlayer(playerId, worldFolder, messages);

            service.recover(null, player, 48);
            persistence.drain(java.time.Duration.ofSeconds(5));

            assertFalse(service.hasPending(playerId));
            assertEquals(1800L, bank.balance(playerId));
            assertEquals(1, service.pawnedBy(playerId).size());
            assertTrue(messages.stream().anyMatch(msg -> msg.contains("Boleta")));
        }

        // Now verify DELIVERY_RECEIPT confirmation retries retire DELIVERING_ITEMS cleanly.
        try (AsyncPersistence persistence = new AsyncPersistence("pawn-delivery-test")) {
            bank.balances.put(playerId, 5_000L);
            PawnService service = new PawnService(settings(), bank, pawnFile, Logger.getAnonymousLogger(),
                () -> 2_000L, persistence, Runnable::run);
            String ticketId = service.pawnedBy(playerId).getFirst().id();
            PawnTransaction w = service.beginWithdraw(playerId, PawnTransaction.Kind.REDEEM, ticketId, "b");
            PawnTransaction delivering = service.executeWithdraw(playerId, w.id()).orElseThrow();
            service.recordDelivery(playerId, delivering.id(), "after-delivery");

            writeReceiptDat(datFile, "bigcasares:pawn_delivery_receipt", delivering.receiptId());
            List<String> messages = new ArrayList<>();
            Player player = fakePlayer(playerId, worldFolder, messages);

            service.recover(null, player, 48);
            persistence.drain(java.time.Duration.ofSeconds(5));

            assertFalse(service.hasPending(playerId));
            assertFalse(service.ownsInventory(playerId));
            assertTrue(messages.stream().anyMatch(msg -> msg.contains("confirmó la entrega")));
        }
    }

    private static void writeReceiptDat(Path datFile, String key, String receipt) throws Exception {
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(datFile)))) {
            out.writeByte(8);
            out.writeUTF(key);
            out.writeUTF(receipt);
        }
    }

    private static Player fakePlayer(UUID playerId, Path worldFolder, List<String> messages) {
        World world = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
            (proxy, method, args) -> method.getName().equals("getWorldFolder") ? worldFolder.toFile() : null);
        Server server = (Server) Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[]{Server.class},
            (proxy, method, args) -> method.getName().equals("getWorlds") ? List.of(world) : null);
        PersistentDataContainer pdc = (PersistentDataContainer) Proxy.newProxyInstance(
            PersistentDataContainer.class.getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class},
            (proxy, method, args) -> null);
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> playerId;
                case "getName" -> "Tester";
                case "isOnline" -> true;
                case "getServer" -> server;
                case "getPersistentDataContainer" -> pdc;
                case "sendMessage" -> {
                    if (args != null && args.length > 0 && args[0] != null) {
                        messages.add(String.valueOf(args[0]));
                    }
                    yield null;
                }
                default -> null;
            });
    }
}
