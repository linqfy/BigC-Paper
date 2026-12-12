package dev.linqfy.bigCasares.modules.netheritequest;

import dev.linqfy.bigCasares.module.runtime.ItemTransferPolicy;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.SmithingInventory;
import org.bukkit.inventory.SmithingRecipe;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NetheriteSoulboundArmorTest {

    @TempDir
    Path directory;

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
    }

    @AfterEach
    void removeServer() throws Exception {
        setBukkitServer(null);
    }

    @Test
    void questArmorIsCursedAndBoundToItsOwner() {
        UUID owner = UUID.randomUUID();
        ItemStack armor = SoulboundArmor.bind(new ItemStack(Material.NETHERITE_HELMET),
            "§5" + ArmorQuestPiece.HELMET.cursedName(), owner, "Steve");

        assertEquals("§5Casco Maldito de Netherita", armor.getItemMeta().getDisplayName());
        assertTrue(SoulboundArmor.isSoulbound(armor));
        assertEquals(owner, SoulboundArmor.ownerOf(armor).orElseThrow());
        assertFalse(ItemTransferPolicy.canTrade(armor));
        assertTrue(ItemTransferPolicy.canTrade(new ItemStack(Material.NETHERITE_HELMET)));
    }

    @Test
    void everyQuestPieceUsesItsCursedSpanishName() {
        assertEquals("Casco Maldito de Netherita", ArmorQuestPiece.HELMET.cursedName());
        assertEquals("Peto Maldito de Netherita", ArmorQuestPiece.CHESTPLATE.cursedName());
        assertEquals("Pantalones Malditos de Netherita", ArmorQuestPiece.LEGGINGS.cursedName());
        assertEquals("Botas Malditas de Netherita", ArmorQuestPiece.BOOTS.cursedName());
    }

    @Test
    void soulboundArmorCannotBeDropped() {
        SoulboundArmorListener listener = new SoulboundArmorListener();
        ItemStack bound = boundArmor();
        PlayerDropItemEvent event = new PlayerDropItemEvent(player(UUID.randomUUID()), item(bound));

        listener.onDrop(event);

        assertTrue(event.isCancelled());
    }

    @Test
    void onlyTheOwnerCanPickUpSoulboundArmor() {
        SoulboundArmorListener listener = new SoulboundArmorListener();
        UUID owner = UUID.randomUUID();
        ItemStack bound = boundArmor(owner);

        EntityPickupItemEvent other = new EntityPickupItemEvent(
            player(UUID.randomUUID()), item(bound), 0);
        listener.onPickup(other);
        assertTrue(other.isCancelled());

        EntityPickupItemEvent own = new EntityPickupItemEvent(player(owner), item(bound), 0);
        listener.onPickup(own);
        assertFalse(own.isCancelled());
    }

    @Test
    void soulboundArmorCannotBePlacedInAContainer() {
        SoulboundArmorListener listener = new SoulboundArmorListener();
        ItemStack bound = boundArmor();
        InventoryView view = containerView();

        InventoryClickEvent place = click(view, 0, InventoryAction.PLACE_ALL, bound, null);
        assertFalse(place.getClickedInventory() instanceof PlayerInventory);
        assertTrue(SoulboundArmor.isSoulbound(place.getCursor()));
        listener.onInventoryClick(place);
        assertTrue(place.isCancelled());

        InventoryClickEvent shift = click(view, 27, InventoryAction.MOVE_TO_OTHER_INVENTORY, null, bound);
        listener.onInventoryClick(shift);
        assertTrue(shift.isCancelled());
    }

    @Test
    void offhandSwapsIntoContainersRespectSoulbinding() {
        SoulboundArmorListener listener = new SoulboundArmorListener();
        UUID owner = UUID.randomUUID();
        InventoryClickEvent bound = new InventoryClickEvent(containerView(owner, boundArmor(owner)),
            InventoryType.SlotType.CONTAINER, 0, ClickType.SWAP_OFFHAND, InventoryAction.HOTBAR_SWAP);
        InventoryClickEvent ordinary = new InventoryClickEvent(containerView(owner, new ItemStack(Material.SHIELD)),
            InventoryType.SlotType.CONTAINER, 0, ClickType.SWAP_OFFHAND, InventoryAction.HOTBAR_SWAP);

        listener.onInventoryClick(bound);
        listener.onInventoryClick(ordinary);

        assertTrue(bound.isCancelled());
        assertFalse(ordinary.isCancelled());
    }

    @Test
    void soulboundArmorCanBePutInASmithingTableToTrimIt() {
        SoulboundArmorListener listener = new SoulboundArmorListener();
        ItemStack bound = boundArmor();
        InventoryView view = workstationView();

        InventoryClickEvent place = click(view, 0, InventoryAction.PLACE_ALL, bound, null);
        listener.onInventoryClick(place);
        assertFalse(place.isCancelled());

        InventoryClickEvent shift = click(view, 27, InventoryAction.MOVE_TO_OTHER_INVENTORY, null, bound);
        listener.onInventoryClick(shift);
        assertFalse(shift.isCancelled());
    }

    @Test
    void soulboundArmorCanBeMovedInsideThePlayerInventory() {
        SoulboundArmorListener listener = new SoulboundArmorListener();
        ItemStack bound = boundArmor();

        InventoryClickEvent click = click(containerView(), 28, InventoryAction.PICKUP_ALL, null, bound);
        listener.onInventoryClick(click);

        assertFalse(click.isCancelled());
    }

    @Test
    void anotherPlayerCannotTakeSoulboundArmorOutOfAContainer() {
        SoulboundArmorListener listener = new SoulboundArmorListener();
        ItemStack bound = boundArmor(UUID.randomUUID());

        InventoryClickEvent click = click(containerView(UUID.randomUUID()), 0, InventoryAction.PICKUP_ALL, null, bound);
        listener.onInventoryClick(click);

        assertTrue(click.isCancelled());
    }

    @Test
    void soulboundArmorCannotBeMovedByHoppersOrDraggedIntoContainers() {
        SoulboundArmorListener listener = new SoulboundArmorListener();
        ItemStack bound = boundArmor();
        InventoryView view = containerView();

        InventoryMoveItemEvent move = new InventoryMoveItemEvent(
            view.getTopInventory(), bound, view.getBottomInventory(), true);
        listener.onMove(move);
        assertTrue(move.isCancelled());

        InventoryDragEvent drag = new InventoryDragEvent(
            view, bound, bound, false, Map.of(0, bound));
        listener.onDrag(drag);
        assertTrue(drag.isCancelled());
    }

    @Test
    void soulboundArmorCannotBePutOnAnArmorStand() {
        SoulboundArmorListener listener = new SoulboundArmorListener();
        ItemStack bound = boundArmor();
        ArmorStand stand = proxy(ArmorStand.class, (method, args) -> defaultValue(method.getReturnType()));
        PlayerInventory inventory = proxy(PlayerInventory.class, (method, args) ->
            method.getName().equals("getItem") && args[0] == EquipmentSlot.HAND
                ? bound : defaultValue(method.getReturnType()));
        Player player = player(UUID.randomUUID(), inventory);

        PlayerInteractEntityEvent event = new PlayerInteractEntityEvent(player, stand, EquipmentSlot.HAND);
        listener.onInteractEntity(event);

        assertTrue(event.isCancelled());
    }

    @Test
    void netheriteArmorCanBeTrimmedButNotUpgradedFromDiamonds() {
        NetheriteQuestListener listener = new NetheriteQuestListener(null, true, 10.0, null);
        ItemStack result = new ItemStack(Material.NETHERITE_CHESTPLATE);

        PrepareSmithingEvent trim = smithing(trimRecipe(), result, boundArmor());
        listener.onSmithing(trim);
        assertNotNull(trim.getResult(), "trimming netherite armor must be allowed");

        PrepareSmithingEvent upgrade = smithing(transform("minecraft", Material.NETHERITE_CHESTPLATE), result,
            new ItemStack(Material.DIAMOND_CHESTPLATE));
        listener.onSmithing(upgrade);
        assertNull(upgrade.getResult(), "diamond to netherite armor must stay blocked");

        PrepareSmithingEvent custom = smithing(transform("bigcasares", Material.NETHERITE_CHESTPLATE), result,
            new ItemStack(Material.DIAMOND_CHESTPLATE));
        listener.onSmithing(custom);
        assertNull(custom.getResult(), "no transform from non-netherite armor may create netherite armor");

        PrepareSmithingEvent siftite = smithing(transform("bigcasares", Material.NETHERITE_CHESTPLATE), result,
            new ItemStack(Material.NETHERITE_CHESTPLATE));
        listener.onSmithing(siftite);
        assertNotNull(siftite.getResult(), "netherite-based transforms must stay allowed");
    }

    @Test
    void netheriteToolsStillUpgradeFromDiamonds() {
        NetheriteQuestListener listener = new NetheriteQuestListener(null, true, 10.0, null);
        PrepareSmithingEvent event = smithing(
            transform("minecraft", Material.NETHERITE_SWORD), new ItemStack(Material.NETHERITE_SWORD),
            new ItemStack(Material.DIAMOND_SWORD));

        listener.onSmithing(event);

        assertNotNull(event.getResult());
    }

    @Test
    void netheriteArmorCannotBeCraftedInACraftingTable() {
        NetheriteQuestListener listener = new NetheriteQuestListener(null, true, 10.0, null);
        ItemStack[] result = {new ItemStack(Material.NETHERITE_CHESTPLATE)};
        CraftingInventory crafting = proxy(CraftingInventory.class, (method, args) -> switch (method.getName()) {
            case "getResult" -> result[0];
            case "setResult" -> {
                result[0] = (ItemStack) args[0];
                yield null;
            }
            case "getMatrix" -> new ItemStack[9];
            default -> defaultValue(method.getReturnType());
        });
        InventoryView view = proxy(InventoryView.class, (method, args) ->
            defaultValue(method.getReturnType()));

        listener.onPrepareCraft(new PrepareItemCraftEvent(crafting, view, false));

        assertNull(result[0]);
    }

    @Test
    void netheriteArmorCannotBeCraftedByACrafter() {
        NetheriteQuestListener listener = new NetheriteQuestListener(null, true, 10.0, null);
        Block block = proxy(Block.class, (method, args) -> defaultValue(method.getReturnType()));
        CrafterCraftEvent event = new CrafterCraftEvent(block, null,
            new ItemStack(Material.NETHERITE_CHESTPLATE));

        listener.onCrafterCraft(event);

        assertTrue(event.isCancelled());
    }

    @Test
    void smithingKeepsTheSoulboundOwner() {
        UUID owner = UUID.randomUUID();
        ItemStack base = boundArmor(owner);
        ItemStack result = new ItemStack(Material.NETHERITE_CHESTPLATE);
        PrepareSmithingEvent event = smithing(trimRecipe(), result, base);

        new SoulboundArmorListener().onSmithing(event);

        assertTrue(SoulboundArmor.isSoulbound(event.getResult()));
        assertEquals(owner, SoulboundArmor.ownerOf(event.getResult()).orElseThrow());
    }

    @Test
    void anvilAndGrindstoneKeepTheSoulboundOwner() {
        UUID owner = UUID.randomUUID();
        ItemStack base = boundArmor(owner);
        SoulboundArmorListener listener = new SoulboundArmorListener();

        ItemStack anvilResult = new ItemStack(Material.NETHERITE_HELMET);
        PrepareAnvilEvent anvil = new PrepareAnvilEvent(anvilView(base), anvilResult);
        listener.onAnvil(anvil);
        assertTrue(SoulboundArmor.isSoulbound(anvil.getResult()));
        assertEquals(owner, SoulboundArmor.ownerOf(anvil.getResult()).orElseThrow());

        ItemStack grindstoneResult = new ItemStack(Material.NETHERITE_HELMET);
        PrepareGrindstoneEvent grindstone = new PrepareGrindstoneEvent(grindstoneView(base), grindstoneResult);
        listener.onGrindstone(grindstone);
        assertTrue(SoulboundArmor.isSoulbound(grindstone.getResult()));
        assertEquals(owner, SoulboundArmor.ownerOf(grindstone.getResult()).orElseThrow());
    }

    private static ItemStack boundArmor() {
        return boundArmor(UUID.randomUUID());
    }

    private static ItemStack boundArmor(UUID owner) {
        return SoulboundArmor.bind(new ItemStack(Material.NETHERITE_HELMET),
            "§5Casco Maldito de Netherita", owner, "Steve");
    }

    private static SmithingRecipe trimRecipe() {
        return new SmithingRecipe(
            new NamespacedKey("minecraft", "sentry_armor_trim_smithing_template"),
            new ItemStack(Material.NETHERITE_CHESTPLATE),
            choice(), choice());
    }

    private static SmithingTransformRecipe transform(String namespace, Material result) {
        return new SmithingTransformRecipe(
            new NamespacedKey(namespace, "upgrade"),
            new ItemStack(result),
            choice(), choice(), choice());
    }

    private static RecipeChoice choice() {
        return proxy(RecipeChoice.class, (method, args) -> defaultValue(method.getReturnType()));
    }

    private static PrepareSmithingEvent smithing(
        org.bukkit.inventory.Recipe recipe, ItemStack result, ItemStack base
    ) {
        SmithingInventory inventory = proxy(SmithingInventory.class, (method, args) -> switch (method.getName()) {
            case "getRecipe" -> recipe;
            case "getItem" -> (Integer) args[0] == 1 ? base : null;
            default -> defaultValue(method.getReturnType());
        });
        InventoryView view = proxy(InventoryView.class, (method, args) ->
            method.getName().equals("getTopInventory") ? inventory : defaultValue(method.getReturnType()));
        return new PrepareSmithingEvent(view, result);
    }

    private static InventoryView containerView() {
        return containerView(UUID.randomUUID());
    }

    private static InventoryView containerView(UUID viewer) {
        return containerView(viewer, null);
    }

    private static InventoryView containerView(UUID viewer, ItemStack offhand) {
        Inventory chest = proxy(Inventory.class, (method, args) -> switch (method.getName()) {
            case "getSize" -> 27;
            default -> defaultValue(method.getReturnType());
        });
        return view(chest, viewer, offhand);
    }

    private static InventoryView workstationView() {
        SmithingInventory smithing = proxy(SmithingInventory.class, (method, args) -> switch (method.getName()) {
            case "getSize" -> 3;
            default -> defaultValue(method.getReturnType());
        });
        return view(smithing, UUID.randomUUID(), null);
    }

    private static InventoryView view(Inventory top, UUID viewer, ItemStack offhand) {
        PlayerInventory player = proxy(PlayerInventory.class, (method, args) -> switch (method.getName()) {
            case "getSize" -> 36;
            case "getItemInOffHand" -> offhand;
            default -> defaultValue(method.getReturnType());
        });
        int topSize = top.getSize();
        ItemStack[] cursor = {null};
        Map<Integer, ItemStack> slots = new HashMap<>();
        return proxy(InventoryView.class, (method, args) -> switch (method.getName()) {
            case "getTopInventory" -> top;
            case "getBottomInventory" -> player;
            case "getPlayer" -> player(viewer, player);
            case "getInventory" -> ((Integer) args[0]) < topSize ? top : player;
            case "getCursor" -> cursor[0];
            case "setCursor" -> {
                cursor[0] = (ItemStack) args[0];
                yield null;
            }
            case "getItem" -> slots.get((Integer) args[0]);
            case "setItem" -> {
                slots.put((Integer) args[0], (ItemStack) args[1]);
                yield null;
            }
            default -> defaultValue(method.getReturnType());
        });
    }

    private static InventoryClickEvent click(
        InventoryView view, int rawSlot, InventoryAction action, ItemStack cursor, ItemStack current
    ) {
        InventoryClickEvent event = new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, rawSlot,
            ClickType.LEFT, action);
        event.setCursor(cursor);
        event.setCurrentItem(current);
        return event;
    }

    private static AnvilView anvilView(ItemStack first) {
        AnvilInventory inventory = proxy(AnvilInventory.class, (method, args) -> switch (method.getName()) {
            case "getItem" -> (Integer) args[0] == 0 ? first : null;
            case "getSize" -> 3;
            default -> defaultValue(method.getReturnType());
        });
        return proxy(AnvilView.class, (method, args) ->
            method.getName().equals("getTopInventory") ? inventory : defaultValue(method.getReturnType()));
    }

    private static InventoryView grindstoneView(ItemStack first) {
        GrindstoneInventory inventory = proxy(GrindstoneInventory.class, (method, args) -> switch (method.getName()) {
            case "getItem" -> (Integer) args[0] == 0 ? first : null;
            case "getSize" -> 3;
            default -> defaultValue(method.getReturnType());
        });
        return proxy(InventoryView.class, (method, args) ->
            method.getName().equals("getTopInventory") ? inventory : defaultValue(method.getReturnType()));
    }

    private static Player player(UUID id) {
        PlayerInventory inventory = proxy(PlayerInventory.class, (method, args) ->
            defaultValue(method.getReturnType()));
        return player(id, inventory);
    }

    private static Player player(UUID id, PlayerInventory inventory) {
        return proxy(Player.class, (method, args) -> switch (method.getName()) {
            case "getUniqueId" -> id;
            case "getName" -> "Steve";
            case "getInventory" -> inventory;
            default -> defaultValue(method.getReturnType());
        });
    }

    private static Item item(ItemStack stack) {
        ItemStack[] holder = {stack};
        return proxy(Item.class, (method, args) -> switch (method.getName()) {
            case "getItemStack" -> holder[0];
            case "setItemStack" -> {
                holder[0] = (ItemStack) args[0];
                yield null;
            }
            default -> defaultValue(method.getReturnType());
        });
    }

    private static ItemMeta itemMeta() {
        MetaState state = new MetaState();
        return meta(state);
    }

    private static ItemMeta meta(MetaState state) {
        return proxy(ItemMeta.class, (method, args) -> switch (method.getName()) {
            case "getPersistentDataContainer" -> container(state);
            case "setDisplayName" -> {
                state.displayName = (String) args[0];
                yield null;
            }
            case "getDisplayName" -> state.displayName;
            case "setLore" -> {
                @SuppressWarnings("unchecked")
                List<String> lore = (List<String>) args[0];
                state.lore = lore == null ? new ArrayList<>() : new ArrayList<>(lore);
                yield null;
            }
            case "getLore" -> state.lore;
            case "addEnchant" -> true;
            case "clone" -> meta(state.copy());
            case "hashCode" -> System.identityHashCode(state);
            default -> defaultValue(method.getReturnType());
        });
    }

    private static PersistentDataContainer container(MetaState state) {
        return proxy(PersistentDataContainer.class, (method, args) -> switch (method.getName()) {
            case "set" -> {
                state.data.put(args[0], args[2]);
                yield null;
            }
            case "get" -> state.data.get(args[0]);
            case "has" -> state.data.containsKey(args[0]);
            case "remove" -> state.data.remove(args[0]);
            case "isEmpty" -> state.data.isEmpty();
            default -> defaultValue(method.getReturnType());
        });
    }

    private static final class MetaState {
        private String displayName;
        private List<String> lore = new ArrayList<>();
        private final Map<Object, Object> data = new HashMap<>();

        private MetaState copy() {
            MetaState copy = new MetaState();
            copy.displayName = displayName;
            copy.lore = new ArrayList<>(lore);
            copy.data.putAll(data);
            return copy;
        }
    }

    private static void setBukkitServer(Server server) throws Exception {
        Field field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true);
        field.set(null, server);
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
