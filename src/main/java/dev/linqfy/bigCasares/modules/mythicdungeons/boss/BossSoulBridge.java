package dev.linqfy.bigCasares.modules.mythicdungeons.boss;

import dev.linqfy.bigCasares.modules.pveboss.BossDamageStanding;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Las almas de jefe del sistema de misiones de netherita: al morir un jefe, sus tres mayores daños reciben su alma
 * ({@code NetheriteQuestModule#awardBossSouls(bossId, bossName, topDamagers)}). Si ese modulo esta apagado no pasa
 * nada y el jefe da solo su premio normal.
 */
public final class BossSoulBridge {

    /** Quien recibe el pedido: en el plugin, el modulo de misiones de netherita. */
    @FunctionalInterface
    public interface Souls {

        void awardBossSouls(String bossId, String bossName, List<UUID> topDamagers);
    }

    private final Supplier<Souls> souls;
    private final BiConsumer<String, Throwable> failures;

    /**
     * @param souls    el sistema de almas actual, o {@code null} si esta apagado
     * @param failures recibe el mensaje y la causa si la llamada falla
     */
    public BossSoulBridge(Supplier<Souls> souls, BiConsumer<String, Throwable> failures) {
        this.souls = Objects.requireNonNull(souls, "souls");
        this.failures = Objects.requireNonNull(failures, "failures");
    }

    /** Los jugadores del podio en orden de puesto, como los espera el sistema de almas. */
    public static List<UUID> topDamagers(List<BossDamageStanding> standings) {
        return standings.stream()
            .sorted(Comparator.comparingInt(BossDamageStanding::placement))
            .map(BossDamageStanding::playerId)
            .distinct()
            .limit(3)
            .toList();
    }

    /**
     * Da las almas del jefe a su podio.
     *
     * @return {@code true} si el sistema de almas esta prendido y recibio el pedido
     */
    public boolean award(String bossId, String bossName, List<BossDamageStanding> standings) {
        List<UUID> winners = topDamagers(standings);
        if (winners.isEmpty()) {
            return false;
        }
        try {
            Souls current = souls.get();
            if (current == null) {
                return false;
            }
            current.awardBossSouls(bossId, bossName, winners);
            return true;
        } catch (RuntimeException failure) {
            failures.accept("No se pudieron dar las almas de " + bossId, failure);
            return false;
        }
    }
}
