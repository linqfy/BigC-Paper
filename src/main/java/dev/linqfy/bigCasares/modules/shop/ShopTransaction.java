package dev.linqfy.bigCasares.modules.shop;

import java.util.Objects;
import java.util.UUID;

/**
 * Write-ahead journal entry for an in-flight shop transaction.
 */
public record ShopTransaction(
    String id,
    UUID playerId,
    Kind kind,
    Phase phase,
    String entryId,
    String itemData,
    int amount,
    double moneyAmount,
    String receiptId,
    String inventoryBefore,
    String inventoryAfter
) {

    public enum Kind {
        BUY,
        SELL
    }

    public enum Phase {
        WITHDRAWING,
        DELIVERING_ITEMS,
        TAKING_ITEMS,
        PAYING_SELLER,
        RETURNING_ITEMS,
        PAYMENT_UNCERTAIN,
        DELIVERY_UNCERTAIN,
        TAKE_UNCERTAIN,
        PAYOUT_UNCERTAIN
    }

    public ShopTransaction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(entryId, "entryId");
        Objects.requireNonNull(itemData, "itemData");
        Objects.requireNonNull(receiptId, "receiptId");
    }

    public boolean needsAdminReview() {
        return phase == Phase.PAYMENT_UNCERTAIN
            || phase == Phase.DELIVERY_UNCERTAIN
            || phase == Phase.TAKE_UNCERTAIN
            || phase == Phase.PAYOUT_UNCERTAIN;
    }

    public boolean claimsCustody() {
        return phase == Phase.DELIVERING_ITEMS
            || phase == Phase.TAKING_ITEMS
            || phase == Phase.RETURNING_ITEMS
            || phase == Phase.DELIVERY_UNCERTAIN
            || phase == Phase.TAKE_UNCERTAIN;
    }

    public ShopTransaction withPhase(Phase nextPhase) {
        return new ShopTransaction(id, playerId, kind, nextPhase, entryId, itemData,
            amount, moneyAmount, receiptId, inventoryBefore, inventoryAfter);
    }

    public ShopTransaction withItemAndInventoryAfter(Phase nextPhase, String nextItemData, String nextInventoryAfter) {
        return new ShopTransaction(id, playerId, kind, nextPhase, entryId, nextItemData,
            amount, moneyAmount, receiptId, inventoryBefore, nextInventoryAfter);
    }

    public ShopTransaction withInventoryAfter(Phase nextPhase, String nextInventoryAfter) {
        return new ShopTransaction(id, playerId, kind, nextPhase, entryId, itemData,
            amount, moneyAmount, receiptId, inventoryBefore, nextInventoryAfter);
    }

    public ShopTransaction withDeliveryReset(Phase nextPhase, String nextReceiptId) {
        return new ShopTransaction(id, playerId, kind, nextPhase, entryId, itemData,
            amount, moneyAmount, nextReceiptId, inventoryBefore, null);
    }
}
