package dev.linqfy.bigCasares.modules.auctionhouse;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The real controller, service and chest menus with two players watching the same lot: a refused bid redraws only the
 * bidder's screen, an accepted one redraws everyone's through the auction's event. A redraw is counted where
 * {@link LiveAuctionMenus#refresh} starts, reading that player's open inventory.
 */
class LiveAuctionControllerTest {
    private static final UUID ADMIN = UUID.fromString("00000000-0000-0000-0000-00000000000a");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-08T21:00:00Z"));
    private final Map<UUID, Long> balances = new HashMap<>();
    private final Map<String, List<String>> actionBars = new HashMap<>();
    private final Watcher ana = new Watcher("Ana", UUID.fromString("00000000-0000-0000-0000-000000000001"));
    private final Watcher beto = new Watcher("Beto", UUID.fromString("00000000-0000-0000-0000-000000000002"));
    private Server previous;
    private LiveAuctionController controller;

    @BeforeEach
    void setUp() throws Exception {
        previous = Bukkit.getServer();
        setBukkitServer(server());
        balances.put(ana.id, 5_000L);
        balances.put(beto.id, 5_000L);
        LiveAuctionService<ItemStack> service = new LiveAuctionService<>(new LiveAuctionSettings(Duration.ofSeconds(10),
            Duration.ofSeconds(60), Duration.ofSeconds(15), Duration.ofSeconds(5), 5, 10, 100_000, true, List.of()),
            bank(), new MemoryStore(), (player, item) -> { }, clock, null);
        service.addLot(ADMIN, "Admin", new ItemStack(Material.DIAMOND), 100);
        service.open();
        clock.now = clock.now.plusSeconds(10);
        service.tick();
        assertEquals(LiveAuctionService.State.BIDDING, service.state());
        // Built once the lot is on the block: only the bids below reach its listener.
        controller = new LiveAuctionController(Bukkit.getServer(), service, new LiveAuctionMenus(service, bank(), clock),
            null, clock, ZoneOffset.UTC, new NamespacedKey("bigcasares", "test_deposit"),
            (player, message) -> actionBars.computeIfAbsent(player.getName(), name -> new ArrayList<>())
                .add(((TextComponent) message).content()));
    }

    @AfterEach
    void restoreServer() throws Exception {
        setBukkitServer(previous);
    }

    @Test
    void aRefusedBidRedrawsOnlyTheBiddersScreen() {
        assertFalse(controller.bid(ana.player, 50, -1));
        assertEquals(1, ana.redraws, "the bidder sees the minimum again");
        assertEquals(0, beto.redraws, "nothing changed for the other spectator");
        assertEquals(List.of("La puja mínima es $100."), actionBars.get("Ana"));

        assertFalse(controller.bid(beto.player, 100_001, -1));
        assertEquals(1, ana.redraws);
        assertEquals(1, beto.redraws);
    }

    @Test
    void anAcceptedBidRedrawsEverySpectatorThroughTheAuctionsEvent() {
        // Beto joins the event with a bid that is refused, so he hears about the next one.
        assertFalse(controller.bid(beto.player, 1, -1));
        ana.redraws = beto.redraws = 0;

        assertTrue(controller.bid(ana.player, 100, -1));
        assertEquals(1, ana.redraws);
        assertEquals(1, beto.redraws, "the other spectator sees the new leading bid");
        assertEquals("Pujaste $100. Se cobra solo si ganás.", actionBars.get("Ana").getLast());
        assertTrue(actionBars.get("Beto").getLast().startsWith("Ana pujó $100 por "), actionBars.get("Beto").toString());
    }

    /** A player watching the lot: counts how often its screen is redrawn. */
    private static final class Watcher {
        final String name;
        final UUID id;
        int redraws;
        final Player player;

        Watcher(String name, UUID id) {
            this.name = name;
            this.id = id;
            Inventory notAnAuction = proxy(Inventory.class, (method, args) -> null);
            InventoryView view = proxy(InventoryView.class, (method, args) ->
                method.getName().equals("getTopInventory") ? notAnAuction : null);
            this.player = proxy(Player.class, (method, args) -> switch (method.getName()) {
                case "getName" -> name;
                case "getUniqueId" -> id;
                case "hasPermission", "isOnline" -> true;
                case "getOpenInventory" -> {
                    redraws++;
                    yield view;
                }
                case "hashCode" -> id.hashCode();
                case "equals" -> args[0] instanceof Player other && id.equals(other.getUniqueId());
                default -> throw new UnsupportedOperationException(method.getName());
            });
        }
    }

    private Server server() {
        ItemFactory items = proxy(ItemFactory.class, (method, args) -> null);
        return proxy(Server.class, (method, args) -> switch (method.getName()) {
            case "getOnlinePlayers" -> List.of(ana.player, beto.player);
            case "getPlayer" -> args[0].equals(ana.id) ? ana.player : args[0].equals(beto.id) ? beto.player : null;
            case "getPlayerExact" -> args[0].equals("Ana") ? ana.player : args[0].equals("Beto") ? beto.player : null;
            case "getItemFactory" -> items;
            case "getLogger" -> Logger.getAnonymousLogger();
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private AuctionBank bank() {
        return new AuctionBank() {
            @Override
            public long balance(UUID player) {
                return balances.getOrDefault(player, 0L);
            }

            @Override
            public boolean withdraw(UUID player, long amount) {
                if (balance(player) < amount) return false;
                balances.put(player, balance(player) - amount);
                return true;
            }

            @Override
            public boolean deposit(UUID player, long amount) {
                balances.put(player, balance(player) + amount);
                return true;
            }
        };
    }

    private static void setBukkitServer(Server value) throws Exception {
        // Bukkit.setServer only accepts a server once per JVM, so the field is set directly and restored after the test.
        Field field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true);
        field.set(null, value);
    }

    private interface Handler {
        Object invoke(java.lang.reflect.Method method, Object[] args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Handler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
            (instance, method, args) -> handler.invoke(method, args));
    }

    private static final class MemoryStore implements LiveAuctionStore<ItemStack> {
        private Snapshot<ItemStack> saved = Snapshot.empty();

        @Override
        public Snapshot<ItemStack> load() {
            return saved;
        }

        @Override
        public void save(Snapshot<ItemStack> snapshot) {
            saved = snapshot;
        }
    }

    private static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
