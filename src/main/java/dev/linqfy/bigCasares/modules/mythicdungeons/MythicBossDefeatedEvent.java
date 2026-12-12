package dev.linqfy.bigCasares.modules.mythicdungeons;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Se dispara en el hilo del servidor cuando cae un jefe mitico, despues de repartir sus premios. Lo escuchan otros
 * modulos (las misiones) sin depender del encuentro.
 *
 * @param participants el podio de daño (hasta tres), en orden de puesto; pueden estar desconectados
 */
public final class MythicBossDefeatedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String bossId;
    private final String cultureId;
    private final List<UUID> participants;

    MythicBossDefeatedEvent(String bossId, String cultureId, List<UUID> participants) {
        this.bossId = Objects.requireNonNull(bossId, "bossId");
        this.cultureId = Objects.requireNonNull(cultureId, "cultureId");
        this.participants = List.copyOf(participants);
    }

    /** El id del jefe en pve-boss, por ejemplo {@code myth-zeus}. */
    public String bossId() {
        return bossId;
    }

    /** El id de la cultura de su mazmorra, por ejemplo {@code greek}. */
    public String cultureId() {
        return cultureId;
    }

    public List<UUID> participants() {
        return participants;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
