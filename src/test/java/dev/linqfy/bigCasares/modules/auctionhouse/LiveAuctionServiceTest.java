package dev.linqfy.bigCasares.modules.auctionhouse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static dev.linqfy.bigCasares.modules.auctionhouse.LiveAuctionService.BidStatus.ALREADY_WINNING;
import static dev.linqfy.bigCasares.modules.auctionhouse.LiveAuctionService.BidStatus.BLOCKED;
import static dev.linqfy.bigCasares.modules.auctionhouse.LiveAuctionService.BidStatus.NOT_BIDDING;
import static dev.linqfy.bigCasares.modules.auctionhouse.LiveAuctionService.BidStatus.OK;
import static dev.linqfy.bigCasares.modules.auctionhouse.LiveAuctionService.BidStatus.STALE;
import static dev.linqfy.bigCasares.modules.auctionhouse.LiveAuctionService.BidStatus.TOO_HIGH;
import static dev.linqfy.bigCasares.modules.auctionhouse.LiveAuctionService.BidStatus.TOO_LOW;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiveAuctionServiceTest {
    private static final UUID ADMIN = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID ANA = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID BETO = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID CARLA = UUID.fromString("00000000-0000-0000-0000-000000000003");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-28T21:00:00Z"));
    private final FakeBank bank = new FakeBank();
    private final MemoryStore store = new MemoryStore();
    private final Map<UUID, List<String>> claims = new HashMap<>();
    private final List<LiveAuctionService.Event<String>> events = new ArrayList<>();
    private boolean failDelivery;
    private LiveAuctionService<String> service;

    /** 10 s countdown, 60 s lots extended to 15 s, 5 s pause, increment 5 % or $10, bids up to $100000. */
    private final LiveAuctionSettings settings = new LiveAuctionSettings(Duration.ofSeconds(10), Duration.ofSeconds(60),
        Duration.ofSeconds(15), Duration.ofSeconds(5), 5, 10, 100_000, true, List.of());

    @BeforeEach
    void setUp() {
        service = create();
        bank.balances.put(ANA, 5_000L);
        bank.balances.put(BETO, 5_000L);
        bank.balances.put(CARLA, 5_000L);
    }

    private LiveAuctionService<String> create() {
        LiveAuctionService<String> created = new LiveAuctionService<>(settings, bank, store, (player, item) -> {
            if (failDelivery) throw new IllegalStateException("claim box unavailable");
            claims.computeIfAbsent(player, key -> new ArrayList<>()).add(item);
        }, clock, null);
        created.listener(events::add);
        return created;
    }

    private void queue(String... items) {
        for (String item : items) service.addLot(ADMIN, "Admin", item, 100);
    }

    private void openAndStart() {
        assertEquals(LiveAuctionService.OpenStatus.OPENED, service.open());
        assertEquals(LiveAuctionService.State.COUNTDOWN, service.state());
        clock.advance(Duration.ofSeconds(10));
        service.tick();
        assertEquals(LiveAuctionService.State.BIDDING, service.state());
    }

    private void endLot() {
        clock.advance(Duration.ofSeconds(61));
        service.tick();
    }

    @Test
    void theFirstBidStartsAtTheBaseAndEachNextAddsTheIncrement() {
        queue("espada", "pico");
        openAndStart();
        assertEquals(100, service.minimum());
        assertEquals(TOO_LOW, service.bid(ANA, "Ana", 99, -1).status());
        assertEquals(OK, service.bid(ANA, "Ana", 100, 0).status());
        assertEquals(110, service.minimum(), "$10 is more than 5 % of 100");
        assertEquals(ALREADY_WINNING, service.bid(ANA, "Ana", 500, -1).status());
        assertEquals(OK, service.bid(BETO, "Beto", 1_000, -1).status());
        assertEquals(1_050, service.minimum(), "5 % of 1000 is more than $10");
        assertEquals(TOO_HIGH, service.bid(CARLA, "Carla", 100_001, -1).status());
    }

    @Test
    void aButtonDrawnBeforeAnotherBidIsRefusedInsteadOfRaisingMore() {
        queue("espada");
        openAndStart();
        assertEquals(OK, service.bid(ANA, "Ana", 100, 0).status());
        // Beto's screen still showed no bids when he clicked "Pujar $100".
        LiveAuctionService.BidResult stale = service.bid(BETO, "Beto", 100, 0);
        assertEquals(STALE, stale.status());
        assertEquals(110, stale.minimum());
        assertEquals(OK, service.bid(BETO, "Beto", 110, 100).status());
    }

    @Test
    void aLateBidExtendsTheLotToFifteenSeconds() {
        queue("espada");
        openAndStart();
        clock.advance(Duration.ofSeconds(55));
        assertEquals(OK, service.bid(ANA, "Ana", 100, 0).status());
        Instant extended = service.view().endsAt();
        assertEquals(clock.instant().plusSeconds(15), extended);
        clock.advance(Duration.ofSeconds(14));
        service.tick();
        assertEquals(LiveAuctionService.State.BIDDING, service.state());
        clock.advance(Duration.ofSeconds(1));
        service.tick();
        assertEquals(LiveAuctionService.State.PAUSE, service.state());
        assertEquals(NOT_BIDDING, service.bid(BETO, "Beto", 500, -1).status());
    }

    @Test
    void theWinnerPaysAtTheEndAndTheItemGoesToTheirClaimBox() {
        queue("espada", "pico");
        openAndStart();
        service.bid(ANA, "Ana", 100, -1);
        service.bid(BETO, "Beto", 300, -1);
        assertEquals(5_000L, bank.balance(BETO), "nothing is charged while bidding");
        endLot();
        assertEquals(4_700L, bank.balance(BETO));
        assertEquals(5_000L, bank.balance(ANA));
        assertEquals(List.of("espada"), claims.get(BETO));
        var view = service.view();
        assertEquals(LiveAuctionService.State.PAUSE, view.state());
        assertTrue(view.outcome().sold());
        assertEquals("Beto", view.outcome().winnerName());
        assertEquals(List.of("pico"), service.queue().stream().map(LiveLot::item).toList());
        assertTrue(store.saved.reviews().isEmpty());
    }

    @Test
    void aWinnerWhoCannotPayPassesTheLotToTheNextBidderAndIsBlockedForTheEvent() {
        queue("espada", "pico");
        openAndStart();
        bank.balances.put(BETO, 50L);
        service.bid(ANA, "Ana", 100, -1);
        service.bid(BETO, "Beto", 2_000, -1);
        service.bid(ANA, "Ana", 2_200, -1);
        service.bid(BETO, "Beto", 4_000, -1);
        endLot();
        assertEquals(50L, bank.balance(BETO));
        assertEquals(5_000L - 2_200, bank.balance(ANA), "Ana pays her own best bid");
        assertEquals(List.of("espada"), claims.get(ANA));
        assertTrue(events.stream().anyMatch(event -> event.kind() == LiveAuctionService.EventKind.NON_PAYER
            && event.name().equals("Beto")));
        clock.advance(Duration.ofSeconds(5));
        service.tick();
        assertEquals("pico", service.view().lot().item());
        assertEquals(BLOCKED, service.bid(BETO, "Beto", 100, -1).status());
    }

    @Test
    void aLotNobodyPaysForGoesToTheEndOfTheQueueAndIsNotOfferedAgainInTheEvent() {
        queue("espada", "pico");
        openAndStart();
        endLot();
        assertFalse(service.view().outcome().sold());
        assertEquals(List.of("pico", "espada"), service.queue().stream().map(LiveLot::item).toList());
        clock.advance(Duration.ofSeconds(5));
        service.tick();
        assertEquals("pico", service.view().lot().item());
        assertEquals(2, service.view().number());
        assertEquals(2, service.view().total());
        endLot();
        clock.advance(Duration.ofSeconds(5));
        service.tick();
        assertEquals(LiveAuctionService.State.IDLE, service.state());
        assertEquals(List.of("espada", "pico"), store.saved.queue().stream().map(LiveLot::item).toList());
        assertTrue(events.stream().anyMatch(event -> event.kind() == LiveAuctionService.EventKind.ENDED));
    }

    @Test
    void thePlayerViewNeverHoldsTheNextLot() {
        queue("espada", "pico", "secreto");
        assertEquals(LiveAuctionService.OpenStatus.OPENED, service.open());
        var countdown = service.view();
        assertNull(countdown.lot());
        assertEquals(3, countdown.total());
        clock.advance(Duration.ofSeconds(10));
        service.tick();
        var bidding = service.view();
        assertEquals("espada", bidding.lot().item());
        assertEquals(1, bidding.number());
        assertFalse(bidding.toString().contains("pico") || bidding.toString().contains("secreto"));
        service.bid(ANA, "Ana", 100, -1);
        endLot();
        assertFalse(service.view().toString().contains("pico"), "the pause shows the sold lot, not the next one");
        for (var event : events) {
            assertFalse(event.toString().contains("pico") || event.toString().contains("secreto"));
        }
    }

    @Test
    void anUncertainChargeWaitsForAnAdminAndIsNeverRetried() {
        queue("espada");
        openAndStart();
        service.bid(ANA, "Ana", 400, -1);
        bank.throwOnWithdraw = true;
        endLot();
        assertEquals(1, service.reviews().size());
        LiveReview<String> review = service.reviews().getFirst();
        assertEquals(LiveReview.Phase.CHARGING, review.phase());
        assertTrue(service.queue().isEmpty());
        assertNull(claims.get(ANA));
        // After a restart the sale is still under review and the lot is not offered again.
        LiveAuctionService<String> restarted = create();
        assertEquals(1, restarted.reviews().size());
        assertTrue(restarted.queue().isEmpty());
        assertEquals(LiveAuctionService.ResolveStatus.NOT_FOUND, restarted.resolve(review.lot().id(), "wrong", true));
        assertEquals(LiveAuctionService.ResolveStatus.RESOLVED, restarted.resolve(review.lot().id(), review.receipt(), true));
        assertEquals(List.of("espada"), claims.get(ANA));
        assertTrue(store.saved.reviews().isEmpty());
    }

    @Test
    void anUncertainChargeTheAdminFindsUnpaidGoesBackToTheQueue() {
        queue("espada");
        openAndStart();
        service.bid(ANA, "Ana", 400, -1);
        bank.throwOnWithdraw = true;
        endLot();
        LiveReview<String> review = service.reviews().getFirst();
        assertEquals(LiveAuctionService.ResolveStatus.RESOLVED, service.resolve(review.lot().id(), review.receipt(), false));
        assertEquals(List.of("espada"), service.queue().stream().map(LiveLot::item).toList());
        assertNull(claims.get(ANA));
    }

    @Test
    void aPaidLotThatCouldNotBeDeliveredIsKeptForReview() {
        queue("espada");
        openAndStart();
        service.bid(ANA, "Ana", 400, -1);
        failDelivery = true;
        endLot();
        assertEquals(4_600L, bank.balance(ANA));
        LiveReview<String> review = service.reviews().getFirst();
        assertEquals(LiveReview.Phase.DELIVERING, review.phase());
        assertEquals(LiveAuctionService.ResolveStatus.FAILED, service.resolve(review.lot().id(), review.receipt(), false));
        failDelivery = false;
        assertEquals(LiveAuctionService.ResolveStatus.RESOLVED, service.resolve(review.lot().id(), review.receipt(), false));
        assertEquals(List.of("espada"), claims.get(ANA));
    }

    @Test
    void closingOrRestartingMidLotPutsItBackAtTheFrontAndDropsItsBids() {
        queue("espada", "pico", "hacha");
        openAndStart();
        service.bid(ANA, "Ana", 100, -1);
        endLot();
        clock.advance(Duration.ofSeconds(5));
        service.tick();
        assertEquals("pico", service.view().lot().item());
        service.bid(BETO, "Beto", 500, -1);
        assertTrue(service.close());
        assertEquals(LiveAuctionService.State.IDLE, service.state());
        assertEquals(List.of("pico", "hacha"), store.saved.queue().stream().map(LiveLot::item).toList());
        assertEquals(5_000L, bank.balance(BETO));
        // A restart reads the same queue: the interrupted lot is first.
        assertEquals(List.of("pico", "hacha"), create().queue().stream().map(LiveLot::item).toList());
    }

    @Test
    void lotsAddedDuringAnEventWaitForTheNextOne() {
        queue("espada");
        openAndStart();
        service.addLot(ADMIN, "Admin", "nuevo", 100);
        assertEquals(1, service.view().total());
        endLot();
        clock.advance(Duration.ofSeconds(5));
        service.tick();
        assertEquals(LiveAuctionService.State.IDLE, service.state());
        assertEquals(List.of("nuevo", "espada"), service.queue().stream().map(LiveLot::item).toList());
    }

    @Test
    void anAdminTakesAWaitingLotBackButNotTheOneOnTheBlock() {
        queue("espada", "pico");
        long pico = service.queue().get(1).id();
        openAndStart();
        assertTrue(service.removeLot(service.queue().getFirst().id()).isEmpty());
        assertEquals("pico", service.removeLot(pico).orElseThrow().item());
        assertEquals(List.of("pico"), claims.get(ADMIN));
        assertEquals(1, service.view().total());
    }

    @Test
    void anUnsavedLotIsNotQueuedSoTheAdminKeepsTheItem() {
        store.fail = true;
        assertThrows(IllegalStateException.class, () -> service.addLot(ADMIN, "Admin", "espada", 100));
        assertTrue(service.queue().isEmpty());
        store.fail = false;
        assertEquals(1, service.addLot(ADMIN, "Admin", "espada", 100).id());
    }

    @Test
    void anEmptyQueueCannotOpenAndAnOpenEventCannotOpenTwice() {
        assertEquals(LiveAuctionService.OpenStatus.EMPTY_QUEUE, service.open());
        queue("espada");
        assertEquals(LiveAuctionService.OpenStatus.OPENED, service.open());
        assertEquals(LiveAuctionService.OpenStatus.ALREADY_OPEN, service.open());
        assertEquals(NOT_BIDDING, service.bid(ANA, "Ana", 100, -1).status(), "no bids during the countdown");
    }

    @Test
    void aButtonOrDialogDrawnForOneLotNeverBidsOnTheNext() {
        queue("espada", "pico");
        openAndStart();
        long espada = service.view().lot().id();
        endLot();
        clock.advance(Duration.ofSeconds(5));
        service.tick();
        assertEquals("pico", service.view().lot().item());
        assertEquals(STALE, service.bid(ANA, "Ana", 100, 0, espada).status());
        assertEquals(OK, service.bid(ANA, "Ana", 100, 0, service.view().lot().id()).status());
    }

    @Test
    void aDepositIsOnlyQueuedOnceTheAdminsPlayerDataShowsTheItemLeft() {
        var deposit = service.prepareDeposit(ADMIN, "Admin", "espada", 100);
        assertTrue(service.queue().isEmpty(), "a deposit is not offered");
        assertEquals(1, store.saved.deposits().size());
        // A restart before the receipt was checked keeps the deposit pending.
        LiveAuctionService<String> restarted = create();
        assertEquals(1, restarted.deposits().size());
        restarted.recoverDeposit(deposit.lot().id(), true);
        assertEquals(List.of("espada"), restarted.queue().stream().map(LiveLot::item).toList());
        assertTrue(store.saved.deposits().isEmpty());

        var unsaved = restarted.prepareDeposit(ADMIN, "Admin", "pico", 100);
        restarted.recoverDeposit(unsaved.lot().id(), false);
        assertEquals(List.of("espada"), restarted.queue().stream().map(LiveLot::item).toList(), "the admin still has the item");
        assertTrue(restarted.deposits().isEmpty());
        assertTrue(restarted.prepareDeposit(ADMIN, "Admin", "hacha", 100).lot().id() > unsaved.lot().id());
    }

    @Test
    void aRemovedLotThatCouldNotBeDeliveredStaysUnderReviewInsteadOfVanishing() {
        queue("espada");
        long id = service.queue().getFirst().id();
        failDelivery = true;
        assertEquals("espada", service.removeLot(id).orElseThrow().item());
        assertTrue(service.queue().isEmpty());
        LiveReview<String> review = service.reviews().getFirst();
        assertEquals(LiveReview.Phase.DELIVERING, review.phase());
        assertEquals(ADMIN, review.bidder());
        assertEquals(1, store.saved.reviews().size());
        failDelivery = false;
        assertEquals(LiveAuctionService.ResolveStatus.RESOLVED, service.resolve(id, review.receipt(), false));
        assertEquals(List.of("espada"), claims.get(ADMIN));
    }

    @Test
    void aRemovalThatCannotBeSavedKeepsTheLotQueued() {
        queue("espada");
        store.fail = true;
        assertThrows(IllegalStateException.class, () -> service.removeLot(service.queue().getFirst().id()));
        assertEquals(List.of("espada"), service.queue().stream().map(LiveLot::item).toList());
        assertTrue(service.reviews().isEmpty());
        assertNull(claims.get(ADMIN));
    }

    @Test
    void confirmingAnUncertainChargeRecordsThePaymentBeforeDelivering() {
        queue("espada");
        openAndStart();
        service.bid(ANA, "Ana", 400, -1);
        bank.throwOnWithdraw = true;
        endLot();
        LiveReview<String> review = service.reviews().getFirst();
        failDelivery = true;
        assertEquals(LiveAuctionService.ResolveStatus.FAILED, service.resolve(review.lot().id(), review.receipt(), true));
        // Already marked paid on disk: a restart cannot ask "was it charged?" again and deliver twice.
        assertEquals(LiveReview.Phase.DELIVERING, store.saved.reviews().getFirst().phase());
        failDelivery = false;
        assertEquals(LiveAuctionService.ResolveStatus.RESOLVED, service.resolve(review.lot().id(), review.receipt(), false));
        assertEquals(List.of("espada"), claims.get(ANA));
    }

    @Test
    void aPaymentThatCannotBeSavedDeliversNothingUntilAnAdminDecides() {
        queue("espada");
        openAndStart();
        service.bid(ANA, "Ana", 400, -1);
        store.failAfter = 1; // the "charging" record saves, the "paid" one does not
        endLot();
        store.failAfter = -1;
        assertEquals(4_600L, bank.balance(ANA));
        assertNull(claims.get(ANA));
        assertEquals(LiveReview.Phase.CHARGING, store.saved.reviews().getFirst().phase(), "the disk never moved past charging");
        assertTrue(service.view().outcome().review());
        // Memory says "paid", the disk says "charging": an admin's answer delivers only after the disk agrees.
        LiveReview<String> review = service.reviews().getFirst();
        store.fail = true;
        assertEquals(LiveAuctionService.ResolveStatus.FAILED, service.resolve(review.lot().id(), review.receipt(), false));
        assertNull(claims.get(ANA));
        store.fail = false;
        assertEquals(LiveAuctionService.ResolveStatus.RESOLVED, service.resolve(review.lot().id(), review.receipt(), false));
        assertEquals(List.of("espada"), claims.get(ANA));
    }

    @Test
    void takingBackALotAlreadyOfferedKeepsTheNumbering() {
        queue("espada", "pico", "hacha");
        long espada = service.queue().getFirst().id();
        openAndStart();
        endLot(); // espada unsold, back at the end of the queue
        clock.advance(Duration.ofSeconds(5));
        service.tick();
        assertEquals("pico", service.view().lot().item());
        assertTrue(service.removeLot(espada).isPresent());
        assertEquals(2, service.view().number());
        assertEquals(3, service.view().total(), "espada was lot 1 of 3");
        endLot();
        clock.advance(Duration.ofSeconds(5));
        service.tick();
        assertEquals("hacha", service.view().lot().item());
        assertEquals(3, service.view().number());
        assertEquals(3, service.view().total());
    }

    @Test
    void theIncrementRoundsUpAndNeverOverflows() {
        assertEquals(10, settings.increment(0));
        assertEquals(51, settings.increment(1_001));
        assertTrue(settings.increment(Long.MAX_VALUE) > 0);
    }

    private static final class FakeBank implements AuctionBank {
        private final Map<UUID, Long> balances = new HashMap<>();
        private boolean throwOnWithdraw;

        @Override
        public long balance(UUID player) {
            return balances.getOrDefault(player, 0L);
        }

        @Override
        public boolean withdraw(UUID player, long amount) {
            if (throwOnWithdraw) throw new IllegalStateException("bank timed out");
            if (balance(player) < amount) return false;
            balances.put(player, balance(player) - amount);
            return true;
        }

        @Override
        public boolean deposit(UUID player, long amount) {
            balances.put(player, balance(player) + amount);
            return true;
        }
    }

    private static final class MemoryStore implements LiveAuctionStore<String> {
        private Snapshot<String> saved = Snapshot.empty();
        private boolean fail;
        /** When non-negative: that many more saves succeed, then every save fails. */
        private int failAfter = -1;

        @Override
        public Snapshot<String> load() {
            return saved;
        }

        @Override
        public void save(Snapshot<String> snapshot) {
            if (fail) throw new IllegalStateException("disk unavailable");
            if (failAfter == 0) throw new IllegalStateException("disk full");
            if (failAfter > 0) failAfter--;
            saved = snapshot;
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
