package dev.linqfy.bigCasares.modules.casino;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Chips on the felt. Every bet is withdrawn into the escrow before it plays and leaves it only when the game
 * settles it. The ledger keeps stakes still in play and records payouts before sending them to the bank.
 */
public final class CasinoEscrow {

    public record Hold(UUID player, long amount) {
    }

    record Payout(String key, UUID player, long amount, boolean started) {
    }

    record Ledger(Map<String, Hold> holds, Map<UUID, Payout> payouts) {
        Ledger {
            holds = Map.copyOf(holds);
            payouts = Collections.unmodifiableMap(new LinkedHashMap<>(payouts));
        }
    }

    interface Store {
        Ledger load();

        void save(Ledger ledger);
    }

    private final CasinoBank bank;
    private final Store store;
    private final Logger logger;
    private Ledger ledger;
    private boolean storageFaulted;

    CasinoEscrow(CasinoBank bank, Store store) {
        this(bank, store, Logger.getLogger(CasinoEscrow.class.getName()));
    }

    CasinoEscrow(CasinoBank bank, Store store, Logger logger) {
        this.bank = Objects.requireNonNull(bank, "bank");
        this.store = Objects.requireNonNull(store, "store");
        this.logger = Objects.requireNonNull(logger, "logger");
        ledger = store.load();
        ledger.payouts().forEach((id, payout) -> {
            if (payout.started()) logger.warning(reconciliationMessage(id, payout));
        });
    }

    /** Withdraws {@code amount} from the player into {@code key}. False when the player cannot cover it. */
    public synchronized boolean take(String key, UUID player, long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        checkWritable();
        Hold existing = ledger.holds().get(key);
        if (existing != null && !existing.player().equals(player)) {
            throw new IllegalStateException("Escrow " + key + " belongs to another player");
        }
        long total = Math.addExact(existing == null ? 0 : existing.amount(), amount);
        if (!bank.withdraw(player, amount)) {
            return false;
        }
        adjust(key, player, total);
        return true;
    }

    public synchronized long held(String key) {
        Hold hold = ledger.holds().get(key);
        return hold == null ? 0 : hold.amount();
    }

    /** Rewrites the amount held without touching the bank, for example a poker stack after a hand. */
    public synchronized void adjust(String key, UUID player, long amount) {
        persist(updatedHolds(key, player, amount), ledger.payouts());
    }

    /** Closes {@code key} and pays {@code payout} to its owner. The difference stays with (or comes from) the house. */
    public synchronized void settle(String key, long payout) {
        Hold hold = ledger.holds().get(key);
        if (hold != null) {
            pay(key, hold.player(), 0, payout);
        }
    }

    /** Returns the held chips to their owner. */
    public synchronized long refund(String key) {
        return refund(key, held(key));
    }

    /** Returns part of a stake without closing the rest of the bet. */
    public synchronized long refund(String key, long amount) {
        Hold hold = ledger.holds().get(key);
        if (hold == null || amount <= 0) {
            return 0;
        }
        long refund = Math.min(amount, hold.amount());
        pay(key, hold.player(), hold.amount() - refund, refund);
        return refund;
    }

    public synchronized int refundPrefix(String prefix) {
        int refunded = 0;
        for (String key : ledger.holds().keySet()) {
            if (key.startsWith(prefix)) {
                refund(key);
                refunded++;
            }
        }
        return refunded;
    }

    /** Recovers refused payouts and refunds everything still in play. */
    public synchronized int refundAll() {
        retryPayouts(Integer.MAX_VALUE);
        return refundPrefix("");
    }

    public synchronized Map<String, Hold> snapshot() {
        return ledger.holds();
    }

    synchronized void retryPayouts(int maxAttempts) {
        for (UUID id : ledger.payouts().keySet()) {
            if (storageFaulted || maxAttempts == 0) return;
            Payout payout = ledger.payouts().get(id);
            if (payout != null && !payout.started()) {
                maxAttempts--;
                Payout started = new Payout(payout.key(), payout.player(), payout.amount(), true);
                persist(ledger.holds(), updatedPayouts(id, started));
                deposit(id, started);
            }
        }
    }

    private void pay(String key, UUID player, long remaining, long amount) {
        Map<String, Hold> holds = updatedHolds(key, player, remaining);
        if (amount <= 0) {
            persist(holds, ledger.payouts());
            return;
        }
        UUID id = UUID.randomUUID();
        Payout payout = new Payout(key, player, amount, true);
        try {
            persist(holds, updatedPayouts(id, payout));
        } catch (RuntimeException failure) {
            logger.log(Level.SEVERE, "[Casino] Could not record payout " + id + " for " + player + " (" + amount
                + " chips, " + key + "). Vault was not called.", failure);
            throw failure;
        }
        deposit(id, payout);
    }

    private void deposit(UUID id, Payout payout) {
        try {
            boolean paid = bank.deposit(payout.player(), payout.amount());
            Payout retry = paid ? null : new Payout(payout.key(), payout.player(), payout.amount(), false);
            persist(ledger.holds(), updatedPayouts(id, retry));
        } catch (RuntimeException failure) {
            // Vault has no transaction ID. An interrupted call must be reconciled before it can be retried.
            logger.log(Level.SEVERE, reconciliationMessage(id, payout), failure);
        }
    }

    private static String reconciliationMessage(UUID id, Payout payout) {
        return "[Casino] Verify Vault payout " + id + " for " + payout.player() + " (" + payout.amount()
            + " chips, " + payout.key() + ") before retrying it. Ledger: casino/escrow.yml.";
    }

    private Map<String, Hold> updatedHolds(String key, UUID player, long amount) {
        Map<String, Hold> holds = new LinkedHashMap<>(ledger.holds());
        if (amount > 0) holds.put(key, new Hold(player, amount));
        else holds.remove(key);
        return holds;
    }

    private Map<UUID, Payout> updatedPayouts(UUID id, Payout payout) {
        Map<UUID, Payout> payouts = new LinkedHashMap<>(ledger.payouts());
        payouts.remove(id);
        // A refused payout rejoins the back of the retry queue.
        if (payout != null) payouts.put(id, payout);
        return payouts;
    }

    private void checkWritable() {
        if (storageFaulted) {
            throw new IllegalStateException("Casino escrow is unavailable after a failed ledger write");
        }
    }

    private void persist(Map<String, Hold> holds, Map<UUID, Payout> payouts) {
        checkWritable();
        Ledger next = new Ledger(holds, payouts);
        try {
            store.save(next);
        } catch (RuntimeException failure) {
            storageFaulted = true;
            throw failure;
        }
        ledger = next;
    }
}
