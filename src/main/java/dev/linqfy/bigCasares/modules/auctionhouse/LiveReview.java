package dev.linqfy.bigCasares.modules.auctionhouse;

import java.util.Objects;
import java.util.UUID;

/**
 * A sold lot whose outcome is uncertain and waits for an admin: {@code CHARGING} when the bank failed in a way that
 * may have taken the money, {@code DELIVERING} when the money was taken but the item may not have reached the claim box.
 */
public record LiveReview<I>(LiveLot<I> lot, UUID bidder, String bidderName, long amount, String receipt, Phase phase) {
    public enum Phase { CHARGING, DELIVERING }

    public LiveReview {
        Objects.requireNonNull(lot, "lot");
        Objects.requireNonNull(bidder, "bidder");
        Objects.requireNonNull(receipt, "receipt");
        Objects.requireNonNull(phase, "phase");
        bidderName = bidderName == null || bidderName.isBlank() ? bidder.toString() : bidderName;
    }
}
