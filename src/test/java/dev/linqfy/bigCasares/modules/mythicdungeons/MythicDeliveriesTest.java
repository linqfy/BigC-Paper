package dev.linqfy.bigCasares.modules.mythicdungeons;

import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
            ignored -> ready.get(), (who, key, receipt) ->
                who.getPersistentDataContainer().set(key, PersistentDataType.STRING, receipt));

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

    @Test
    void aCrashBeforeThePlayerDataIsSavedGivesTheRewardAgainOnce() {
        UUID id = UUID.randomUUID();
        Path file = folder.resolve("pending.yml");
        List<Integer> xp = new ArrayList<>();
        Player player = player(id, xp);
        // el guardado falla: nada del premio llego a disco
        MythicDeliveries broken = deliveries(player, file, (who, key, receipt) -> {
            who.getPersistentDataContainer().set(key, PersistentDataType.STRING, receipt);
            throw new IOException("disco lleno");
        });
        broken.deliver(reward(id));
        broken.retryOnline();
        assertEquals(List.of(1500), xp, "el reintento no repite la experiencia");

        // crash: el jugador vuelve con los datos viejos (sin recibo) y el diario todavia tiene el premio
        List<Integer> afterRestart = new ArrayList<>();
        Player restored = player(id, afterRestart);
        deliveries(restored, file, saving()).claim(restored);
        assertEquals(List.of(1500), afterRestart);
        assertEquals(0, new MythicPendingDeliveries(file, LOGGER).size());
    }

    @Test
    void aCrashAfterThePlayerDataIsSavedDoesNotRepeatTheReward() {
        UUID id = UUID.randomUUID();
        Path file = folder.resolve("pending.yml");
        List<Integer> xp = new ArrayList<>();
        Player player = player(id, xp);
        // los datos del jugador se guardan y el proceso muere antes de borrar el pendiente
        MythicDeliveries dying = deliveries(player, file, (who, key, receipt) -> {
            who.getPersistentDataContainer().set(key, PersistentDataType.STRING, receipt);
            throw new IllegalStateException("crash");
        });
        assertThrows(IllegalStateException.class, () -> dying.deliver(reward(id)));
        assertEquals(1, new MythicPendingDeliveries(file, LOGGER).size());

        deliveries(player, file, saving()).claim(player);
        assertEquals(List.of(1500), xp);
        assertEquals(0, new MythicPendingDeliveries(file, LOGGER).size());
    }

    @Test
    void aFullInventoryKeepsTheWholeDeliveryWaiting() {
        UUID id = UUID.randomUUID();
        List<ItemStack> inventory = new ArrayList<>();
        AtomicBoolean full = new AtomicBoolean(true);
        Player player = withInventory(player(id, new ArrayList<>()), inventory, full);
        ItemStack summoner = new ItemStack(Material.PAPER) {
            @Override
            public ItemStack clone() {
                return this;
            }
        };
        MythicPendingDeliveries store = new MythicPendingDeliveries(folder.resolve("pending.yml"), LOGGER);
        MythicDeliveries deliveries = new MythicDeliveries(server(player), store,
            itemId -> Optional.of(summoner), LOGGER, ignored -> true, saving());

        deliveries.deliver(MythicPendingDeliveries.Delivery.summoner(id, MythicCulture.GREEK));
        assertTrue(inventory.isEmpty());
        assertEquals(1, store.size());

        full.set(false);
        deliveries.retryOnline();
        deliveries.retryOnline();
        assertEquals(List.of(summoner), inventory);
        assertEquals(0, store.size());
    }

    private static Player withInventory(Player base, List<ItemStack> items, AtomicBoolean full) {
        PlayerInventory inventory = (PlayerInventory) Proxy.newProxyInstance(PlayerInventory.class.getClassLoader(),
            new Class<?>[] {PlayerInventory.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getStorageContents" -> new ItemStack[0];
                case "setStorageContents" -> null;
                case "addItem" -> {
                    ItemStack[] added = (ItemStack[]) args[0];
                    HashMap<Integer, ItemStack> left = new HashMap<>();
                    if (full.get()) {
                        left.put(0, added[0]);
                    } else {
                        items.add(added[0]);
                    }
                    yield left;
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
            (proxy, method, args) -> method.getName().equals("getInventory") ? inventory
                : method.invoke(base, args));
    }

    private MythicDeliveries deliveries(Player player, Path file, MythicDeliveries.Checkpoint checkpoint) {
        return new MythicDeliveries(server(player), new MythicPendingDeliveries(file, LOGGER),
            itemId -> Optional.empty(), LOGGER, ignored -> true, checkpoint);
    }

    private static MythicDeliveries.Checkpoint saving() {
        return (who, key, receipt) -> who.getPersistentDataContainer().set(key, PersistentDataType.STRING, receipt);
    }

    private static MythicPendingDeliveries.Delivery reward(UUID id) {
        return MythicPendingDeliveries.Delivery.reward(id, MythicCulture.GREEK, 1, 1500, List.of());
    }

    private static PersistentDataContainer container() {
        Map<Object, Object> values = new HashMap<>();
        return (PersistentDataContainer) Proxy.newProxyInstance(PersistentDataContainer.class.getClassLoader(),
            new Class<?>[] {PersistentDataContainer.class}, (proxy, method, args) -> switch (method.getName()) {
                case "get" -> values.get(args[0]);
                case "set" -> {
                    values.put(args[0], args[2]);
                    yield null;
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    private static Player player(UUID id, List<Integer> xp) {
        PersistentDataContainer data = container();
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] {Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "isOnline" -> true;
                case "isDead" -> false;
                case "getPersistentDataContainer" -> data;
                case "getName" -> "jugador";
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
