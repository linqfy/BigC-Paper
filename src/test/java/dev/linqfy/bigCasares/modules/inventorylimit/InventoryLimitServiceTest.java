package dev.linqfy.bigCasares.modules.inventorylimit;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryLimitServiceTest {

    @Test
    void computesExactOverflow() {
        InventoryLimitService service = new InventoryLimitService(Map.of(Material.TOTEM_OF_UNDYING, 3));
        ItemStack[] contents = {
            new ItemStack(Material.TOTEM_OF_UNDYING, 2),
            new ItemStack(Material.TOTEM_OF_UNDYING, 3)
        };

        assertEquals(2, service.overflow(contents, Material.TOTEM_OF_UNDYING));
    }

    @Test
    void trimsExactOverflow() {
        InventoryLimitService service = new InventoryLimitService(Map.of(Material.TOTEM_OF_UNDYING, 3));
        ItemStack[] contents = {
            new ItemStack(Material.TOTEM_OF_UNDYING, 2),
            new ItemStack(Material.TOTEM_OF_UNDYING, 3),
            new ItemStack(Material.DIRT, 64)
        };

        int removed = service.trimOverflow(contents, Material.TOTEM_OF_UNDYING);

        assertEquals(2, removed);
        assertEquals(3, service.count(contents, Material.TOTEM_OF_UNDYING));
        assertEquals(Material.DIRT, contents[2].getType());
    }

    @Test
    void canAcceptOnlyWithinRemainingHeadroom() {
        InventoryLimitService service = new InventoryLimitService(Map.of(Material.TOTEM_OF_UNDYING, 3));
        ItemStack[] contents = {
            new ItemStack(Material.TOTEM_OF_UNDYING, 2)
        };

        assertTrue(service.canAccept(contents, Material.TOTEM_OF_UNDYING, 1));
        assertFalse(service.canAccept(contents, Material.TOTEM_OF_UNDYING, 2));
    }

    @Test
    void rawEchoShardsAreLimitedToEight() throws Exception {
        InventoryLimitService service = new InventoryLimitService(Map.of(Material.ECHO_SHARD, 8));
        ItemStack[] contents = {
            new ItemStack(Material.ECHO_SHARD, 7)
        };

        // telling a plain echo shard from a boss soul reads the item meta, which needs an item factory
        Field server = Bukkit.class.getDeclaredField("server");
        server.setAccessible(true);
        Object previous = server.get(null);
        server.set(null, serverWithoutItemMeta());
        try {
            assertTrue(service.canAccept(contents, Material.ECHO_SHARD, 1));
            assertFalse(service.canAccept(contents, Material.ECHO_SHARD, 2));
        } finally {
            server.set(null, previous);
        }
    }

    /** Every stack is a plain one: the factory says its meta equals the empty meta. */
    private static Server serverWithoutItemMeta() {
        ItemFactory factory = (ItemFactory) Proxy.newProxyInstance(ItemFactory.class.getClassLoader(),
            new Class<?>[] {ItemFactory.class}, (proxy, method, args) -> method.getName().equals("equals") ? true : null);
        return (Server) Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[] {Server.class},
            (proxy, method, args) -> method.getName().equals("getItemFactory") ? factory : null);
    }

    @Test
    void chargedCrossbowPolicyCountsOnlyEchoChargedCrossbows() {
        EchoChargedCrossbowLimitPolicy policy = new EchoChargedCrossbowLimitPolicy(3);

        assertEquals(1, policy.overflow(4));
        assertEquals(0, policy.overflow(3));
        assertTrue(policy.canAccept(2, 1));
        assertFalse(policy.canAccept(3, 1));
    }
}
