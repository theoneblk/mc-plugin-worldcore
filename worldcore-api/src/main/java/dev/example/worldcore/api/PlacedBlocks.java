package dev.example.worldcore.api;

import java.util.Set;
import org.bukkit.Chunk;
import org.bukkit.block.Block;

/**
 * Tells blocks that players placed from natural ones. WorldCore remembers only the blocks that some plugin asked
 * for with {@link Namespace#rememberPlaced}. It follows pistons, and forgets a block that is broken, burned or
 * blown up once every listener of that event has run, so at any priority you still see what the block was.
 * Main thread only.
 */
public interface PlacedBlocks {

    /** Whether a player is known to have placed the block. */
    boolean isPlaced(Block block);

    /** The blocks in a chunk that players are known to have placed. */
    Set<Block> in(Chunk chunk);
}
