package dev.linqfy.bigCasares.modules.auctionhouse;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The live auction behind {@code /subastas}: an admin opens an event, the queued lots come up one at a time and
 * players outbid each other until the clock runs out. Only the lot on the block is ever shown; the next one stays
 * hidden until the current one is decided. The winner is charged when the lot closes; if the money is not there the
 * lot goes to the next bidder, and a lot nobody pays for goes back to the end of the queue for the next event.
 * Admin lots: the money of a sale goes to no player. Runs on the server thread.
 */
public final class LiveAuctionService<I> {

    public enum State { IDLE, COUNTDOWN, BIDDING, PAUSE }

    public enum BidStatus { OK, NOT_BIDDING, BLOCKED, ALREADY_WINNING, STALE, TOO_LOW, TOO_HIGH }

    /** {@code minimum} is the least bid accepted right now (useful after {@code TOO_LOW} or {@code STALE}). */
    public record BidResult(BidStatus status, long minimum) { }

    public enum OpenStatus { OPENED, ALREADY_OPEN, EMPTY_QUEUE }

    public enum ResolveStatus { RESOLVED, NOT_FOUND, FAILED }

    /** Puts a won (or removed) item in a player's claim box; throws when it could not be stored. */
    @FunctionalInterface
    public interface Delivery<I> {
        void deliver(UUID player, I item);
    }

    public enum EventKind { OPENED, LOT_STARTED, BID, EXTENDED, SOLD, UNSOLD, NON_PAYER, REVIEW, ENDED, CLOSED, STORAGE_ERROR }

    /** Something players should hear about; {@code lot} is only ever the lot on the block (or just decided). */
    public record Event<I>(EventKind kind, LiveLot<I> lot, String name, long amount, int number, int total) { }

    /** How the last lot ended, shown during the pause before the next one. */
    public record Outcome<I>(LiveLot<I> lot, boolean sold, boolean review, String winnerName, long amount) { }

    /**
     * What a player may see: the state, the lot on the block (none before the first or between events), its number
     * and the event's total, the newest bids, the leader, the least next bid and when the current phase ends.
     */
    public record View<I>(State state, LiveLot<I> lot, int number, int total, List<LiveBid> recent, int bidCount,
                          LiveBid leader, long minimum, Instant endsAt, Outcome<I> outcome) { }

    private final LiveAuctionSettings settings;
    private final AuctionBank bank;
    private final LiveAuctionStore<I> store;
    private final Delivery<I> delivery;
    private final Clock clock;
    private final Logger logger;
    private Consumer<Event<I>> listener = event -> { };

    private long nextId;
    private final List<LiveLot<I>> queue = new ArrayList<>();
    private final List<LiveReview<I>> reviews = new ArrayList<>();
    private final List<LiveAuctionStore.Deposit<I>> deposits = new ArrayList<>();

    private State state = State.IDLE;
    private final List<Long> eventLots = new ArrayList<>();
    private final Set<Long> offered = new HashSet<>();
    private final Set<UUID> blocked = new HashSet<>();
    private final List<LiveBid> bids = new ArrayList<>();
    private LiveLot<I> current;
    private int number;
    private Instant endsAt = Instant.EPOCH;
    private Outcome<I> outcome;

    public LiveAuctionService(LiveAuctionSettings settings, AuctionBank bank, LiveAuctionStore<I> store,
                              Delivery<I> delivery, Clock clock, Logger logger) {
        this.settings = settings;
        this.bank = bank;
        this.store = store;
        this.delivery = delivery;
        this.clock = clock;
        this.logger = logger;
        LiveAuctionStore.Snapshot<I> snapshot = store.load();
        reviews.addAll(snapshot.reviews());
        deposits.addAll(snapshot.deposits());
        // A lot that reached the review list is out of the queue, even if the write that removed it never landed.
        Set<Long> reviewed = new HashSet<>();
        snapshot.reviews().forEach(review -> reviewed.add(review.lot().id()));
        snapshot.queue().stream().filter(lot -> !reviewed.contains(lot.id())).forEach(queue::add);
        long highest = 0;
        for (LiveLot<I> lot : queue) highest = Math.max(highest, lot.id());
        for (LiveReview<I> review : reviews) highest = Math.max(highest, review.lot().id());
        for (LiveAuctionStore.Deposit<I> deposit : deposits) highest = Math.max(highest, deposit.lot().id());
        nextId = Math.max(snapshot.nextId(), highest + 1);
    }

    public LiveAuctionSettings settings() {
        return settings;
    }

    public void listener(Consumer<Event<I>> listener) {
        this.listener = listener == null ? event -> { } : listener;
    }

    public State state() {
        return state;
    }

    /** Every queued lot, in order: for admins only, players never see what comes next. */
    public List<LiveLot<I>> queue() {
        return List.copyOf(queue);
    }

    public List<LiveReview<I>> reviews() {
        return List.copyOf(reviews);
    }

    /** Lots whose deposit from an admin's hand is not confirmed yet. */
    public List<LiveAuctionStore.Deposit<I>> deposits() {
        return List.copyOf(deposits);
    }

    public boolean isBlocked(UUID player) {
        return blocked.contains(player);
    }

    // ---------------------------------------------------------------- admin

    /** Queues an admin's item; it is saved before the caller takes it from the admin. */
    public LiveLot<I> addLot(UUID admin, String adminName, I item, long base) {
        if (base > settings.maxBid()) throw new IllegalArgumentException("base above max-bid");
        LiveLot<I> lot = new LiveLot<>(nextId, item, base, admin, adminName);
        queue.add(lot);
        nextId++;
        try {
            store.save(snapshot());
        } catch (RuntimeException failure) {
            queue.remove(lot);
            nextId--;
            throw failure;
        }
        return lot;
    }

    /**
     * First step of taking a lot from an admin's hand: the lot is saved as a deposit (not offered) before the item
     * leaves the hand. The caller then removes the item, writes the receipt into the admin's player data and calls
     * {@link #confirmDeposit}; after a crash, {@link #recoverDeposit} decides from that player data.
     */
    public LiveAuctionStore.Deposit<I> prepareDeposit(UUID admin, String adminName, I item, long base) {
        if (base > settings.maxBid()) throw new IllegalArgumentException("base above max-bid");
        LiveAuctionStore.Deposit<I> deposit = new LiveAuctionStore.Deposit<>(
            new LiveLot<>(nextId, item, base, admin, adminName), UUID.randomUUID().toString());
        deposits.add(deposit);
        nextId++;
        try {
            store.save(snapshot());
        } catch (RuntimeException failure) {
            deposits.remove(deposit);
            nextId--;
            throw failure;
        }
        return deposit;
    }

    /** The item left the admin with the receipt saved: the lot joins the queue. */
    public boolean confirmDeposit(long id) {
        LiveAuctionStore.Deposit<I> deposit = deposit(id);
        if (deposit == null) return false;
        deposits.remove(deposit);
        queue.add(deposit.lot());
        saveQuietly();
        return true;
    }

    /**
     * After a crash or a failed receipt write: {@code left} tells whether the admin's player data holds the receipt,
     * which was saved together with the item's removal. With it the lot is queued; without it the admin still has the
     * item and the lot is dropped.
     */
    public void recoverDeposit(long id, boolean left) {
        LiveAuctionStore.Deposit<I> deposit = deposit(id);
        if (deposit == null) return;
        if (left) {
            confirmDeposit(id);
            return;
        }
        deposits.remove(deposit);
        saveQuietly();
    }

    private LiveAuctionStore.Deposit<I> deposit(long id) {
        for (LiveAuctionStore.Deposit<I> deposit : deposits) if (deposit.lot().id() == id) return deposit;
        return null;
    }

    /**
     * Takes a waiting lot out of the queue and gives the item back to the admin who queued it. The hand-over is saved
     * as a delivery under review first, so a crash before the item reaches the claim box leaves a record for an admin.
     */
    public Optional<LiveLot<I>> removeLot(long id) {
        if (current != null && current.id() == id && state != State.IDLE) return Optional.empty();
        int index = indexOf(id);
        if (index < 0) return Optional.empty();
        LiveLot<I> lot = queue.remove(index);
        LiveReview<I> returning = new LiveReview<>(lot, lot.addedBy(), lot.addedByName(), 0,
            UUID.randomUUID().toString(), LiveReview.Phase.DELIVERING);
        reviews.add(returning);
        try {
            store.save(snapshot());
        } catch (RuntimeException failure) {
            reviews.remove(returning);
            queue.add(index, lot);
            throw failure;
        }
        // A lot already offered in this event keeps counting for its numbering ("Lote 3 de 6").
        if (!offered.contains(lot.id())) eventLots.remove(lot.id());
        try {
            delivery.deliver(lot.addedBy(), lot.item());
        } catch (RuntimeException failure) {
            log("Lot " + lot.id() + " was taken out of the queue but not delivered (receipt " + returning.receipt() + ")", failure);
            emit(EventKind.REVIEW, null, lot.addedByName(), 0);
            return Optional.of(lot);
        }
        reviews.remove(returning);
        saveQuietly();
        return Optional.of(lot);
    }

    public OpenStatus open() {
        if (state != State.IDLE) return OpenStatus.ALREADY_OPEN;
        if (queue.isEmpty()) return OpenStatus.EMPTY_QUEUE;
        eventLots.clear();
        queue.forEach(lot -> eventLots.add(lot.id()));
        offered.clear();
        blocked.clear();
        bids.clear();
        current = null;
        outcome = null;
        number = 0;
        state = State.COUNTDOWN;
        endsAt = clock.instant().plus(settings.countdown());
        emit(EventKind.OPENED, null, null, settings.countdown().toSeconds());
        tick();
        return OpenStatus.OPENED;
    }

    /** Ends the event now; a lot on the block goes back to the front of the queue and its bids are dropped. */
    public boolean close() {
        if (state == State.IDLE) return false;
        putBackCurrent();
        end(EventKind.CLOSED);
        return true;
    }

    /** The plugin stops: like {@link #close()}, without telling anyone. */
    public void shutdown() {
        if (state == State.IDLE) return;
        putBackCurrent();
        reset();
    }

    private void putBackCurrent() {
        if (state == State.BIDDING && current != null && queue.remove(current)) {
            queue.addFirst(current);
            saveQuietly();
        }
    }

    /**
     * An admin decides a sale under review after checking the bank: for {@code CHARGING}, {@code yes} means the money
     * was taken (the item is delivered) and {@code no} that it was not (the lot goes back to the queue); for
     * {@code DELIVERING}, {@code yes} means the item reached the claim box and {@code no} that it must be delivered.
     */
    public ResolveStatus resolve(long lotId, String receipt, boolean yes) {
        LiveReview<I> review = reviews.stream()
            .filter(candidate -> candidate.lot().id() == lotId && candidate.receipt().equals(receipt))
            .findFirst().orElse(null);
        if (review == null) return ResolveStatus.NOT_FOUND;
        boolean deliver = review.phase() == LiveReview.Phase.CHARGING ? yes : !yes;
        boolean requeue = review.phase() == LiveReview.Phase.CHARGING && !yes;
        if (deliver) {
            // Before any delivery the disk must say "delivering" for this sale (memory may be ahead of a failed write):
            // a crash during the delivery then can never lead to a second one.
            LiveReview<I> before = review;
            LiveReview<I> delivering = review.phase() == LiveReview.Phase.DELIVERING ? review : new LiveReview<>(review.lot(),
                review.bidder(), review.bidderName(), review.amount(), review.receipt(), LiveReview.Phase.DELIVERING);
            reviews.set(reviews.indexOf(review), delivering);
            try {
                store.save(snapshot());
            } catch (RuntimeException failure) {
                reviews.set(reviews.indexOf(delivering), before);
                log("Could not record the delivery of reviewed lot " + lotId, failure);
                return ResolveStatus.FAILED;
            }
            review = delivering;
        }
        try {
            if (deliver) delivery.deliver(review.bidder(), review.lot().item());
        } catch (RuntimeException failure) {
            log("Could not deliver reviewed lot " + lotId, failure);
            return ResolveStatus.FAILED;
        }
        reviews.remove(review);
        if (requeue) queue.add(review.lot());
        saveQuietly();
        return ResolveStatus.RESOLVED;
    }

    // ---------------------------------------------------------------- players

    /**
     * A bid of {@code amount}. {@code seen} is the leading amount the player saw when choosing it (0 without bids), so
     * a button drawn before someone else bid does not raise more than meant; {@code -1} skips that check (a typed
     * amount). The balance is not checked here: the winner pays when the lot closes.
     */
    public BidResult bid(UUID bidder, String name, long amount, long seen) {
        return bid(bidder, name, amount, seen, -1);
    }

    /**
     * As {@link #bid(UUID, String, long, long)}, for the lot {@code lotId} the player was looking at: a button or a
     * dialog drawn for one lot never bids on the next ({@code -1}: whatever lot is on the block, a typed command).
     */
    public BidResult bid(UUID bidder, String name, long amount, long seen, long lotId) {
        Instant now = clock.instant();
        if (state != State.BIDDING || !now.isBefore(endsAt)) return new BidResult(BidStatus.NOT_BIDDING, 0);
        if (lotId >= 0 && current.id() != lotId) return new BidResult(BidStatus.STALE, minimum());
        long minimum = minimum();
        if (blocked.contains(bidder)) return new BidResult(BidStatus.BLOCKED, minimum);
        LiveBid leader = leader();
        if (leader != null && leader.bidder().equals(bidder)) return new BidResult(BidStatus.ALREADY_WINNING, minimum);
        if (seen >= 0 && seen != (leader == null ? 0 : leader.amount())) return new BidResult(BidStatus.STALE, minimum);
        if (amount > settings.maxBid()) return new BidResult(BidStatus.TOO_HIGH, minimum);
        if (amount < minimum) return new BidResult(BidStatus.TOO_LOW, minimum);
        LiveBid placed = new LiveBid(bidder, name, amount, now);
        bids.add(placed);
        boolean extended = Duration.between(now, endsAt).compareTo(settings.extendTo()) < 0;
        if (extended) endsAt = now.plus(settings.extendTo());
        emit(EventKind.BID, current, placed.name(), amount);
        if (extended) emit(EventKind.EXTENDED, current, placed.name(), settings.extendTo().toSeconds());
        return new BidResult(BidStatus.OK, minimum());
    }

    /** The player's best bid on the lot on the block, 0 without one. */
    public long bestOf(UUID player) {
        long best = 0;
        if (state != State.BIDDING) return best;
        for (LiveBid bid : bids) if (bid.bidder().equals(player)) best = Math.max(best, bid.amount());
        return best;
    }

    /** {@code steps} accepted bids above the minimum: the amount of a "+N" button. */
    public long minimumAfter(int steps) {
        long amount = minimum();
        for (int i = 0; i < steps && amount < Long.MAX_VALUE; i++) {
            long increment = settings.increment(amount);
            amount = amount > Long.MAX_VALUE - increment ? Long.MAX_VALUE : amount + increment;
        }
        return amount;
    }

    /** The least bid accepted now: the opening price, or the leader plus the increment. */
    public long minimum() {
        if (current == null) return 0;
        LiveBid leader = leader();
        if (leader == null) return current.base();
        long increment = settings.increment(leader.amount());
        return leader.amount() > Long.MAX_VALUE - increment ? Long.MAX_VALUE : leader.amount() + increment;
    }

    public View<I> view() {
        LiveBid leader = leader();
        List<LiveBid> recent = new ArrayList<>(bids);
        java.util.Collections.reverse(recent);
        LiveLot<I> shown = state == State.BIDDING ? current : state == State.PAUSE && outcome != null ? outcome.lot() : null;
        return new View<>(state, shown, number, eventLots.size(), List.copyOf(recent.subList(0, Math.min(4, recent.size()))),
            bids.size(), state == State.BIDDING ? leader : null, state == State.BIDDING ? minimum() : 0, endsAt,
            state == State.PAUSE ? outcome : null);
    }

    // ---------------------------------------------------------------- clock

    /** Moves the event along; call it every second. */
    public void tick() {
        for (int step = 0; step < 4; step++) {
            Instant now = clock.instant();
            if (state == State.IDLE || now.isBefore(endsAt)) return;
            switch (state) {
                case COUNTDOWN, PAUSE -> startNext(now);
                case BIDDING -> closeLot(now);
                default -> { return; }
            }
        }
    }

    private void startNext(Instant now) {
        LiveLot<I> next = queue.stream().filter(lot -> eventLots.contains(lot.id()) && !offered.contains(lot.id()))
            .findFirst().orElse(null);
        if (next == null) {
            end(EventKind.ENDED);
            return;
        }
        current = next;
        offered.add(next.id());
        number++;
        bids.clear();
        outcome = null;
        endsAt = now.plus(settings.lotDuration());
        state = State.BIDDING;
        emit(EventKind.LOT_STARTED, next, next.addedByName(), next.base());
    }

    /** Charges the best bidder who can pay; the item goes to their claim box. Nobody pays: back to the queue's end. */
    private void closeLot(Instant now) {
        LiveLot<I> lot = current;
        Map<UUID, LiveBid> best = new LinkedHashMap<>();
        for (LiveBid bid : bids) best.merge(bid.bidder(), bid, (a, b) -> b.amount() > a.amount() ? b : a);
        List<LiveBid> candidates = best.values().stream()
            .sorted(Comparator.comparingLong(LiveBid::amount).reversed().thenComparing(LiveBid::at)).toList();
        for (LiveBid candidate : candidates) {
            LiveReview<I> charging = new LiveReview<>(lot, candidate.bidder(), candidate.name(), candidate.amount(),
                UUID.randomUUID().toString(), LiveReview.Phase.CHARGING);
            reviews.add(charging);
            try {
                store.save(snapshot());
            } catch (RuntimeException failure) {
                // Nothing was charged: the lot stays where it is, offered in this event, and comes back next time.
                reviews.remove(charging);
                log("Could not record the charge of lot " + lot.id() + "; nobody was charged", failure);
                emit(EventKind.STORAGE_ERROR, lot, null, 0);
                pause(now, new Outcome<>(lot, false, false, null, 0));
                return;
            }
            boolean paid;
            try {
                paid = bank.withdraw(candidate.bidder(), candidate.amount());
            } catch (RuntimeException failure) {
                // The bank may have taken the money before failing: an admin checks, nothing is retried.
                queue.remove(lot);
                saveQuietly();
                log("Charge of lot " + lot.id() + " to " + candidate.bidder() + " is uncertain (receipt "
                    + charging.receipt() + ")", failure);
                emit(EventKind.REVIEW, lot, candidate.name(), candidate.amount());
                pause(now, new Outcome<>(lot, false, true, candidate.name(), candidate.amount()));
                return;
            }
            if (!paid) {
                reviews.remove(charging);
                saveQuietly();
                if (settings.blockNonPayers()) blocked.add(candidate.bidder());
                emit(EventKind.NON_PAYER, lot, candidate.name(), candidate.amount());
                continue;
            }
            LiveReview<I> delivering = new LiveReview<>(lot, candidate.bidder(), candidate.name(), candidate.amount(),
                charging.receipt(), LiveReview.Phase.DELIVERING);
            reviews.set(reviews.indexOf(charging), delivering);
            queue.remove(lot);
            try {
                store.save(snapshot());
            } catch (RuntimeException failure) {
                // Paid, but the disk still says "charging": deliver nothing now; an admin decides, once.
                log("Lot " + lot.id() + " was paid by " + candidate.bidder() + " but the payment could not be saved (receipt "
                    + delivering.receipt() + ")", failure);
                emit(EventKind.REVIEW, lot, candidate.name(), candidate.amount());
                pause(now, new Outcome<>(lot, true, true, candidate.name(), candidate.amount()));
                return;
            }
            boolean review = false;
            try {
                delivery.deliver(candidate.bidder(), lot.item());
                reviews.remove(delivering);
                saveQuietly();
            } catch (RuntimeException failure) {
                review = true;
                log("Lot " + lot.id() + " was paid by " + candidate.bidder() + " but not delivered (receipt "
                    + delivering.receipt() + ")", failure);
                emit(EventKind.REVIEW, lot, candidate.name(), candidate.amount());
            }
            emit(EventKind.SOLD, lot, candidate.name(), candidate.amount());
            pause(now, new Outcome<>(lot, true, review, candidate.name(), candidate.amount()));
            return;
        }
        if (queue.remove(lot)) {
            queue.add(lot);
            saveQuietly();
        }
        emit(EventKind.UNSOLD, lot, null, 0);
        pause(now, new Outcome<>(lot, false, false, null, 0));
    }

    private void pause(Instant now, Outcome<I> decided) {
        outcome = decided;
        bids.clear();
        current = null;
        state = State.PAUSE;
        endsAt = now.plus(settings.pause());
    }

    private void end(EventKind kind) {
        int total = eventLots.size();
        reset();
        emit(kind, null, null, 0, 0, total);
    }

    private void reset() {
        state = State.IDLE;
        current = null;
        outcome = null;
        bids.clear();
        eventLots.clear();
        offered.clear();
        blocked.clear();
        number = 0;
        endsAt = Instant.EPOCH;
    }

    // ---------------------------------------------------------------- helpers

    private LiveBid leader() {
        LiveBid leader = null;
        for (LiveBid bid : bids) if (leader == null || bid.amount() > leader.amount()) leader = bid;
        return leader;
    }

    private int indexOf(long id) {
        for (int i = 0; i < queue.size(); i++) if (queue.get(i).id() == id) return i;
        return -1;
    }

    private LiveAuctionStore.Snapshot<I> snapshot() {
        return new LiveAuctionStore.Snapshot<>(nextId, queue, reviews, deposits);
    }

    private void saveQuietly() {
        try {
            store.save(snapshot());
        } catch (RuntimeException failure) {
            log("Could not save the live auction state", failure);
            emit(EventKind.STORAGE_ERROR, null, null, 0);
        }
    }

    private void emit(EventKind kind, LiveLot<I> lot, String name, long amount) {
        emit(kind, lot, name, amount, number, eventLots.size());
    }

    private void emit(EventKind kind, LiveLot<I> lot, String name, long amount, int lotNumber, int total) {
        try {
            listener.accept(new Event<>(kind, lot, name, amount, lotNumber, total));
        } catch (RuntimeException failure) {
            log("Live auction listener failed on " + kind, failure);
        }
    }

    private void log(String message, Throwable failure) {
        if (logger != null) logger.log(Level.SEVERE, "[Subastas] " + message, failure);
    }
}
