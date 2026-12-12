package dev.linqfy.bigCasares.modules.missions;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OfflineMissionCreditTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    private final Map<UUID, MissionPlayerState> saved = new HashMap<>();
    private final MissionStorage storage = new MissionStorage() {
        @Override
        public Optional<MissionPlayerState> load(UUID playerId) {
            return Optional.ofNullable(saved.get(playerId));
        }

        @Override
        public void save(MissionPlayerState state) {
            saved.put(state.playerId(), state);
        }
    };
    private final PlayerMissionService service = new PlayerMissionService(
        MissionCatalog.of(List.of(new MissionDefinition("boss", MissionScope.WEEKLY, "Boss", "",
            MissionType.MYTHIC_BOSS_KILL, 1, 10.0, 1, true, Map.of()))),
        new MissionRotationPolicy(new Random(1)),
        () -> NOW, 3, 3, () -> NOW.plusSeconds(3600), () -> NOW.plusSeconds(7200));

    @Test
    void aDisconnectedPlayerKeepsTheBossKill() {
        UUID player = UUID.randomUUID();
        storage.save(service.getOrCreateState(player, null));

        OfflineMissionCredit.increment(storage, service, player, MissionType.MYTHIC_BOSS_KILL, definition -> true);

        assertTrue(saved.get(player).weeklyAssignments().get("boss").snapshot().completed());
    }

    @Test
    void aPlayerWithoutSavedMissionsGetsNoNewState() {
        OfflineMissionCredit.increment(
            storage, service, UUID.randomUUID(), MissionType.MYTHIC_BOSS_KILL, definition -> true);

        assertEquals(0, saved.size());
    }
}
