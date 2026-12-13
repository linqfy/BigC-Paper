package dev.linqfy.bigCasares.modules.missions;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The mission rewards whose deposit started and was never confirmed. {@link RewardClaims} writes an entry before the
 * receipt and removes it once the economy answers, so an entry that stays means the server stopped between the receipt
 * and Vault, or the economy failed without saying whether it paid. The receipt keeps that reward from being paid twice;
 * the entry is what tells an admin which balance to check ({@code /misiones admin pagos}).
 */
public interface RewardLedger {
    enum State {
        /** Written before the receipt. Still there after a restart: the server stopped before the economy answered. */
        STARTED,
        /** The economy failed without saying whether it paid. */
        UNCONFIRMED
    }

    /**
     * @param assignment which assignment of that mission was being paid ({@link RewardClaims#generation}): the same
     *                   mission can come back after a rotation or a reroll, and that is a different payment. {@code null}
     *                   when unknown, which keeps the entry until an admin closes it.
     */
    record Entry(UUID playerId, MissionScope scope, String missionId, String title, double reward, Instant since,
                 State state, String assignment) {
        public Entry unconfirmed() {
            return new Entry(playerId, scope, missionId, title, reward, since, State.UNCONFIRMED, assignment);
        }
    }

    /**
     * The entries an admin still has to reconcile, and the players whose saved missions could not be read.
     *
     * @param unreadable players whose file could not be read: their entries are kept and shown, never dropped
     */
    record Pending(List<Entry> entries, Set<UUID> unreadable) {}

    /** How closing an entry from {@code /misiones admin pagos resolver} went. */
    enum Resolution {
        /** Closed and saved. */
        CLOSED,
        /** No entry for that player and mission. */
        NOT_FOUND,
        /** Closing it could not be saved: it is still pending. */
        NOT_SAVED
    }

    /** @param others entries of the same player and mission still pending besides this one (other days or rerolls) */
    record Settlement(Resolution resolution, Entry entry, int others) {}

    /** Stores the entry, replacing the one for the same payment. Throws when it could not be stored. */
    void record(Entry entry);

    /**
     * Removes the entry for that payment. Never throws: an entry that could not be removed stays for an admin, and is
     * logged.
     *
     * @return false only when the entry is still there because removing it could not be stored
     */
    boolean settle(Entry entry);

    List<Entry> entries();
}
