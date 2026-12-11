package dev.linqfy.bigCasares.modules.inventoryhistory;

import dev.linqfy.bigCasares.modules.inventoryhistory.InventoryHistoryStore.Metadata;
import dev.linqfy.bigCasares.modules.inventoryhistory.InventoryHistoryStore.Reason;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryHistoryServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-10T23:59:59Z");
    private static final NamespacedKey RECEIPT = new NamespacedKey("bigcasares", "inventory_history_restore");

    @TempDir
    Path directory;

    @Test
    void savesPreDeathSnapshotOnTheUtcDate() throws IOException {
        TestPlayer player = new TestPlayer(directory);
        InventoryHistoryService history = service(player);

        history.record(player.player, Reason.PRE_DEATH);

        var entries = history.list(player.id, LocalDate.parse("2026-12-10"));
        assertEquals(1, entries.size());
        assertEquals(Reason.PRE_DEATH, entries.getFirst().reason());
        assertTrue(history.list(player.id, LocalDate.parse("2026-12-11")).isEmpty());
        var snapshot = history.load(player.id, entries.getFirst().id()).orElseThrow();
        assertEquals(43, snapshot.contents().length);
        assertEquals(2, snapshot.heldSlot());
    }

    @Test
    void restoresOnlyAfterWritingTheCurrentInventoryBackup() throws IOException {
        TestPlayer player = new TestPlayer(directory);
        InventoryHistoryService history = service(player);
        player.onWrite = () -> {
            var backup = history.list(player.id, null).getFirst();
            assertEquals(Reason.BEFORE_ADMIN_RESTORE, backup.reason());
            assertEquals(2, history.load(player.id, backup.id()).orElseThrow().heldSlot());
        };

        assertTrue(history.restore(player.player, player.snapshot(), "Admin"));

        assertEquals(Material.DIAMOND, player.contents[42].getType());
        assertEquals(Material.APPLE, player.cursor.getType());
        assertEquals(7, player.heldSlot);
        assertEquals(1, player.saves);
    }

    @Test
    void putsTheOriginalInventoryBackIfTheRestoreCannotBeConfirmed() throws IOException {
        TestPlayer player = new TestPlayer(directory);
        player.failFirstSave = true;
        InventoryHistoryService history = service(player);

        assertThrows(IOException.class, () -> history.restore(player.player, player.snapshot(), "Admin"));

        assertNull(player.contents[42]);
        assertNull(player.cursor);
        assertEquals(2, player.heldSlot);
        assertEquals(2, player.saves);
        assertEquals(1, history.list(player.id, null).size());
    }

    @Test
    void closingTheViewCanDeferTheRestoreBeforeItWritesAnything() throws IOException {
        TestPlayer player = new TestPlayer(directory);
        player.onClose = () -> player.available = false;
        InventoryHistoryService history = service(player);

        assertFalse(history.restore(player.player, player.snapshot(), "Admin"));

        assertTrue(history.list(player.id, null).isEmpty());
        assertNull(player.contents[42]);
        assertEquals(0, player.saves);
    }

    @Test
    void recordsAndRestoresAsynchronouslyWhileHoldingInventoryCustody() throws Exception {
        TestPlayer player = new TestPlayer(directory);
        var mainQueue = new java.util.concurrent.ConcurrentLinkedQueue<Runnable>();
        try (var persistence = new dev.linqfy.bigCasares.module.runtime.AsyncPersistence(
            1, "test-invhist", java.time.Duration.ofSeconds(5))) {
            InventoryHistoryService history = new InventoryHistoryService(
                new InventoryHistoryStore(directory.resolve("history")),
                Clock.fixed(NOW, ZoneOffset.UTC),
                Logger.getAnonymousLogger(),
                ignored -> player.available,
                RECEIPT,
                persistence,
                mainQueue::add);

            history.record(player.player, Reason.PRE_DEATH);
            assertTrue(persistence.drain(java.time.Duration.ofSeconds(5)));
            assertEquals(1, history.listAsync(player.id, null).get(5, java.util.concurrent.TimeUnit.SECONDS).size());

            var restoreFuture = history.restoreAsync(player.player, player.snapshot(), "Admin");
            assertTrue(history.ownsInventory(player.id));

            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (!restoreFuture.isDone() && System.nanoTime() < deadline) {
                Runnable task = mainQueue.poll();
                if (task != null) {
                    task.run();
                } else {
                    Thread.sleep(5);
                }
            }
            assertTrue(restoreFuture.get(1, java.util.concurrent.TimeUnit.SECONDS));
            assertFalse(history.ownsInventory(player.id));
            assertEquals(Material.DIAMOND, player.contents[42].getType());
            assertEquals(2, history.list(player.id, null).size());
        }
    }

    private InventoryHistoryService service(TestPlayer player) {
        return new InventoryHistoryService(new InventoryHistoryStore(directory.resolve("history")),
            Clock.fixed(NOW, ZoneOffset.UTC), Logger.getAnonymousLogger(), ignored -> player.available, RECEIPT);
    }

    private static final class TestPlayer {
        private final UUID id = UUID.randomUUID();
        private final Player player;
        private ItemStack[] contents = new ItemStack[43];
        private ItemStack cursor;
        private int heldSlot = 2;
        private int saves;
        private String receipt;
        private boolean available = true;
        private boolean failFirstSave;
        private Runnable onClose = () -> {};
        private SaveListener onWrite = () -> {};

        private TestPlayer(Path worldFolder) throws IOException {
            Path playerFile = Files.createDirectory(worldFolder.resolve("playerdata")).resolve(id + ".dat");
            World world = proxy(World.class, (target, method, args) -> switch (method.getName()) {
                case "getWorldFolder" -> worldFolder.toFile();
                default -> throw new UnsupportedOperationException(method.getName());
            });
            Server server = proxy(Server.class, (target, method, args) -> switch (method.getName()) {
                case "getWorlds" -> List.of(world);
                default -> throw new UnsupportedOperationException(method.getName());
            });
            PersistentDataContainer data = proxy(PersistentDataContainer.class,
                (target, method, args) -> switch (method.getName()) {
                    case "set" -> {
                        receipt = (String) args[2];
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
            PlayerInventory inventory = proxy(PlayerInventory.class, (target, method, args) -> switch (method.getName()) {
                case "getSize" -> contents.length;
                case "getContents" -> contents.clone();
                case "setContents" -> {
                    onWrite.run();
                    contents = ((ItemStack[]) args[0]).clone();
                    yield null;
                }
                case "getHeldItemSlot" -> heldSlot;
                case "setHeldItemSlot" -> {
                    heldSlot = (int) args[0];
                    yield null;
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
            player = proxy(Player.class, (target, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "getName" -> "Jugador";
                case "isOnline" -> true;
                case "isDead" -> false;
                case "getServer" -> server;
                case "getInventory" -> inventory;
                case "getPersistentDataContainer" -> data;
                case "getItemOnCursor" -> cursor;
                case "setItemOnCursor" -> {
                    cursor = (ItemStack) args[0];
                    yield null;
                }
                case "closeInventory" -> {
                    onClose.run();
                    yield null;
                }
                case "saveData" -> {
                    saves++;
                    if (!failFirstSave || saves > 1) {
                        try (var output = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(playerFile)))) {
                            output.writeByte(8);
                            output.writeUTF(RECEIPT.toString());
                            output.writeUTF(receipt);
                        }
                    }
                    yield null;
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });
        }

        private InventoryHistoryService.Snapshot snapshot() {
            ItemStack[] items = new ItemStack[43];
            items[42] = new ItemStack(Material.DIAMOND);
            return new InventoryHistoryService.Snapshot(new Metadata(UUID.randomUUID(), id, "Jugador", NOW,
                Reason.PRE_DEATH), items, new ItemStack(Material.APPLE), 7);
        }
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    @FunctionalInterface
    private interface SaveListener {
        void run() throws IOException;
    }
}
