package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import org.bukkit.World;
import org.bukkit.plugin.Plugin;

/**
 * The chunks the nuclear bombs keep loaded: a primed bomb its own, an explosion its crater's. A plugin has one
 * ticket per chunk, so bombs and explosions share these counted holds ({@link ChunkHolds}).
 */
final class NukeTickets {
    private static final ChunkHolds<Held> HOLDS = new ChunkHolds<>();

    record Held(World world, int x, int z) {
    }

    private NukeTickets() {
    }

    /** Holds a chunk. Call it only for a loaded chunk: a ticket on an unloaded one loads it on the main thread. */
    static Held hold(Plugin plugin, World world, int x, int z) {
        Held held = new Held(world, x, z);
        HOLDS.hold(held, () -> world.addPluginChunkTicket(x, z, plugin));
        return held;
    }

    static void release(Plugin plugin, Held held) {
        HOLDS.release(held, () -> held.world().removePluginChunkTicket(held.x(), held.z(), plugin));
    }
}
