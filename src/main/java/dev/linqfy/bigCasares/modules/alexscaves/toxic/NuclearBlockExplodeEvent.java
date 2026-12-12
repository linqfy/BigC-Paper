package dev.linqfy.bigCasares.modules.alexscaves.toxic;

import org.bukkit.ExplosionResult;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.event.block.BlockExplodeEvent;

import java.util.List;

/**
 * The {@link BlockExplodeEvent} of a piece of a nuclear crater: protections and other plugins see a normal block
 * explosion with no yield, and the module's own listener knows not to drop its blocks either.
 */
public final class NuclearBlockExplodeEvent extends BlockExplodeEvent {
    NuclearBlockExplodeEvent(Block origin, BlockState state, List<Block> blocks) {
        super(origin, state, blocks, 0.0F, ExplosionResult.DESTROY);
    }
}
