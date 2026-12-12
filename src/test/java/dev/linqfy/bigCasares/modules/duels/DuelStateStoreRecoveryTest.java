package dev.linqfy.bigCasares.modules.duels;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class DuelStateStoreRecoveryTest {
    @TempDir Path directory;

    @Test void anotherOwnerDefersRecoveryBeforeTouchingInventoryOrSnapshot() throws Exception {
        UUID id = UUID.randomUUID();
        var file = directory.resolve(id + ".yml");
        var yaml = new YamlConfiguration();
        yaml.set("revision", UUID.randomUUID().toString());
        yaml.save(file.toFile());
        var inventoryReads = new AtomicInteger();
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
            (target, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "getName" -> "player";
                case "getInventory" -> { inventoryReads.incrementAndGet(); yield null; }
                default -> null;
            });
        var store = new DuelStateStore(directory.toFile(), null, Logger.getAnonymousLogger());
        assertEquals(-2L, store.restore(player, () -> false));
        assertEquals(0, inventoryReads.get());
        assertFalse(YamlConfiguration.loadConfiguration(file.toFile()).getBoolean("recovery-pending"));
    }

    @Test void ownershipAcquiredByCloseCallbackDefersRecoveryBeforeChangingSnapshot() throws Exception {
        UUID id = UUID.randomUUID();
        var file = directory.resolve(id + ".yml");
        var yaml = new YamlConfiguration();
        yaml.set("revision", UUID.randomUUID().toString());
        yaml.save(file.toFile());
        var closes = new AtomicInteger();
        var checks = new AtomicInteger();
        PlayerInventory inventory = (PlayerInventory) Proxy.newProxyInstance(PlayerInventory.class.getClassLoader(),
            new Class<?>[]{PlayerInventory.class}, (target, method, args) ->
                method.getName().equals("getContents") ? new ItemStack[41] : null);
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
            (target, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "getName" -> "player";
                case "getInventory" -> inventory;
                case "closeInventory" -> { closes.incrementAndGet(); yield null; }
                default -> null;
            });
        var store = new DuelStateStore(directory.toFile(), null, Logger.getAnonymousLogger());
        assertEquals(-2L, store.restore(player, () -> checks.getAndIncrement() == 0));
        assertEquals(1, closes.get());
        assertEquals(2, checks.get());
        assertFalse(YamlConfiguration.loadConfiguration(file.toFile()).getBoolean("recovery-pending"));
    }

    @Test void ownershipAcquiredByCloseCallbackPreventsSnapshot() {
        UUID id = UUID.randomUUID();
        var closes = new AtomicInteger();
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
            (target, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "closeInventory" -> { closes.incrementAndGet(); yield null; }
                default -> null;
            });
        var store = new DuelStateStore(directory.toFile(), null, Logger.getAnonymousLogger());
        assertFalse(store.save(player, 0, () -> false));
        assertEquals(1, closes.get());
        assertFalse(store.has(id));
    }

    @Test void uncertainRecoveryRemainsOnDiskWithoutTouchingInventory() throws Exception {
        UUID id = UUID.randomUUID();
        var file = directory.resolve(id + ".yml");
        var yaml = new YamlConfiguration();
        yaml.set("revision", UUID.randomUUID().toString());
        yaml.set("recovery-pending", true);
        yaml.save(file.toFile());
        var inventoryReads = new AtomicInteger();
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
            (target, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "getName" -> "player";
                case "getInventory" -> { inventoryReads.incrementAndGet(); yield null; }
                default -> null;
            });
        var store = new DuelStateStore(directory.toFile(), null, Logger.getAnonymousLogger());
        assertEquals(-1L, store.restore(player));
        assertEquals(0, inventoryReads.get());
        assertTrue(file.toFile().isFile());
        assertTrue(YamlConfiguration.loadConfiguration(file.toFile()).getBoolean("recovery-pending"));
        assertEquals(-1L, store.restore(player));
        assertEquals(0, inventoryReads.get(), "an uncertain recovery must never be applied again");
    }

    @Test void asyncPreparedSnapshotAndUncertainRestoreRespectCustody() throws Exception {
        UUID id = UUID.randomUUID();
        var revision = UUID.randomUUID().toString();
        var store = new DuelStateStore(directory.toFile(), null, Logger.getAnonymousLogger());
        var prepared = new DuelStateStore.PreparedSnapshot(id, "player", revision,
            "revision: " + revision + "\nrecovery-pending: false\n", null);
        try (AsyncPersistence persistence = new AsyncPersistence("duels-test")) {
            assertTrue(store.writePreparedAsync(prepared, persistence).get(5, TimeUnit.SECONDS));
            assertTrue(store.has(id));

            Player offline = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (target, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getName" -> "player";
                    case "isOnline" -> false;
                    default -> null;
                });
            assertEquals(-2L, store.restoreAsync(offline, () -> true, persistence, Runnable::run).get(5, TimeUnit.SECONDS));

            store.deleteUnappliedSync(id, revision);
            assertFalse(store.has(id));
            assertFalse(Files.exists(directory.resolve(id + ".yml")));

            PersistentDataContainer pdc = (PersistentDataContainer) Proxy.newProxyInstance(
                PersistentDataContainer.class.getClassLoader(), new Class<?>[]{PersistentDataContainer.class},
                (target, method, args) -> revision);
            Files.writeString(directory.resolve(id + ".yml"), "revision: " + revision + "\nrecovery-pending: true\n");
            var reloaded = new DuelStateStore(directory.toFile(), null, Logger.getAnonymousLogger());
            assertTrue(reloaded.has(id));
            Player matching = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (target, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getName" -> "player";
                    case "getPersistentDataContainer" -> pdc;
                    default -> null;
                });
            assertTrue(reloaded.restoredInMemory(matching));
            reloaded.retireOnJoinAsync(matching, persistence).get(5, TimeUnit.SECONDS);
            assertFalse(reloaded.has(id));
        }
    }
}
