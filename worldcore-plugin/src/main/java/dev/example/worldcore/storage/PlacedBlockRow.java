package dev.example.worldcore.storage;

import java.util.Objects;
import java.util.UUID;

/**
 * A block that a player placed.
 *
 * @param world the world's UUID
 * @param x the block x
 * @param y the block y
 * @param z the block z
 */
public record PlacedBlockRow(UUID world, int x, int y, int z) {

    /**
     * Checks the row.
     *
     * @throws NullPointerException if the world is null
     */
    public PlacedBlockRow {
        Objects.requireNonNull(world, "world");
    }
}
