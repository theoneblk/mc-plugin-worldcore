package dev.example.worldcore.storage;

import java.util.Objects;
import java.util.UUID;

/**
 * A village that discovery must not turn into a settlement again, because an administrator deleted or resized
 * its settlement. The key is the chunk of the centre of the village's box.
 *
 * @param world the id of the world
 * @param chunkX the chunk column of the centre, rounded down
 * @param chunkZ the chunk row of the centre, rounded down
 */
public record IgnoredVillageRow(UUID world, int chunkX, int chunkZ) {

    /**
     * Checks that the world is present.
     *
     * @throws NullPointerException if the world is null
     */
    public IgnoredVillageRow {
        Objects.requireNonNull(world, "world");
    }
}
