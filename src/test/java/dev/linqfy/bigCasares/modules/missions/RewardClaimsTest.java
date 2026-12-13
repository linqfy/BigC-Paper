package dev.linqfy.bigCasares.modules.missions;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RewardClaimsTest {
    private static final UUID PLAYER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");
    private final MemoryLedger ledger = new MemoryLedger();

    @Test
    void eachPaymentIsInTheLedgerFromBeforeItsReceiptUntilTheEconomyAnswers() {
        Wallet wallet = new Wallet();
        wallet.ledger = ledger;
        var state = state(Map.of("a", done("a", 120, false)), Map.of());
        var result = claim(state, wallet, saved -> assertEquals(1, ledger.entries().size(),
            "the entry is written before the receipt"));
        assertEquals(RewardClaims.Outcome.PAID, result.outcome());
        assertEquals(1, wallet.ledgerSizeAtDeposit, "the entry is there while Vault is called");
        assertTrue(ledger.entries().isEmpty(), "a confirmed payment leaves nothing to reconcile");
    }

    /** The review case: the server stops after the receipt and before Vault answers. */
    @Test
    void aStopBetweenTheReceiptAndTheDepositLeavesAnEntryAnAdminCanReconcile() {
        Wallet wallet = new Wallet();
        wallet.stop = true;
        List<MissionPlayerState> disk = new ArrayList<>();
        var state = state(Map.of("a", done("a", 120, false)), Map.of());
        assertThrows(ServerStopped.class, () -> claim(state, wallet, disk::add));

        RewardLedger.Entry entry = ledger.entries().getFirst();
        assertEquals(RewardLedger.State.STARTED, entry.state());
        assertEquals("a", entry.missionId());
        assertEquals(120.0, entry.reward(), 1e-9);
        assertEquals(NOW, entry.since());
        // The stored receipt claims it, so it is never paid twice, and the listing keeps it for the admin.
        assertTrue(disk.getLast().dailyAssignments().get("a").snapshot().claimed());
        assertFalse(RewardClaims.neverPaid(disk.getLast(), entry));
        assertEquals(List.of(entry), RewardClaims.unsettled(ledger, id -> Optional.of(disk.getLast()), (id, e) -> {})
            .entries());
    }

    @Test
    void anUnconfirmedDepositIsMarkedSoTheAdminKnowsWhy() {
        Wallet wallet = new Wallet();
        wallet.error = true;
        var result = claim(state(Map.of("a", done("a", 120, false)), Map.of()), wallet, s -> {});
        assertEquals(RewardClaims.Outcome.UNCONFIRMED, result.outcome());
        assertEquals(RewardLedger.State.UNCONFIRMED, ledger.entries().getFirst().state());
    }

    @Test
    void aClaimThatPaidNothingLeavesNothingToReconcile() {
        Wallet wallet = new Wallet();
        claim(state(Map.of("a", done("a", 120, false)), Map.of()), wallet, s -> { throw new IllegalStateException("disk"); });
        assertTrue(ledger.entries().isEmpty(), "unsaved receipt");
        wallet.refuse = true;
        claim(state(Map.of("a", done("a", 120, false)), Map.of()), wallet, s -> {});
        assertTrue(ledger.entries().isEmpty(), "refused and withdrawn");
    }

    @Test
    void withoutALedgerEntryNothingIsSavedOrPaid() {
        Wallet wallet = new Wallet();
        ledger.broken = true;
        List<MissionPlayerState> saved = new ArrayList<>();
        var result = claim(state(Map.of("a", done("a", 120, false)), Map.of()), wallet, saved::add);
        assertEquals(RewardClaims.Outcome.NOT_SAVED, result.outcome());
        assertTrue(saved.isEmpty());
        assertEquals(0.0, wallet.balance, 1e-9);
    }

    @Test
    void anEntryIsOnlyDroppedWhenTheSameAssignmentIsStillUnclaimed() {
        var unclaimed = state(Map.of("a", done("a", 120, false)), Map.of());
        var entry = entry(unclaimed, MissionScope.DAILY, "a", NOW);
        assertTrue(RewardClaims.neverPaid(unclaimed, entry), "no receipt, so no deposit");
        var claimed = state(Map.of("a", done("a", 120, true)), Map.of());
        assertFalse(RewardClaims.neverPaid(claimed, entry), "claimed: maybe paid");
        assertFalse(RewardClaims.neverPaid(unclaimed, entry(unclaimed, MissionScope.DAILY, "gone", NOW)),
            "replaced by a reset: unknown");
        assertFalse(RewardClaims.neverPaid(unclaimed, entry(unclaimed, MissionScope.WEEKLY, "a", NOW)), "another tab");
        assertFalse(RewardClaims.neverPaid(null, entry), "no state on record");
        var unknownAssignment = new RewardLedger.Entry(PLAYER, MissionScope.DAILY, "a", "a", 120, NOW,
            RewardLedger.State.STARTED, null);
        assertFalse(RewardClaims.neverPaid(unclaimed, unknownAssignment), "an entry without its assignment waits");
    }

    /**
     * Codex's case: a payment is left unknown, and the same mission comes back the next day (or after a reroll or an
     * admin reset) unclaimed. That is another assignment: the old entry is neither dropped by the listing nor replaced
     * when the new one is claimed.
     */
    @Test
    void theSameMissionDrawnAgainNeitherDropsNorOverwritesTheUnreconciledPayment() {
        Wallet wallet = new Wallet();
        wallet.error = true;
        Instant monday = Instant.parse("2026-12-07T00:00:00Z");
        var first = stateAt(monday, null, Map.of("a", done("a", 120, false)));
        assertEquals(RewardClaims.Outcome.UNCONFIRMED, claim(first, wallet, s -> {}).outcome());
        RewardLedger.Entry unknown = ledger.entries().getFirst();

        Instant tuesday = monday.plusSeconds(86_400);
        var nextDay = stateAt(tuesday, null, Map.of("a", done("a", 120, false)));
        var rerolled = stateAt(monday, monday.plusSeconds(600), Map.of("a", done("a", 120, false)));
        for (MissionPlayerState drawnAgain : List.of(nextDay, rerolled)) {
            assertEquals(List.of(unknown), RewardClaims.unsettled(ledger, id -> Optional.of(drawnAgain), (id, e) -> {})
                .entries(), "the new assignment proves nothing about the old payment");
        }

        // The new one is claimed and also left unknown: both are there, each a balance to check.
        claim(nextDay, wallet, s -> {});
        assertEquals(2, ledger.entries().size());
        assertTrue(ledger.entries().contains(unknown));
    }

    /**
     * Codex's case: a refused deposit whose receipt could not be withdrawn. The copy in memory says unclaimed, the file
     * still says claimed; the listing goes by the file, so the alert stays until a save fixes it.
     */
    @Test
    void theListingTrustsTheSavedFileNotTheCopyInMemory() {
        Wallet wallet = new Wallet();
        wallet.refuse = true;
        List<MissionPlayerState> disk = new ArrayList<>();
        var state = state(Map.of("a", done("a", 120, false)), Map.of());
        var result = claim(state, wallet, saved -> {
            if (!disk.isEmpty()) throw new IllegalStateException("disk full");
            disk.add(saved);
        });
        assertFalse(result.stored());
        assertFalse(result.state().dailyAssignments().get("a").snapshot().claimed(), "memory: unclaimed");
        assertEquals(1, RewardClaims.unsettled(ledger, id -> Optional.of(disk.getLast()), (id, e) -> {}).entries().size(),
            "the file still claims it: kept");
        assertEquals(1, ledger.entries().size());

        // Once the corrected state is saved, the same listing drops it: that reward was never paid.
        assertTrue(RewardClaims.unsettled(ledger, id -> Optional.of(result.state()), (id, e) -> {}).entries().isEmpty());
        assertTrue(ledger.entries().isEmpty());
    }

    /** Codex's case: one player's file cannot be read. Their entries stay and are marked; the others are still listed. */
    @Test
    void aPlayerWhoseFileCannotBeReadKeepsTheirEntriesAndDoesNotStopTheListing() {
        UUID broken = UUID.randomUUID();
        var claimed = state(Map.of("a", done("a", 120, true)), Map.of());
        ledger.record(new RewardLedger.Entry(broken, MissionScope.DAILY, "x", "x", 5, NOW, RewardLedger.State.STARTED,
            "daily@whatever"));
        ledger.record(new RewardLedger.Entry(broken, MissionScope.WEEKLY, "y", "y", 5, NOW, RewardLedger.State.STARTED,
            "weekly@whatever"));
        ledger.record(entry(claimed, MissionScope.DAILY, "a", NOW));
        List<UUID> reported = new ArrayList<>();
        var pending = RewardClaims.unsettled(ledger, id -> {
            if (id.equals(broken)) throw new NullPointerException("generated-at missing");
            return Optional.of(claimed);
        }, (id, failure) -> reported.add(id));
        assertEquals(3, pending.entries().size());
        assertEquals(Set.of(broken), pending.unreadable());
        assertEquals(List.of(broken), reported, "read once, reported once");
    }

    @Test
    void resolvingClosesTheOldestEntryAndSaysWhenItCouldNotBeSaved() {
        var day1 = stateAt(Instant.parse("2026-12-01T00:00:00Z"), null, Map.of());
        var day2 = stateAt(Instant.parse("2026-12-02T00:00:00Z"), null, Map.of());
        var older = entry(day1, MissionScope.DAILY, "a", Instant.parse("2026-12-01T10:00:00Z"));
        var newer = entry(day2, MissionScope.DAILY, "a", Instant.parse("2026-12-02T10:00:00Z"));
        ledger.record(newer);
        ledger.record(older);

        assertEquals(RewardLedger.Resolution.NOT_FOUND, RewardClaims.resolve(ledger, PLAYER, "zzz").resolution());

        ledger.settleFails = true;
        var failed = RewardClaims.resolve(ledger, PLAYER, "A");
        assertEquals(RewardLedger.Resolution.NOT_SAVED, failed.resolution(), "never announced as closed");
        assertEquals(2, ledger.entries().size());

        ledger.settleFails = false;
        var closed = RewardClaims.resolve(ledger, PLAYER, "a");
        assertEquals(RewardLedger.Resolution.CLOSED, closed.resolution());
        assertEquals(older, closed.entry());
        assertEquals(1, closed.others());
        assertEquals(List.of(newer), ledger.entries());
    }

    @Test
    void theYamlLedgerSurvivesARestartAndKeepsAnUnreadableFileAside(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("data").resolve("cobros-pendientes.yml");
        var logger = java.util.logging.Logger.getAnonymousLogger();
        var first = new YamlRewardLedger(file, logger);
        var entry = new RewardLedger.Entry(PLAYER, MissionScope.WEEKLY, "w.1", "Título: con acento", 1e35, NOW,
            RewardLedger.State.STARTED, "weekly@2026-12-07T00:00:00Z");
        var daily = new RewardLedger.Entry(PLAYER, MissionScope.DAILY, "d", "D", 5, NOW, RewardLedger.State.STARTED, null);
        var sameMissionLater = new RewardLedger.Entry(PLAYER, MissionScope.WEEKLY, "w.1", "Título: con acento", 7, NOW,
            RewardLedger.State.STARTED, "weekly@2026-12-14T00:00:00Z");
        first.record(entry);
        first.record(daily);
        first.record(entry.unconfirmed());
        first.record(sameMissionLater);

        var restarted = new YamlRewardLedger(file, logger);
        assertEquals(List.of(entry.unconfirmed(), daily, sameMissionLater), restarted.entries(),
            "the assignment survives a restart, and another assignment of the same mission is another entry");
        assertTrue(restarted.settle(entry));
        assertEquals(List.of(daily, sameMissionLater), new YamlRewardLedger(file, logger).entries());

        // A removal that cannot be written keeps the entry and says so.
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.createDirectories(temporary.resolve("blocked"));
        assertFalse(restarted.settle(daily));
        assertTrue(restarted.entries().contains(daily));
        try (var walk = Files.walk(temporary)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }

        Files.writeString(file, "pending: [unclosed");
        var unreadable = new YamlRewardLedger(file, logger);
        assertTrue(unreadable.entries().isEmpty());
        try (var siblings = Files.list(file.getParent())) {
            assertTrue(siblings.anyMatch(p -> p.getFileName().toString().startsWith("cobros-pendientes.yml.ilegible-")),
                "the unreadable file is kept for an admin, never overwritten");
        }
    }

    /**
     * Codex's case: the file is valid YAML but some rows are damaged (a bad date, a missing field, not a row at all). The
     * rows that read fine are used, and the original is copied aside before the next change rewrites the file.
     */
    @Test
    void damagedRowsAreCopiedAsideBeforeTheNextChangeRewritesTheLedger(@TempDir Path dir) throws Exception {
        var logger = java.util.logging.Logger.getAnonymousLogger();
        Path file = dir.resolve("cobros-pendientes.yml");
        String original = """
            pending:
            - player: %1$s
              scope: DAILY
              mission: bueno
              title: Bueno
              reward: 5.0
              since: '2026-12-08T12:00:00Z'
              state: STARTED
              assignment: daily@x
            - player: %1$s
              scope: DAILY
              mission: fecha-rota
              title: Fecha rota
              reward: 7.0
              since: ayer
              state: STARTED
            - player: %1$s
              scope: WEEKLY
              title: Sin mision
              reward: 9.0
              since: '2026-12-08T12:00:00Z'
              state: STARTED
            - suelto
            """.formatted(PLAYER);
        Files.writeString(file, original);
        var damaged = new YamlRewardLedger(file, logger);
        assertEquals(List.of("bueno"), damaged.entries().stream().map(RewardLedger.Entry::missionId).toList());

        damaged.record(new RewardLedger.Entry(PLAYER, MissionScope.DAILY, "nuevo", "Nuevo", 3, NOW,
            RewardLedger.State.STARTED, "daily@y"));
        assertEquals(List.of("bueno", "nuevo"), new YamlRewardLedger(file, logger).entries().stream()
            .map(RewardLedger.Entry::missionId).toList());
        assertEquals(List.of(original), copiesAside(dir), "the damaged rows are kept for an admin");

        Path notAList = dir.resolve("otro").resolve("cobros-pendientes.yml");
        Files.createDirectories(notAList.getParent());
        Files.writeString(notAList, "pending: hola\n");
        assertTrue(new YamlRewardLedger(notAList, logger).entries().isEmpty());
        assertEquals(List.of("pending: hola\n"), copiesAside(notAList.getParent()));
    }

    /**
     * Codex's case: the player's file lost the claimed flag of the mission being reconciled, or holds something else
     * there. Read as usual that means "not claimed", which would prove the payment never happened; for the listing the
     * file counts as unreadable instead, so the entry stays, marked.
     */
    @Test
    void aSavedMissionWithoutAValidClaimedFlagKeepsItsEntry(@TempDir Path dir) throws Exception {
        var storage = new YamlMissionStorage(dir);
        var unclaimed = state(Map.of("a", done("a", 120, false)), Map.of());
        storage.save(unclaimed);
        var entry = entry(unclaimed, MissionScope.DAILY, "a", NOW);
        ledger.record(entry);
        Path file = dir.resolve(PLAYER + ".yml");
        String saved = Files.readString(file);
        assertTrue(saved.contains("claimed: false"));

        for (String damaged : List.of(saved.replace("claimed: false", "claimed: tal-vez"),
                                      saved.replaceAll("(?m)^[ \\t]*claimed: false\\R", ""))) {
            Files.writeString(file, damaged);
            List<UUID> reported = new ArrayList<>();
            var pending = RewardClaims.unsettled(ledger, storage::loadForReconciliation, (id, failure) -> reported.add(id));
            assertEquals(List.of(entry), pending.entries());
            assertEquals(Set.of(PLAYER), pending.unreadable());
            assertEquals(List.of(PLAYER), reported);
        }

        // With the flag intact, the same file proves the receipt was never stored, so the entry goes.
        Files.writeString(file, saved);
        assertTrue(RewardClaims.unsettled(ledger, storage::loadForReconciliation, (id, failure) -> {}).entries().isEmpty());
        assertTrue(ledger.entries().isEmpty());
    }

    private static List<String> copiesAside(Path dir) throws Exception {
        try (var siblings = Files.list(dir)) {
            List<String> copies = new ArrayList<>();
            for (Path copy : siblings.filter(p -> p.getFileName().toString().startsWith("cobros-pendientes.yml.ilegible-"))
                .toList()) {
                copies.add(Files.readString(copy));
            }
            return copies;
        }
    }

    private RewardClaims.Result claim(MissionPlayerState state, RewardGateway economy, Consumer<MissionPlayerState> save) {
        return RewardClaims.claim(state, economy, save, ledger, NOW);
    }

    /** Stands for the server stopping mid-claim: it is not a RuntimeException, so nothing in the claim catches it. */
    private static final class ServerStopped extends Error {
    }

    private static final class MemoryLedger implements RewardLedger {
        private final Map<String, Entry> entries = new LinkedHashMap<>();
        boolean broken;
        boolean settleFails;

        @Override
        public void record(Entry entry) {
            if (broken) throw new IllegalStateException("disk full");
            entries.put(key(entry), entry);
        }

        @Override
        public boolean settle(Entry entry) {
            if (settleFails) return !entries.containsKey(key(entry));
            entries.remove(key(entry));
            return true;
        }

        private static String key(Entry entry) {
            return entry.playerId() + "/" + entry.scope() + "/" + entry.missionId() + "/" + entry.assignment();
        }

        @Override
        public List<Entry> entries() {
            return List.copyOf(entries.values());
        }
    }

    @Test
    void cobrarTodoPaysEachCompletedMissionOnceAcrossBothTabs() {
        Wallet wallet = new Wallet();
        List<MissionPlayerState> saved = new ArrayList<>();
        var state = state(Map.of("a", done("a", 120, false), "b", open("b", 50)), Map.of("w", done("w", 1000, false)));

        var first = claim(state, wallet, saved::add);
        assertEquals(RewardClaims.Outcome.PAID, first.outcome());
        assertEquals(1120.0, first.paid(), 1e-9);
        assertEquals(1120.0, wallet.balance, 1e-9);
        assertEquals(2, saved.size(), "each receipt is stored before its deposit");
        assertTrue(first.state().dailyAssignments().get("a").snapshot().claimed());
        assertFalse(first.state().dailyAssignments().get("b").snapshot().claimed());

        // A double click, or the menu's claim after "Cobrar todo", finds nothing left to pay.
        var again = claim(first.state(), wallet, saved::add);
        assertEquals(0.0, again.paid(), 1e-9);
        assertEquals(0, again.count());
        assertEquals(1120.0, wallet.balance, 1e-9);
    }

    @Test
    void aClaimFollowedByCobrarTodoOnlyPaysTheNewlyCompletedMission() {
        Wallet wallet = new Wallet();
        var single = claim(state(Map.of("a", done("a", 120, false), "b", open("b", 50)), Map.of()), wallet, s -> {});
        var completedLater = new LinkedHashMap<>(single.state().dailyAssignments());
        completedLater.put("b", done("b", 50, false));
        var later = claim(state(completedLater, Map.of()), wallet, s -> {});
        assertEquals(50.0, later.paid(), 1e-9);
        assertEquals(170.0, wallet.balance, 1e-9);
    }

    @Test
    void anUnsavedReceiptPaysNothing() {
        Wallet wallet = new Wallet();
        var state = state(Map.of("a", done("a", 120, false)), Map.of());
        var result = claim(state, wallet, s -> { throw new IllegalStateException("disk full"); });
        assertEquals(RewardClaims.Outcome.NOT_SAVED, result.outcome());
        assertEquals(0.0, wallet.balance, 1e-9);
        assertFalse(result.state().dailyAssignments().get("a").snapshot().claimed());
    }

    @Test
    void aRefusedDepositWithdrawsTheReceiptSoTheRewardStaysClaimable() {
        Wallet wallet = new Wallet();
        wallet.refuse = true;
        List<MissionPlayerState> saved = new ArrayList<>();
        var state = state(Map.of("a", done("a", 120, false)), Map.of());
        var result = claim(state, wallet, saved::add);
        assertEquals(RewardClaims.Outcome.REFUSED, result.outcome());
        assertEquals(0.0, wallet.balance, 1e-9);
        assertFalse(result.state().dailyAssignments().get("a").snapshot().claimed());
        assertFalse(saved.getLast().dailyAssignments().get("a").snapshot().claimed(), "the stored file no longer claims it");
        assertTrue(result.stored());
    }

    /** The receipt could not be withdrawn after a refusal: the result says so, and the reward is still claimable. */
    @Test
    void aRefusalWhoseReceiptCannotBeWithdrawnIsReportedAsNotStored() {
        Wallet wallet = new Wallet();
        wallet.refuse = true;
        List<MissionPlayerState> disk = new ArrayList<>();
        var state = state(Map.of("a", done("a", 120, false)), Map.of());
        var result = claim(state, wallet, saved -> {
            if (!disk.isEmpty()) throw new IllegalStateException("disk full");
            disk.add(saved);
        });
        assertEquals(RewardClaims.Outcome.REFUSED, result.outcome());
        assertFalse(result.stored(), "the file still claims a reward that was never paid");
        assertTrue(disk.getLast().dailyAssignments().get("a").snapshot().claimed());
        assertFalse(result.state().dailyAssignments().get("a").snapshot().claimed());

        wallet.refuse = false;
        var retry = claim(result.state(), wallet, saved -> {});
        assertEquals(120.0, retry.paid(), 1e-9, "the reward stays claimable from the state kept in memory");
    }

    /** Vault failed without saying whether it paid: the reward is never paid a second time. */
    @Test
    void anUnconfirmedDepositKeepsTheReceiptAndALateRetryPaysNothing() {
        Wallet wallet = new Wallet();
        wallet.error = true;
        var daily = new LinkedHashMap<String, MissionAssignment>();
        daily.put("a", done("a", 120, false));
        daily.put("b", done("b", 30, false));
        var result = claim(state(daily, Map.of()), wallet, s -> {});
        assertEquals(RewardClaims.Outcome.UNCONFIRMED, result.outcome());
        assertEquals("a", result.failedMission());
        assertTrue(result.state().dailyAssignments().get("a").snapshot().claimed());
        assertFalse(result.state().dailyAssignments().get("b").snapshot().claimed(), "the run stops at the doubtful payment");

        wallet.error = false;
        var retry = claim(result.state(), wallet, s -> {});
        assertEquals(30.0, retry.paid(), 1e-9, "only the mission that was never attempted is paid");
        assertEquals(30.0, wallet.balance, 1e-9);
    }

    /** The real gateway: Vault's failure answer is a refusal; an exception from the provider is not. */
    @Test
    void theVaultGatewayReportsARefusalDistinctlyFromOtherErrors() {
        var answer = new EconomyResponse[1];
        var error = new RuntimeException[1];
        Economy economy = (Economy) Proxy.newProxyInstance(Economy.class.getClassLoader(), new Class<?>[] {Economy.class},
            (proxy, method, args) -> {
                if (method.getName().equals("depositPlayer") && args.length == 2 && args[0] instanceof OfflinePlayer) {
                    if (error[0] != null) throw error[0];
                    return answer[0];
                }
                throw new UnsupportedOperationException(method.getName());
            });
        OfflinePlayer offline = (OfflinePlayer) Proxy.newProxyInstance(OfflinePlayer.class.getClassLoader(),
            new Class<?>[] {OfflinePlayer.class}, (proxy, method, args) -> {
                throw new UnsupportedOperationException(method.getName());
            });
        var gateway = new VaultEconomyGateway(id -> offline, economy);

        answer[0] = new EconomyResponse(120, 0, EconomyResponse.ResponseType.FAILURE, "account locked");
        assertThrows(RewardClaims.Refused.class, () -> gateway.deposit(PLAYER, 120));

        answer[0] = new EconomyResponse(120, 120, EconomyResponse.ResponseType.SUCCESS, null);
        assertDoesNotThrow(() -> gateway.deposit(PLAYER, 120));

        error[0] = new IllegalStateException("database timeout");
        var unknown = assertThrows(IllegalStateException.class, () -> gateway.deposit(PLAYER, 120));
        assertFalse(unknown instanceof RewardClaims.Refused, "an error is not a refusal: the receipt must stay");
    }

    private static MissionAssignment done(String id, double reward, boolean claimed) {
        return assignment(id, reward, new MissionProgressSnapshot(1, true, claimed));
    }

    private static MissionAssignment open(String id, double reward) {
        return assignment(id, reward, new MissionProgressSnapshot(0, false, false));
    }

    private static MissionAssignment assignment(String id, double reward, MissionProgressSnapshot snapshot) {
        return new MissionAssignment(new MissionDefinition(id, MissionScope.DAILY, id, "", MissionType.PLACE_BLOCK_COUNT,
            1, reward, 1, true, Map.of()), snapshot);
    }

    private static MissionPlayerState state(Map<String, MissionAssignment> daily, Map<String, MissionAssignment> weekly) {
        Instant now = Instant.parse("2026-11-27T12:00:00Z");
        return new MissionPlayerState(PLAYER, now, now.plusSeconds(3600), now.plusSeconds(86400),
            new LinkedHashMap<>(daily), new LinkedHashMap<>(weekly), null);
    }

    /** A state whose daily missions were drawn at {@code generatedAt}, and rerolled at {@code rerolledAt} if not null. */
    private static MissionPlayerState stateAt(Instant generatedAt, Instant rerolledAt, Map<String, MissionAssignment> daily) {
        return new MissionPlayerState(PLAYER, generatedAt, generatedAt.plusSeconds(86_400),
            generatedAt.plusSeconds(7 * 86_400), new LinkedHashMap<>(daily), new LinkedHashMap<>(), rerolledAt);
    }

    private static RewardLedger.Entry entry(MissionPlayerState state, MissionScope scope, String id, Instant since) {
        return new RewardLedger.Entry(PLAYER, scope, id, id, 120, since, RewardLedger.State.STARTED,
            RewardClaims.generation(state, scope));
    }

    private static final class Wallet implements RewardGateway {
        double balance;
        boolean refuse;
        boolean error;
        boolean stop;
        RewardLedger ledger;
        int ledgerSizeAtDeposit = -1;

        @Override
        public void deposit(UUID playerId, double amount) {
            assertEquals(PLAYER, playerId);
            if (ledger != null) ledgerSizeAtDeposit = ledger.entries().size();
            if (stop) throw new ServerStopped();
            if (refuse) throw new RewardClaims.Refused("refused");
            if (error) throw new RuntimeException("timeout");
            balance += amount;
        }
    }
}
