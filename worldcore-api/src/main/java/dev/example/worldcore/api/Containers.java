package dev.example.worldcore.api;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.inventory.Inventory;

/**
 * Knows whom chests, barrels and other containers belong to. Players own the ones they place, except in creative
 * and spectator mode. Chests that the world generated with loot belong to the place. This only tells whose a
 * container is; what may be done with it is up to your plugin. Main thread only.
 */
public interface Containers {

    /** Whom a container belongs to; empty if nobody knows, or the block is not a container. */
    Optional<ContainerOwner> owner(Block block);

    /**
     * Gives a container another owner. To do so while it is being placed, listen to {@code BlockPlaceEvent} at
     * {@code MONITOR} priority, where WorldCore has already noted the placer.
     *
     * @return whether the block is a container
     */
    boolean setOwner(Block block, ContainerOwner owner);

    /** Both halves of a double chest, which can have different owners, or just the block. */
    static List<Block> blocksOf(Inventory inventory, Block block) {
        if (inventory.getHolder(false) instanceof DoubleChest chest) {
            return Stream.of(chest.getLeftSide(false), chest.getRightSide(false))
                    .filter(Container.class::isInstance)
                    .map(half -> ((Container) half).getBlock())
                    .toList();
        }
        return List.of(block);
    }
}
