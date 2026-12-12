package dev.linqfy.bigCasares.modules.netheritequest;

import dev.linqfy.bigCasares.BigCasares;
import dev.linqfy.bigCasares.items.CustomItemRegistry;
import dev.linqfy.bigCasares.items.catalog.CustomItemCatalog;
import dev.linqfy.bigCasares.items.catalog.ItemCatalogLoader;
import dev.linqfy.bigCasares.items.catalog.ItemCatalogSeeder;
import dev.linqfy.bigCasares.modules.customcrossbow.CustomCrossbowChargeListener;
import dev.linqfy.bigCasares.modules.customcrossbow.EchoArrowConversionListener;
import dev.linqfy.bigCasares.modules.customcrossbow.EchoArrowItem;
import dev.linqfy.bigCasares.modules.inventorylimit.InventoryLimitService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.Crafter;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A boss soul is built on an echo shard. These checks run the features that spend, convert or drop echo shards and
 * assert that they leave souls alone.
 */
class BossSoulProtectionTest {

    @TempDir
    Path directory;

    private final BossSoulItem souls = new BossSoulItem(new NamespacedKey("bigcasares", "boss_soul"));
    private CustomItemRegistry registry;

    @BeforeEach
    void installServer() throws Exception {
        ItemFactory factory = proxy(ItemFactory.class, (method, args) -> switch (method.getName()) {
            case "getItemMeta" -> itemMeta();
            case "isApplicable" -> true;
            case "asMetaFor" -> args[0];
            default -> defaultValue(method.getReturnType());
        });
        setBukkitServer(proxy(Server.class, (method, args) ->
            method.getName().equals("getItemFactory") ? factory : defaultValue(method.getReturnType())));

        Field defaults = Class.forName("dev.linqfy.bigCasares.modules.items.ItemCatalogModule")
            .getDeclaredField("DEFAULT_FILES");
        defaults.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> files = (List<String>) defaults.get(null);
        Path items = directory.resolve("items");
        new ItemCatalogSeeder(files).seed(
            name -> getClass().getClassLoader().getResourceAsStream("content/items/" + name), items);
        CustomItemCatalog catalog = new ItemCatalogLoader().load(items);
        registry = new CustomItemRegistry();
        registry.installCatalog(catalog);
    }

    @AfterEach
    void removeServer() throws Exception {
        setBukkitServer(null);
    }

    @Test
    void echoArrowConversionKeepsSoulsInStorageAndOffhandButStillConvertsPlainShards() {
        ItemStack soul = souls.create("mutango", "Mutango", 1);
        ItemStack offhandSoul = souls.create("don-pollo", "Don Pollo", 1);
        FakeInventory inventory = new FakeInventory(soul, new ItemStack(Material.ECHO_SHARD, 2));
        inventory.offhand = offhandSoul;

        conversion(64).reconcile(inventory.player());

        assertSame(soul, inventory.storage[0]);
        assertSame(offhandSoul, inventory.offhand);
        assertEquals(Material.ARROW, inventory.storage[1].getType());
    }

    @Test
    void pickingUpASoulIsNotConvertedNorBlockedEvenWithAFullArrowQuota() {
        ItemStack soul = souls.create("mutango", "Mutango", 1);
        ItemStack[] onTheGround = {soul};
        Item dropped = proxy(Item.class, (method, args) -> {
            if (method.getName().equals("getItemStack")) return onTheGround[0];
            if (method.getName().equals("setItemStack")) onTheGround[0] = (ItemStack) args[0];
            return defaultValue(method.getReturnType());
        });
        EntityPickupItemEvent event = new EntityPickupItemEvent(new FakeInventory().player(), dropped, 0);

        conversion(0).onPickup(event);

        assertFalse(event.isCancelled());
        assertSame(soul, onTheGround[0]);
    }

    @Test
    void aSoulInTheOffhandDoesNotChargeTheCrossbow() {
        FakeInventory inventory = new FakeInventory();
        inventory.mainHand = new ItemStack(Material.CROSSBOW);
        inventory.offhand = souls.create("mutango", "Mutango", 1);

        CustomCrossbowChargeListener listener = new CustomCrossbowChargeListener(null, null, null, null, null);

        assertFalse(listener.tryStartLoading(inventory.player()));
    }

    @Test
    void soulsDoNotCountForTheEchoShardLimitSoTheyAreNeverTrimmed() {
        InventoryLimitService limits = new InventoryLimitService(Map.of(Material.ECHO_SHARD, 1));
        ItemStack soul = souls.create("mutango", "Mutango", 3);
        ItemStack[] contents = {new ItemStack(Material.ECHO_SHARD, 2), soul};

        assertEquals(2, limits.count(contents, Material.ECHO_SHARD));
        assertEquals(1, limits.trimOverflow(contents, Material.ECHO_SHARD));

        assertSame(soul, contents[1]);
        assertEquals(3, soul.getAmount());
        assertEquals(1, contents[0].getAmount());
        assertTrue(limits.countLimitedItemsInStack(soul).isEmpty());
    }

    @Test
    void aSoulIsNotAcceptedAsAVanillaEchoShardItemId() throws Exception {
        Method matches = BigCasares.class.getDeclaredMethod("matchesItemId", ItemStack.class, String.class);
        matches.setAccessible(true);
        Object plugin = allocate(BigCasares.class);

        assertEquals(false, matches.invoke(plugin, souls.create("mutango", "Mutango", 1), "minecraft:echo_shard"));
    }

    @Test
    void aSoulBlocksCraftingTableRecipes() throws Exception {
        ItemStack[] matrix = {new ItemStack(Material.IRON_INGOT), souls.create("mutango", "Mutango", 1)};
        ItemStack[] result = {new ItemStack(Material.RECOVERY_COMPASS)};
        CraftingInventory crafting = proxy(CraftingInventory.class, (method, args) -> {
            if (method.getName().equals("getMatrix")) return matrix;
            if (method.getName().equals("setResult")) result[0] = (ItemStack) args[0];
            return defaultValue(method.getReturnType());
        });
        InventoryView view = proxy(InventoryView.class, (method, args) -> defaultValue(method.getReturnType()));

        dispatch(new PrepareItemCraftEvent(crafting, view, false));

        assertNull(result[0]);
    }

    @Test
    void aSoulBlocksTheCrafterBlock() throws Exception {
        ItemStack[] matrix = {souls.create("mutango", "Mutango", 1)};
        Inventory inventory = proxy(Inventory.class, (method, args) ->
            method.getName().equals("getContents") ? matrix : defaultValue(method.getReturnType()));
        Crafter crafter = proxy(Crafter.class, (method, args) ->
            method.getName().equals("getInventory") ? inventory : defaultValue(method.getReturnType()));
        Block block = proxy(Block.class, (method, args) ->
            method.getName().equals("getState") ? crafter : defaultValue(method.getReturnType()));
        CrafterCraftEvent event = new CrafterCraftEvent(block, null, new ItemStack(Material.RECOVERY_COMPASS));

        dispatch(event);

        assertTrue(event.isCancelled());
    }

    @Test
    void aWinnerCanEarnTheSameBossSoulAgain() {
        UUID winner = UUID.randomUUID();
        NetheriteQuestBook book = new NetheriteQuestBook(NetheriteQuestSettings.defaults());
        Server offline = proxy(Server.class, (method, args) -> defaultValue(method.getReturnType()));
        NetheriteQuestRuntime runtime = new NetheriteQuestRuntime(offline, Logger.getAnonymousLogger(), book,
            new NetheriteQuestStore(directory.resolve("quests.yml")), souls, () -> 0L);

        runtime.awardBossSouls("mutango", "Mutango", List.of(winner));
        runtime.awardBossSouls("mutango", "Mutango", List.of(winner));

        assertEquals(2, book.view(winner).pendingSouls().get("mutango").amount());
    }

    private EchoArrowConversionListener conversion(int maxArrows) {
        return new EchoArrowConversionListener(
            new EchoArrowItem(registry, new NamespacedKey("bigcasares", "echo_arrow")), maxArrows, null);
    }

    /** Runs every handler the quest listener declares for this kind of event. */
    private static void dispatch(Event event) throws Exception {
        NetheriteQuestListener listener = new NetheriteQuestListener(null, false, 10.0, null);
        for (Method method : NetheriteQuestListener.class.getDeclaredMethods()) {
            if (method.isAnnotationPresent(EventHandler.class) && method.getParameterTypes()[0] == event.getClass()) {
                method.setAccessible(true);
                method.invoke(listener, event);
            }
        }
    }

    private static final class FakeInventory {
        private ItemStack[] storage;
        private ItemStack mainHand;
        private ItemStack offhand = new ItemStack(Material.STONE);

        FakeInventory(ItemStack... storage) {
            this.storage = storage;
        }

        Player player() {
            PlayerInventory inventory = proxy(PlayerInventory.class, (method, args) -> switch (method.getName()) {
                case "getStorageContents", "getContents" -> storage.clone();
                case "setStorageContents" -> {
                    storage = (ItemStack[]) args[0];
                    yield null;
                }
                case "setItem" -> {
                    storage[(int) args[0]] = (ItemStack) args[1];
                    yield null;
                }
                case "getItemInMainHand" -> mainHand;
                case "getItemInOffHand" -> offhand;
                case "setItemInOffHand" -> {
                    offhand = (ItemStack) args[0];
                    yield null;
                }
                default -> defaultValue(method.getReturnType());
            });
            return proxy(Player.class, (method, args) ->
                method.getName().equals("getInventory") ? inventory : defaultValue(method.getReturnType()));
        }
    }

    private static ItemMeta itemMeta() {
        Map<Object, Object> data = new HashMap<>();
        PersistentDataContainer container = proxy(PersistentDataContainer.class, (method, args) -> switch (method.getName()) {
            case "set" -> data.put(args[0], args[2]);
            case "get" -> data.get(args[0]);
            case "has" -> data.containsKey(args[0]);
            case "isEmpty" -> data.isEmpty();
            default -> defaultValue(method.getReturnType());
        });
        ItemMeta[] meta = new ItemMeta[1];
        meta[0] = proxy(ItemMeta.class, (method, args) -> switch (method.getName()) {
            case "getPersistentDataContainer" -> container;
            case "clone" -> meta[0];
            case "equals" -> args[0] == meta[0];
            default -> defaultValue(method.getReturnType());
        });
        return meta[0];
    }

    private static void setBukkitServer(Server server) throws Exception {
        Field field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true);
        field.set(null, server);
    }

    /** JavaPlugin cannot be constructed outside a server, so the method under test runs on a bare instance. */
    private static Object allocate(Class<?> type) throws Exception {
        Field field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        field.setAccessible(true);
        Object unsafe = field.get(null);
        return unsafe.getClass().getMethod("allocateInstance", Class.class).invoke(unsafe, type);
    }

    private interface Invocation {
        Object invoke(Method method, Object[] args) throws Throwable;
    }

    private static <T> T proxy(Class<T> type, Invocation invocation) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
            (instance, method, args) -> invocation.invoke(method, args == null ? new Object[0] : args)));
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) {
            return null;
        }
        return java.lang.reflect.Array.get(java.lang.reflect.Array.newInstance(type, 1), 0);
    }
}
