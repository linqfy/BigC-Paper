package dev.linqfy.bigCasares.modules.missions;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Pays a player's completed, unclaimed missions one at a time, writing each receipt before its deposit.
 * A saved receipt is what stops a reward from being paid twice (double click, "Cobrar todo" after a single
 * claim, a reconnect or a late answer), so a reward is only deposited after its receipt was stored.
 */
final class RewardClaims {
    /** How a claim run ended. */
    enum Outcome {
        /** Every pending reward was paid. */
        PAID,
        /** The receipt could not be stored; that reward was not paid. */
        NOT_SAVED,
        /** The economy refused the deposit; that receipt was withdrawn. */
        REFUSED,
        /** The economy failed without saying whether it paid; the receipt stays so it is never paid twice. */
        UNCONFIRMED
    }

    /**
     * @param stored false when the file still holds a receipt that {@code state} no longer has (a refused reward whose
     *               receipt could not be withdrawn); the caller keeps {@code state} pending a save so the next one fixes it
     */
    record Result(MissionPlayerState state, double paid, int count, Outcome outcome, String failedMission, boolean stored) {}

    /**
     * Thrown by a {@link RewardGateway} when the provider answered that the deposit did not happen. It stays an
     * {@link IllegalStateException} for callers that already catch that type.
     */
    static final class Refused extends IllegalStateException {
        Refused(String message) {
            super(message);
        }
    }

    private RewardClaims() {
    }

    /**
     * @param ledger where each payment is written before its receipt and removed once the economy answers, so a payment
     *               interrupted by a stop or left unconfirmed by the economy can be reconciled by an admin
     */
    static Result claim(MissionPlayerState state, RewardGateway economy, Consumer<MissionPlayerState> save,
                        RewardLedger ledger, Instant now) {
        MissionPlayerState current = state;
        double paid = 0;
        int count = 0;
        for (MissionScope scope : MissionScope.values()) {
            for (MissionAssignment assignment : assignments(current, scope).values()) {
                MissionProgressSnapshot snapshot = assignment.snapshot();
                if (!snapshot.completed() || snapshot.claimed()) {
                    continue;
                }
                String id = assignment.definition().id();
                double reward = assignment.definition().reward();
                MissionPlayerState receipt = withClaimed(current, scope, id, true);
                RewardLedger.Entry entry = new RewardLedger.Entry(current.playerId(), scope, id,
                    assignment.definition().title(), reward, now, RewardLedger.State.STARTED, generation(current, scope));
                try {
                    ledger.record(entry);
                } catch (RuntimeException failure) {
                    return new Result(current, paid, count, Outcome.NOT_SAVED, id, true);
                }
                try {
                    save.accept(receipt);
                } catch (RuntimeException failure) {
                    ledger.settle(entry);
                    return new Result(current, paid, count, Outcome.NOT_SAVED, id, true);
                }
                try {
                    if (Double.isFinite(reward) && reward > 0) {
                        economy.deposit(current.playerId(), reward);
                    }
                } catch (Refused refused) {
                    boolean withdrawn = true;
                    try {
                        save.accept(current);
                    } catch (RuntimeException notWithdrawn) {
                        withdrawn = false;
                    }
                    // A receipt still on disk keeps its entry: if the server stops before the next save, the admin sees
                    // a claimed reward that was never paid. Once the file is fixed, the listing drops it on its own.
                    if (withdrawn) ledger.settle(entry);
                    return new Result(current, paid, count, Outcome.REFUSED, id, withdrawn);
                } catch (RuntimeException unknown) {
                    try {
                        ledger.record(entry.unconfirmed());
                    } catch (RuntimeException notMarked) {
                        // The STARTED entry stays, which an admin reconciles the same way.
                    }
                    return new Result(receipt, paid, count, Outcome.UNCONFIRMED, id, true);
                }
                ledger.settle(entry);
                current = receipt;
                paid += Double.isFinite(reward) && reward > 0 ? reward : 0;
                count++;
            }
        }
        return new Result(current, paid, count, Outcome.PAID, null, true);
    }

    /**
     * Which assignments of {@code scope} the state holds. It changes whenever they may have been drawn again: a daily or
     * weekly rotation and an admin reset make a new {@code generatedAt}, and a daily reroll a new {@code dailyRerolledAt}.
     * A daily rotation also changes it for the weekly ones it keeps, which only makes a weekly entry wait for an admin.
     */
    static String generation(MissionPlayerState state, MissionScope scope) {
        return scope == MissionScope.WEEKLY
            ? "weekly@" + state.generatedAt()
            : "daily@" + state.generatedAt() + "/" + state.dailyRerolledAt();
    }

    /**
     * True when the saved state still holds that same assignment unclaimed: its receipt was never stored, and since a
     * deposit only follows a stored receipt, nothing was paid and its ledger entry can go. A claimed mission is not, and
     * neither is one drawn again since (the same mission after a rotation, reroll or reset is another payment).
     */
    static boolean neverPaid(MissionPlayerState state, RewardLedger.Entry entry) {
        if (state == null || entry.assignment() == null || !entry.playerId().equals(state.playerId())) return false;
        MissionAssignment assignment = assignments(state, entry.scope()).get(entry.missionId());
        return assignment != null && !assignment.snapshot().claimed()
            && entry.assignment().equals(generation(state, entry.scope()));
    }

    /**
     * Lists the ledger, dropping on the way each entry the saved state proves was never paid ({@link #neverPaid}). Only
     * the saved state counts: the copy in memory may differ from the file until its next save, and the file is what a
     * restart keeps. A player whose file cannot be read keeps their entries and does not stop the listing.
     */
    static RewardLedger.Pending unsettled(RewardLedger ledger, Function<UUID, Optional<MissionPlayerState>> saved,
                                          BiConsumer<UUID, RuntimeException> unreadableFile) {
        Map<UUID, Optional<MissionPlayerState>> states = new HashMap<>();
        Set<UUID> unreadable = new LinkedHashSet<>();
        List<RewardLedger.Entry> left = new ArrayList<>();
        for (RewardLedger.Entry entry : ledger.entries()) {
            UUID player = entry.playerId();
            if (!states.containsKey(player) && !unreadable.contains(player)) {
                try {
                    states.put(player, saved.apply(player));
                } catch (RuntimeException failure) {
                    unreadable.add(player);
                    unreadableFile.accept(player, failure);
                }
            }
            MissionPlayerState state = states.getOrDefault(player, Optional.empty()).orElse(null);
            if (!neverPaid(state, entry) || !ledger.settle(entry)) left.add(entry);
        }
        return new RewardLedger.Pending(List.copyOf(left), Set.copyOf(unreadable));
    }

    /**
     * Closes the oldest pending entry of that player and mission, once an admin checked the balance. One at a time: the
     * same mission can be pending from different days, and each is a balance to check.
     */
    static RewardLedger.Settlement resolve(RewardLedger ledger, UUID playerId, String missionId) {
        List<RewardLedger.Entry> matching = ledger.entries().stream()
            .filter(entry -> entry.playerId().equals(playerId) && entry.missionId().equalsIgnoreCase(missionId))
            .sorted(Comparator.comparing(RewardLedger.Entry::since))
            .toList();
        if (matching.isEmpty()) return new RewardLedger.Settlement(RewardLedger.Resolution.NOT_FOUND, null, 0);
        RewardLedger.Entry oldest = matching.getFirst();
        RewardLedger.Resolution resolution = ledger.settle(oldest)
            ? RewardLedger.Resolution.CLOSED : RewardLedger.Resolution.NOT_SAVED;
        return new RewardLedger.Settlement(resolution, oldest, matching.size() - 1);
    }

    private static Map<String, MissionAssignment> assignments(MissionPlayerState state, MissionScope scope) {
        return scope == MissionScope.WEEKLY ? state.weeklyAssignments() : state.dailyAssignments();
    }

    private static MissionPlayerState withClaimed(MissionPlayerState state, MissionScope scope, String id, boolean claimed) {
        Map<String, MissionAssignment> source = assignments(state, scope);
        MissionAssignment assignment = source.get(id);
        MissionProgressSnapshot snapshot = assignment.snapshot();
        Map<String, MissionAssignment> updated = new LinkedHashMap<>(source);
        updated.put(id, new MissionAssignment(assignment.definition(),
            new MissionProgressSnapshot(snapshot.progress(), snapshot.completed(), claimed, snapshot.markers())));
        return scope == MissionScope.WEEKLY
            ? new MissionPlayerState(state.playerId(), state.generatedAt(), state.dailyResetsAt(), state.weeklyResetsAt(),
                state.dailyAssignments(), updated, state.dailyRerolledAt())
            : new MissionPlayerState(state.playerId(), state.generatedAt(), state.dailyResetsAt(), state.weeklyResetsAt(),
                updated, state.weeklyAssignments(), state.dailyRerolledAt());
    }
}
