package dev.linqfy.bigCasares.modules.shop;

import dev.linqfy.bigCasares.items.CustomItemRegistry;
import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShopCrashRecoveryTest {

    private static final class FakeGateway extends ShopEconomyGateway {
        final Map<UUID, Double> balances = new HashMap<>();
        boolean throwWithdraw;
        boolean throwDeposit;
        boolean denyDeposit;
        boolean denyWithdraw;

        FakeGateway() {
            super(null, null);
        }

        @Override
        public boolean has(Player player, double amount) {
            return balance(player) >= amount;
        }

        @Override
        public double balance(Player player) {
            return balances.getOrDefault(player.getUniqueId(), 0.0);
        }

        @Override
        public boolean withdraw(Player player, double amount) {
            if (throwWithdraw) {
                throw new IllegalStateException("vault timeout");
            }
            if (denyWithdraw || balance(player) < amount) {
                return false;
            }
            balances.put(player.getUniqueId(), balance(player) - amount);
            return true;
        }

        @Override
        public boolean deposit(Player player, double amount) {
            if (throwDeposit) {
                throw new IllegalStateException("vault timeout");
            }
            if (denyDeposit) {
                return false;
            }
            balances.put(player.getUniqueId(), balance(player) + amount);
            return true;
        }
    }

    private static ShopService service(Path file, FakeGateway gateway, AsyncPersistence persistence) {
        return new ShopService(
            new ShopItemResolver(new CustomItemRegistry()),
            gateway,
            player -> 0,
            null,
            new ShopTransactionStore(file, Logger.getAnonymousLogger()),
            persistence,
            Runnable::run
        );
    }

    @Test
    void interruptedBuyWithdrawPromotesToPaymentUncertainAndResolves(@TempDir Path dir) {
        Path file = dir.resolve("shop-transactions.yml");
        UUID playerId = UUID.randomUUID();
        FakeGateway gateway = new FakeGateway();
        ShopService initial = service(file, gateway, AsyncPersistence.direct());

        ShopTransaction withdrawing = initial.beginBuy(playerId, "stone", "item-bytes", 16, 120.0, "before");
        assertTrue(initial.hasPending(playerId));
        assertFalse(initial.ownsInventory(playerId));

        // Simulate restart before withdraw completed: WITHDRAWING -> PAYMENT_UNCERTAIN.
        ShopService restarted = service(file, gateway, AsyncPersistence.direct());
        ShopTransaction uncertain = restarted.pendingTransaction(playerId).orElseThrow();
        assertEquals(ShopTransaction.Phase.PAYMENT_UNCERTAIN, uncertain.phase());
        assertTrue(uncertain.needsAdminReview());
        assertThrows(IllegalStateException.class,
            () -> restarted.beginBuy(playerId, "dirt", "other", 1, 5.0, "b2"));

        // Admin confirms Vault DID charge player -> moves to DELIVERING_ITEMS and claims custody.
        assertTrue(restarted.resolveTransaction(playerId, true));
        ShopTransaction delivery = restarted.pendingTransaction(playerId).orElseThrow();
        assertEquals(ShopTransaction.Phase.DELIVERING_ITEMS, delivery.phase());
        assertTrue(restarted.ownsInventory(playerId));
        assertEquals(withdrawing.entryId(), delivery.entryId());
    }

    @Test
    void failedDepositMovesSellToReturningItemsAcrossRestart(@TempDir Path dir) {
        Path file = dir.resolve("shop-transactions.yml");
        UUID playerId = UUID.randomUUID();
        FakeGateway gateway = new FakeGateway();
        gateway.denyDeposit = true;
        Player player = fakePlayer(playerId, dir.resolve("world"), new ArrayList<>());
        ShopService initial = service(file, gateway, AsyncPersistence.direct());

        ShopTransaction sell = initial.beginSell(playerId, "diamond", "taken-bytes", 4, 400.0, "before");
        assertTrue(initial.ownsInventory(playerId));
        initial.recordSellTaken(playerId, sell.id(), "taken-bytes", "after");
        initial.markPayingSeller(playerId, sell.id());

        assertFalse(initial.completeSellPayout(player, sell.id()));
        ShopService restarted = service(file, gateway, AsyncPersistence.direct());
        ShopTransaction returning = restarted.pendingTransaction(playerId).orElseThrow();
        assertEquals(ShopTransaction.Phase.RETURNING_ITEMS, returning.phase());
        assertTrue(restarted.ownsInventory(playerId));

        restarted.recordDelivery(playerId, returning.id(), "returned-inv");
        restarted.finishDelivery(playerId, returning.id());
        assertFalse(restarted.hasPending(playerId));
        assertFalse(restarted.ownsInventory(playerId));
    }

    @Test
    void corruptTransactionStoreFailsClosedWithoutOverwriting(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("shop-transactions.yml");
        Files.writeString(file, "transactions:\n  broken: [invalid");
        ShopService shop = service(file, new FakeGateway(), AsyncPersistence.direct());

        assertTrue(shop.storageFaulted());
        assertThrows(IllegalStateException.class,
            () -> shop.beginBuy(UUID.randomUUID(), "stone", "item", 1, 10.0, "before"));
        assertEquals("transactions:\n  broken: [invalid", Files.readString(file));
    }

    @Test
    void recoversConfirmedTakingAndDeliveryReceiptsFromPlayerDataFile(@TempDir Path dir) throws Exception {
        UUID playerId = UUID.randomUUID();
        Path file = dir.resolve("shop-transactions.yml");
        Path worldFolder = dir.resolve("world");
        Path datFile = worldFolder.resolve("playerdata").resolve(playerId + ".dat");
        Files.createDirectories(datFile.getParent());

        FakeGateway gateway = new FakeGateway();
        try (AsyncPersistence persistence = new AsyncPersistence("shop-recovery-test")) {
            ShopService initial = service(file, gateway, persistence);
            ShopTransaction sell = initial.beginSell(playerId, "iron_ingot", "taken-items", 8, 80.0, "before");
            initial.recordSellTaken(playerId, sell.id(), "taken-items", "after");
            writeReceiptDat(datFile, "bigcasares:shop_take_receipt", sell.receiptId());

            List<String> messages = new ArrayList<>();
            Player player = fakePlayer(playerId, worldFolder, messages);
            initial.recover(player);
            persistence.drain(Duration.ofSeconds(5));

            assertFalse(initial.hasPending(playerId));
            assertEquals(80.0, gateway.balance(player));
            assertTrue(messages.stream().anyMatch(msg -> msg.contains("Vendiste")));
        }

        // Delivery receipt present in .dat retires DELIVERING_ITEMS cleanly without re-delivery.
        try (AsyncPersistence persistence = new AsyncPersistence("shop-delivery-test")) {
            gateway.balances.put(playerId, 500.0);
            ShopService initial = service(file, gateway, persistence);
            List<String> messages = new ArrayList<>();
            Player player = fakePlayer(playerId, worldFolder, messages);
            ShopTransaction buy = initial.beginBuy(playerId, "stone", "bought-items", 32, 64.0, "b");
            Optional<ShopTransaction> delivering = initial.executeBuyWithdraw(player, buy.id());
            assertTrue(delivering.isPresent());
            initial.recordDelivery(playerId, delivering.get().id(), "after");
            writeReceiptDat(datFile, "bigcasares:shop_delivery_receipt", delivering.get().receiptId());

            initial.recover(player);
            persistence.drain(Duration.ofSeconds(5));

            assertFalse(initial.hasPending(playerId));
            assertFalse(initial.ownsInventory(playerId));
            assertTrue(messages.stream().anyMatch(msg -> msg.contains("confirmó la entrega")));
        }

        // Delivery receipt missing from .dat despite inventoryAfter != null marks DELIVERY_UNCERTAIN.
        try (AsyncPersistence persistence = new AsyncPersistence("shop-uncertain-test")) {
            gateway.balances.put(playerId, 500.0);
            ShopService initial = service(file, gateway, persistence);
            List<String> messages = new ArrayList<>();
            Player player = fakePlayer(playerId, worldFolder, messages);
            ShopTransaction buy = initial.beginBuy(playerId, "emerald", "bought-items", 4, 200.0, "b");
            ShopTransaction delivering = initial.executeBuyWithdraw(player, buy.id()).orElseThrow();
            initial.recordDelivery(playerId, delivering.id(), "after-missing-dat");

            initial.recover(player);
            persistence.drain(Duration.ofSeconds(5));

            ShopTransaction uncertain = initial.pendingTransaction(playerId).orElseThrow();
            assertEquals(ShopTransaction.Phase.DELIVERY_UNCERTAIN, uncertain.phase());
            assertTrue(initial.ownsInventory(playerId));
            assertTrue(messages.stream().anyMatch(msg -> msg.contains("pendiente de revisión")));
        }
    }

    private static void writeReceiptDat(Path datFile, String key, String receipt) throws Exception {
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(datFile)))) {
            out.writeByte(8);
            out.writeUTF(key);
            out.writeUTF(receipt);
        }
    }

    private static Player fakePlayer(UUID playerId, Path worldFolder, List<String> messages) {
        World world = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
            (proxy, method, args) -> method.getName().equals("getWorldFolder") ? worldFolder.toFile() : null);
        Server server = (Server) Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[]{Server.class},
            (proxy, method, args) -> method.getName().equals("getWorlds") ? List.of(world) : null);
        PersistentDataContainer pdc = (PersistentDataContainer) Proxy.newProxyInstance(
            PersistentDataContainer.class.getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class},
            (proxy, method, args) -> null);
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> playerId;
                case "getName" -> "Shopper";
                case "isOnline" -> true;
                case "getServer" -> server;
                case "getPersistentDataContainer" -> pdc;
                case "sendMessage" -> {
                    if (args != null && args.length > 0 && args[0] != null) {
                        messages.add(String.valueOf(args[0]));
                    }
                    yield null;
                }
                default -> null;
            });
    }
}
