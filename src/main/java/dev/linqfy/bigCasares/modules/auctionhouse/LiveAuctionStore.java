package dev.linqfy.bigCasares.modules.auctionhouse;

import java.util.List;

/** Keeps the live auction's lot queue and the sales under review across restarts. */
public interface LiveAuctionStore<I> {

    /**
     * {@code deposits} are lots whose item is being taken from an admin: they wait until the admin's player data shows
     * the item left (receipt found: the lot is queued) or not (the admin still has it: the lot is dropped).
     */
    record Snapshot<I>(long nextId, List<LiveLot<I>> queue, List<LiveReview<I>> reviews, List<Deposit<I>> deposits) {
        public Snapshot {
            queue = List.copyOf(queue);
            reviews = List.copyOf(reviews);
            deposits = List.copyOf(deposits);
        }

        public static <I> Snapshot<I> empty() {
            return new Snapshot<>(1, List.of(), List.of(), List.of());
        }
    }

    /** A lot being deposited, with the receipt written into the admin's player data together with the item's removal. */
    record Deposit<I>(LiveLot<I> lot, String receipt) { }

    Snapshot<I> load();

    /** Writes the whole state; throws when it could not be written, so no item or money moves on an unsaved state. */
    void save(Snapshot<I> snapshot);
}
