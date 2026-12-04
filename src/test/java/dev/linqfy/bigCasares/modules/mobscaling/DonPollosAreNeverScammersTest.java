package dev.linqfy.bigCasares.modules.mobscaling;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Don Pollos are villagers, so the villager "SCAMMER" mutation must never reach them. */
class DonPollosAreNeverScammersTest {

    private final Map<String, Object> data = new HashMap<>();
    private final List<String> villagerCalls = new ArrayList<>();

    @Test
    void aSpawningDonPolloIsNotScaledNorMutated() {
        data.put("bigcasares:don_pollo_variant", "gordito");
        MobScalingSettings settings = new MobScalingSettings(true, LocalDate.now().minusDays(10), 0.05, 1.1, 1.0,
            0.0, 0.0, 0.0, MobScalingSettings.DEFAULT_MAX_MULTIPLIER);
        MobScalingListener listener = new MobScalingListener(null, settings, null);
        Villager donPollo = villager();

        assertTrue(listener.isEventOrSystemMob(donPollo));
        listener.onCreatureSpawn(new CreatureSpawnEvent(donPollo, CreatureSpawnEvent.SpawnReason.CUSTOM));

        assertFalse(data.containsKey("bigcasares:mob_scaled"));
    }

    @Test
    void aDonPolloAlreadyMarkedAsScammerStopsBeingOneInsteadOfRobbing() throws Exception {
        data.put("bigcasares:don_pollo_variant", "fino");
        data.put("bigcasares:cursed_mutation", "SCAMMER");
        List<String> playerCalls = new ArrayList<>();
        Player player = proxy(Player.class, (method, args) -> {
            playerCalls.add(method.getName());
            return null;
        });
        PlayerInteractEntityEvent event = new PlayerInteractEntityEvent(player, villager(), EquipmentSlot.HAND);

        mutations().onPlayerInteractEntity(event);

        assertFalse(event.isCancelled(), "the Don Pollo menu must still receive the click");
        assertEquals(List.of(), playerCalls);
        assertFalse(villagerCalls.contains("remove"));
        assertFalse(data.containsKey("bigcasares:cursed_mutation"));
    }

    private Villager villager() {
        PersistentDataContainer container = proxy(PersistentDataContainer.class, (method, args) -> switch (method.getName()) {
            case "get" -> data.get(args[0].toString());
            case "has" -> data.containsKey(args[0].toString());
            case "set" -> data.put(args[0].toString(), args[2]);
            case "remove" -> data.remove(args[0].toString());
            default -> null;
        });
        return proxy(Villager.class, (method, args) -> {
            villagerCalls.add(method.getName());
            return method.getName().equals("getPersistentDataContainer") ? container : null;
        });
    }

    /** The constructor starts scheduler tasks, so the handler runs on a bare instance with just its key. */
    private static MobScalingMutations mutations() throws Exception {
        Field unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Object unsafe = unsafeField.get(null);
        MobScalingMutations mutations = (MobScalingMutations) unsafe.getClass()
            .getMethod("allocateInstance", Class.class).invoke(unsafe, MobScalingMutations.class);
        Field key = MobScalingMutations.class.getDeclaredField("mutationKey");
        key.setAccessible(true);
        key.set(mutations, new NamespacedKey("bigcasares", "cursed_mutation"));
        return mutations;
    }

    private interface Invocation {
        Object invoke(Method method, Object[] args);
    }

    private static <T> T proxy(Class<T> type, Invocation invocation) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
            (instance, method, args) -> switch (method.getName()) {
                case "hashCode" -> System.identityHashCode(instance);
                case "equals" -> instance == args[0];
                default -> {
                    Object result = invocation.invoke(method, args == null ? new Object[0] : args);
                    yield result == null && method.getReturnType() == boolean.class ? Boolean.FALSE : result;
                }
            }));
    }
}
