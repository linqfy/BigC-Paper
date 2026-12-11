package dev.linqfy.bigCasares.modules.casino.pawn;

import java.util.Objects;
import java.util.UUID;

/**
 * Write-ahead transaction entry for an in-flight pawn counter operation (pawn, redeem or window purchase).
 */
public record PawnTransaction(
    String id,
    UUID playerId,
    Kind kind,
    Phase phase,
    String ticketId,
    String itemData,
    String itemName,
    long appraisal,
    long amount,
    long createdAtMillis,
    long expiresAtMillis,
    String receiptId,
    String inventoryBefore,
    String inventoryAfter
) {

    public enum Kind {
        PAWN,
        REDEEM,
        BUY
    }

    public enum Phase {
        TAKING_ITEMS,
        PAYING_LOAN,
        WITHDRAWING,
        DELIVERING_ITEMS,
        RETURNING_ITEMS,
        TAKE_UNCERTAIN,
        PAYOUT_UNCERTAIN,
        PAYMENT_UNCERTAIN,
        DELIVERY_UNCERTAIN
    }

    public PawnTransaction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(ticketId, "ticketId");
        Objects.requireNonNull(itemData, "itemData");
        Objects.requireNonNull(itemName, "itemName");
        Objects.requireNonNull(receiptId, "receiptId");
    }

    public boolean needsAdminReview() {
        return phase == Phase.TAKE_UNCERTAIN
            || phase == Phase.PAYOUT_UNCERTAIN
            || phase == Phase.PAYMENT_UNCERTAIN
            || phase == Phase.DELIVERY_UNCERTAIN;
    }

    public boolean claimsCustody() {
        return phase == Phase.TAKING_ITEMS
            || phase == Phase.DELIVERING_ITEMS
            || phase == Phase.RETURNING_ITEMS
            || phase == Phase.TAKE_UNCERTAIN
            || phase == Phase.DELIVERY_UNCERTAIN;
    }

    public boolean reservesTicket(String candidateTicketId) {
        return (kind == Kind.REDEEM || kind == Kind.BUY)
            && candidateTicketId != null
            && candidateTicketId.equals(ticketId);
    }

    public PawnTransaction withPhase(Phase nextPhase) {
        return new PawnTransaction(id, playerId, kind, nextPhase, ticketId, itemData, itemName,
            appraisal, amount, createdAtMillis, expiresAtMillis, receiptId, inventoryBefore, inventoryAfter);
    }

    public PawnTransaction withInventoryAfter(Phase nextPhase, String nextInventoryAfter) {
        return new PawnTransaction(id, playerId, kind, nextPhase, ticketId, itemData, itemName,
            appraisal, amount, createdAtMillis, expiresAtMillis, receiptId, inventoryBefore, nextInventoryAfter);
    }

    public PawnTransaction withDeliveryReset(Phase nextPhase, String nextReceiptId) {
        return new PawnTransaction(id, playerId, kind, nextPhase, ticketId, itemData, itemName,
            appraisal, amount, createdAtMillis, expiresAtMillis, nextReceiptId, inventoryBefore, null);
    }
}
