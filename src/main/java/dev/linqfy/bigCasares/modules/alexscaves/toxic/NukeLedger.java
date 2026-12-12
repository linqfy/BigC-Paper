package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.Arrays;

/**
 * The bombs of a world that are lit but have not blown up yet (primed, white screen or waiting for a free slot),
 * kept with the world: a bomb leaves the ledger when its crater starts or it is defused or put back, so a crash or a
 * shutdown in between finds it here at the next start and the bomb comes back, unlit, instead of being lost.
 * Positions are packed like Minecraft's block positions (26 bits x, 26 bits z, 12 bits y).
 */
final class NukeLedger {
    private NukeLedger() {
    }

    static long pack(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | (long) y & 0xFFFL;
    }

    static int x(long packed) {
        return (int) (packed >> 38);
    }

    static int y(long packed) {
        return (int) (packed << 52 >> 52);
    }

    static int z(long packed) {
        return (int) (packed << 26 >> 38);
    }

    static long[] with(long[] positions, long position) {
        for (long existing : positions) {
            if (existing == position) {
                return positions;
            }
        }
        long[] grown = Arrays.copyOf(positions, positions.length + 1);
        grown[positions.length] = position;
        return grown;
    }

    static long[] without(long[] positions, long position) {
        return Arrays.stream(positions).filter(existing -> existing != position).toArray();
    }

    static void add(Plugin plugin, World world, int x, int y, int z) {
        write(plugin, world, with(read(plugin, world), pack(x, y, z)));
    }

    static void remove(Plugin plugin, World world, int x, int y, int z) {
        write(plugin, world, without(read(plugin, world), pack(x, y, z)));
    }

    static long[] read(Plugin plugin, World world) {
        long[] stored = world.getPersistentDataContainer().get(key(plugin), PersistentDataType.LONG_ARRAY);
        return stored == null ? new long[0] : stored;
    }

    private static void write(Plugin plugin, World world, long[] positions) {
        PersistentDataContainer data = world.getPersistentDataContainer();
        if (positions.length == 0) {
            data.remove(key(plugin));
        } else {
            data.set(key(plugin), PersistentDataType.LONG_ARRAY, positions);
        }
    }

    private static NamespacedKey key(Plugin plugin) {
        return new NamespacedKey(plugin, "pending_nukes");
    }
}
