package dev.linqfy.bigCasares.modules.casino.pawn;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/** Pawn tickets and the liquidation window. Item data is opaque (serialized by the shop). */
public final class PawnLedger {

    private final double loanRatio;
    private final double redeemRatio;
    private final double saleRatio;
    private final long holdMillis;
    private final Map<String, PawnTicket> tickets = new LinkedHashMap<>();
    private long sequence;

    public PawnLedger(double loanRatio, double redeemRatio, double saleRatio, long holdMillis) {
        if (loanRatio <= 0 || loanRatio >= 1 || redeemRatio < 1 || saleRatio <= 0 || holdMillis <= 0) {
            throw new IllegalArgumentException("Invalid pawn settings");
        }
        this.loanRatio = loanRatio;
        this.redeemRatio = redeemRatio;
        this.saleRatio = saleRatio;
        this.holdMillis = holdMillis;
    }

    public long offerFor(long appraisal) {
        return Math.max(1, Math.round(appraisal * loanRatio));
    }

    public long redeemPriceFor(long loan) {
        return Math.round(loan * redeemRatio);
    }

    public long holdMillis() {
        return holdMillis;
    }

    public PawnTicket pawn(UUID owner, String itemData, String itemName, long appraisal, long now) {
        return pawn(nextId(now), owner, itemData, itemName, appraisal, now);
    }

    public PawnTicket pawn(String ticketId, UUID owner, String itemData, String itemName, long appraisal, long now) {
        long loan = offerFor(appraisal);
        PawnTicket ticket = new PawnTicket(ticketId, owner, itemData, itemName, loan,
            redeemPriceFor(loan), salePrice(appraisal), now, now + holdMillis, PawnTicket.State.PAWNED);
        observeTicketId(ticketId);
        tickets.put(ticket.id(), ticket);
        return ticket;
    }

    /** Puts a seized item straight into the window. */
    public PawnTicket consign(String itemData, String itemName, long appraisal, long now) {
        PawnTicket ticket = new PawnTicket(nextId(now), null, itemData, itemName, 0, 0, salePrice(appraisal),
            now, now, PawnTicket.State.SHOWCASE);
        tickets.put(ticket.id(), ticket);
        return ticket;
    }

    /** Moves expired tickets to the window and returns them. */
    public List<PawnTicket> expire(long now) {
        return expire(now, ignored -> false);
    }

    /** Moves expired tickets to the window, skipping tickets reserved by an in-flight transaction. */
    public List<PawnTicket> expire(long now, Predicate<String> reservedIds) {
        List<PawnTicket> expired = new ArrayList<>();
        for (PawnTicket ticket : List.copyOf(tickets.values())) {
            if (ticket.state() == PawnTicket.State.PAWNED && now >= ticket.expiresAtMillis()
                && !reservedIds.test(ticket.id())) {
                PawnTicket moved = ticket.withState(PawnTicket.State.SHOWCASE);
                tickets.put(ticket.id(), moved);
                expired.add(moved);
            }
        }
        return expired;
    }

    public List<PawnTicket> pawnedBy(UUID owner) {
        return tickets.values().stream()
            .filter(ticket -> ticket.state() == PawnTicket.State.PAWNED && owner.equals(ticket.owner()))
            .toList();
    }

    public List<PawnTicket> showcase() {
        return tickets.values().stream().filter(ticket -> ticket.state() == PawnTicket.State.SHOWCASE).toList();
    }

    public Optional<PawnTicket> find(String id) {
        return Optional.ofNullable(tickets.get(id));
    }

    /** Removes a ticket the owner is redeeming. Fails once it reached the window. */
    public PawnTicket redeem(String id, UUID owner, long now) {
        PawnTicket ticket = tickets.get(id);
        if (ticket == null || ticket.state() != PawnTicket.State.PAWNED || !owner.equals(ticket.owner())) {
            throw new IllegalStateException("Esa boleta ya no está disponible");
        }
        if (now >= ticket.expiresAtMillis()) {
            throw new IllegalStateException("La boleta venció: el ítem pasó a la vitrina");
        }
        tickets.remove(id);
        return ticket;
    }

    public PawnTicket buy(String id) {
        PawnTicket ticket = tickets.get(id);
        if (ticket == null || ticket.state() != PawnTicket.State.SHOWCASE) {
            throw new IllegalStateException("Alguien ya se lo llevó");
        }
        tickets.remove(id);
        return ticket;
    }

    /** Puts a ticket back, for example when paying for it failed. */
    public void restore(PawnTicket ticket) {
        observeTicketId(ticket.id());
        tickets.put(ticket.id(), ticket);
    }

    public PawnTicket removeTicket(String id) {
        return tickets.remove(id);
    }

    public Collection<PawnTicket> all() {
        return List.copyOf(tickets.values());
    }

    public long salePrice(long appraisal) {
        return Math.max(1, Math.round(appraisal * saleRatio));
    }

    public String reserveTicketId(long now) {
        return nextId(now);
    }

    public void observeTicketId(String id) {
        if (id == null) {
            return;
        }
        int dash = id.lastIndexOf('-');
        if (dash >= 0 && dash + 1 < id.length()) {
            try {
                long parsed = Long.parseLong(id.substring(dash + 1), 36);
                if (parsed > sequence) {
                    sequence = parsed;
                }
            } catch (NumberFormatException ignored) {
                // Non-numeric ticket id from legacy/manual edits keeps sequence monotonically increasing.
            }
        }
    }

    private String nextId(long now) {
        String candidate;
        do {
            sequence++;
            candidate = Long.toString(now, 36) + "-" + Long.toString(sequence, 36);
        } while (tickets.containsKey(candidate));
        return candidate;
    }
}
