package dev.linqfy.bigCasares.modules.auctionhouse;

import java.util.Objects;
import java.util.UUID;

/** One item an admin put up for the live auction, with its opening price. */
public record LiveLot<I>(long id, I item, long base, UUID addedBy, String addedByName) {
    public LiveLot {
        Objects.requireNonNull(item, "item");
        Objects.requireNonNull(addedBy, "addedBy");
        addedByName = addedByName == null || addedByName.isBlank() ? addedBy.toString() : addedByName;
        if (base <= 0) throw new IllegalArgumentException("base must be positive");
    }
}
