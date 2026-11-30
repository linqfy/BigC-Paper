package dev.linqfy.bigCasares.modules.auctionhouse;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A bid on the lot being auctioned. */
public record LiveBid(UUID bidder, String name, long amount, Instant at) {
    public LiveBid {
        Objects.requireNonNull(bidder, "bidder");
        Objects.requireNonNull(at, "at");
        name = name == null || name.isBlank() ? bidder.toString() : name;
    }
}
