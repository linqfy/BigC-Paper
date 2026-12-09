package dev.linqfy.bigCasares.modules.missions;

import java.util.Optional;
import java.util.UUID;

public interface MissionStorage {

    Optional<MissionPlayerState> load(UUID playerId);

    /**
     * The saved state, read to decide whether a payment happened ({@code /misiones admin pagos}). Unlike {@link #load},
     * a damaged field that decides it is an error instead of a default, so the payment stays for an admin.
     */
    default Optional<MissionPlayerState> loadForReconciliation(UUID playerId) {
        return load(playerId);
    }

    void save(MissionPlayerState state);
}
