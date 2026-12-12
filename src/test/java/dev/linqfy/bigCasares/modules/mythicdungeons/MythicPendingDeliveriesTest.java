package dev.linqfy.bigCasares.modules.mythicdungeons;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MythicPendingDeliveriesTest {

    private static final Logger LOGGER = Logger.getLogger("mythic-pending-test");

    @TempDir
    Path folder;

    @Test
    void survivesARestartAndIsDeliveredOnlyOnce() {
        Path file = folder.resolve("data").resolve(MythicPendingDeliveries.FILE);
        UUID player = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        MythicPendingDeliveries store = new MythicPendingDeliveries(file, LOGGER);
        MythicPendingDeliveries.Delivery summoner = MythicPendingDeliveries.Delivery.summoner(player,
            MythicCulture.NORSE);
        MythicPendingDeliveries.Delivery reward = MythicPendingDeliveries.Delivery.reward(player, MythicCulture.GREEK,
            2, 1125, List.of(new MythicDungeonSettings.RewardItem(Material.DIAMOND, 4),
                new MythicDungeonSettings.RewardItem(Material.TRIDENT, 1)));
        store.add(summoner);
        store.add(reward);
        store.add(MythicPendingDeliveries.Delivery.summoner(other, MythicCulture.GREEK));

        assertTrue(Files.isRegularFile(file));
        assertFalse(Files.exists(file.resolveSibling(MythicPendingDeliveries.FILE + ".tmp")));

        MythicPendingDeliveries restarted = new MythicPendingDeliveries(file, LOGGER);
        assertEquals(List.of(summoner, reward), restarted.pending(player));
        assertTrue(restarted.take(reward.id()));
        assertFalse(restarted.take(reward.id()));

        MythicPendingDeliveries again = new MythicPendingDeliveries(file, LOGGER);
        assertEquals(List.of(summoner), again.pending(player));
        assertEquals(2, again.size());
    }

    @Test
    void anEscrowedSummonerComesBackAfterACrashButNotAfterADefeat() {
        Path file = folder.resolve(MythicPendingDeliveries.FILE);
        UUID player = UUID.randomUUID();
        UUID crashedBoss = UUID.randomUUID();
        UUID defeatedBoss = UUID.randomUUID();
        UUID removedBoss = UUID.randomUUID();
        MythicPendingDeliveries store = new MythicPendingDeliveries(file, LOGGER);
        MythicPendingDeliveries.Delivery crashed = MythicPendingDeliveries.Delivery.summoner(player,
            MythicCulture.GREEK);
        store.escrow(crashedBoss, crashed);
        store.escrow(defeatedBoss, MythicPendingDeliveries.Delivery.summoner(player, MythicCulture.NORSE));
        store.escrow(removedBoss, MythicPendingDeliveries.Delivery.summoner(player, MythicCulture.ANDEAN));
        // en garantia no se entrega: la pelea sigue
        assertTrue(store.pending(player).isEmpty());
        assertEquals(3, store.escrowed());
        // la derrota y la baja sin derrota terminan la garantia (el modulo descarta o entrega lo que devuelve)
        assertTrue(store.settle(defeatedBoss).isPresent());
        assertTrue(store.settle(removedBoss).isPresent());
        assertTrue(store.settle(removedBoss).isEmpty());

        // crash: nadie llamo settle; la garantia espera a que el jugador entre con su inventario guardado
        MythicPendingDeliveries restarted = new MythicPendingDeliveries(file, LOGGER);
        assertTrue(restarted.pending(player).isEmpty());
        assertEquals(1, restarted.escrowed());
        // otro jugador no la resuelve
        assertEquals(0, restarted.reconcile(UUID.randomUUID(), Set.of(crashed.id().toString())));
        // su inventario guardado trae el recibo del debito: el Invocador vuelve, una sola vez
        assertEquals(1, restarted.reconcile(player, Set.of(crashed.id().toString())));
        assertEquals(List.of(crashed), restarted.pending(player));
        assertEquals(0, restarted.escrowed());
        assertTrue(restarted.take(crashed.id()));
        assertTrue(new MythicPendingDeliveries(file, LOGGER).pending(player).isEmpty());
    }

    @Test
    void aTakeThatCannotBeSavedDoesNotAuthoriseTheDelivery() throws Exception {
        Path file = folder.resolve(MythicPendingDeliveries.FILE);
        UUID player = UUID.randomUUID();
        MythicPendingDeliveries store = new MythicPendingDeliveries(file, LOGGER);
        MythicPendingDeliveries.Delivery summoner = MythicPendingDeliveries.Delivery.summoner(player,
            MythicCulture.GREEK);
        store.add(summoner);
        // el archivo deja de poder reemplazarse (un directorio con contenido en su lugar)
        Files.delete(file);
        Files.createDirectories(file.resolve("blocked"));

        assertFalse(store.take(summoner.id()));
        assertEquals(List.of(summoner), store.pending(player));

        // cuando se puede guardar otra vez, la entrega sale una sola vez
        Files.delete(file.resolve("blocked"));
        Files.delete(file);
        assertTrue(store.take(summoner.id()));
        assertFalse(store.take(summoner.id()));
    }

    @Test
    void aCrashBeforeTheDebitWasSavedDoesNotReturnTheSummoner() {
        Path file = folder.resolve(MythicPendingDeliveries.FILE);
        UUID player = UUID.randomUUID();
        MythicPendingDeliveries store = new MythicPendingDeliveries(file, LOGGER);
        store.escrow(UUID.randomUUID(), MythicPendingDeliveries.Delivery.summoner(player, MythicCulture.NORSE));

        // el inventario guardado no tiene el recibo: todavia tiene el Invocador, no se devuelve otro
        MythicPendingDeliveries restarted = new MythicPendingDeliveries(file, LOGGER);
        assertEquals(0, restarted.reconcile(player, Set.of("otro-recibo")));
        assertTrue(restarted.pending(player).isEmpty());
        assertEquals(0, new MythicPendingDeliveries(file, LOGGER).escrowed());
    }

    @Test
    void skipsBrokenEntriesInsteadOfLosingTheRest() throws Exception {
        Path file = folder.resolve(MythicPendingDeliveries.FILE);
        UUID player = UUID.randomUUID();
        UUID good = UUID.randomUUID();
        Files.writeString(file, "pending:\n"
            + "  " + UUID.randomUUID() + ":\n    player: " + player + "\n    kind: SUMMONER\n    culture: atlantis\n"
            + "  " + good + ":\n    player: " + player + "\n    kind: SUMMONER\n    culture: greek\n");

        MythicPendingDeliveries store = new MythicPendingDeliveries(file, LOGGER);

        assertEquals(List.of(new MythicPendingDeliveries.Delivery(good, player, MythicPendingDeliveries.Kind.SUMMONER,
            MythicCulture.GREEK, 0, 0, List.of())), store.pending(player));
    }
}
