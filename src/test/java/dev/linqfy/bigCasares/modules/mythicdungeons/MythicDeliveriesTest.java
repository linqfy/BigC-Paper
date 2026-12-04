package dev.linqfy.bigCasares.modules.mythicdungeons;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MythicDeliveriesTest {

    private static final Logger LOGGER = Logger.getLogger("mythic-deliveries-test");

    @TempDir
    Path folder;

    @Test
    void nothingIsHandedBeforeLoginOrWhileTheInventoryIsHeldElsewhere() {
        UUID id = UUID.randomUUID();
        List<Integer> xp = new ArrayList<>();
        Player player = player(id, xp);
        AtomicBoolean ready = new AtomicBoolean(false);
        MythicPendingDeliveries store = new MythicPendingDeliveries(folder.resolve("pending.yml"), LOGGER);
        MythicDeliveries deliveries = new MythicDeliveries(server(player), store, itemId -> Optional.empty(), LOGGER,
            ignored -> ready.get());

        // el jefe muere con el jugador conectado pero sin loguear (o en un duelo): queda guardado
        deliveries.deliver(MythicPendingDeliveries.Delivery.reward(id, MythicCulture.GREEK, 1, 1500, List.of()));
        assertTrue(xp.isEmpty());
        assertEquals(1, store.size());
        deliveries.retryOnline();
        assertTrue(xp.isEmpty());

        // se loguea (o termina el duelo): el reintento lo entrega una sola vez
        ready.set(true);
        deliveries.retryOnline();
        deliveries.claim(player);
        assertEquals(List.of(1500), xp);
        assertEquals(0, store.size());
    }

    private static Player player(UUID id, List<Integer> xp) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "isOnline" -> true;
                case "isDead" -> false;
                case "giveExp" -> {
                    xp.add((Integer) args[0]);
                    yield null;
                }
                case "sendMessage" -> null;
                case "hashCode" -> id.hashCode();
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    private static Server server(Player player) {
        return (Server) Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[] {Server.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getPlayer" -> player.getUniqueId().equals(args[0]) ? player : null;
                case "getOnlinePlayers" -> List.of(player);
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }
}
