package dev.linqfy.bigCasares.modules.missions;

import java.util.UUID;
import java.util.function.Predicate;

/** Suma progreso al estado guardado de un jugador desconectado, para lo que se gana sin estar (el podio de un jefe). */
final class OfflineMissionCredit {

    private OfflineMissionCredit() {
    }

    /** Sin estado guardado no hace nada: ese jugador no tiene misiones asignadas. */
    static void increment(
        MissionStorage storage,
        PlayerMissionService service,
        UUID playerId,
        MissionType type,
        Predicate<MissionDefinition> filter
    ) {
        storage.load(playerId).ifPresent(stored -> {
            MissionPlayerState state = service.getOrCreateState(playerId, stored);
            MissionPlayerState updated = state;
            for (MissionScope scope : MissionScope.values()) {
                for (MissionAssignment assignment : (scope == MissionScope.DAILY
                    ? state.dailyAssignments() : state.weeklyAssignments()).values()) {
                    MissionDefinition definition = assignment.definition();
                    if (definition.type() == type && filter.test(definition)) {
                        updated = service.updateAbsoluteProgress(
                            updated, scope, definition.id(), assignment.snapshot().progress() + 1);
                    }
                }
            }
            if (updated != stored) {
                storage.save(updated);
            }
        });
    }
}
