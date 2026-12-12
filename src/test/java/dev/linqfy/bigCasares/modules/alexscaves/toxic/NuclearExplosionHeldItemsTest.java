package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Furnace;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** What the crater empties before removing a block: a double chest only loses the half that is in the crater. */
class NuclearExplosionHeldItemsTest {
    private static final Inventory BOTH_HALVES = fake(Inventory.class, null, null);
    private static final Inventory THIS_HALF = fake(Inventory.class, null, null);

    @Test
    void aDoubleChestOnlyLosesItsOwnHalf() {
        Chest chest = fake(Chest.class, BOTH_HALVES, THIS_HALF);
        assertSame(THIS_HALF, NuclearExplosion.heldItems(chest));
    }

    @Test
    void otherContainersLoseTheirInventory() {
        Furnace furnace = fake(Furnace.class, BOTH_HALVES, null);
        assertSame(BOTH_HALVES, NuclearExplosion.heldItems(furnace));
    }

    @Test
    void aBlockWithoutItemsHasNothingToEmpty() {
        assertNull(NuclearExplosion.heldItems(fake(BlockState.class, null, null)));
    }

    /** A fake answering getInventory and getBlockInventory; anything else returns null. */
    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type, Inventory inventory, Inventory blockInventory) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> switch (method.getName()) {
            case "getInventory" -> inventory;
            case "getBlockInventory" -> blockInventory;
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            case "toString" -> type.getSimpleName();
            default -> null;
        });
    }
}
