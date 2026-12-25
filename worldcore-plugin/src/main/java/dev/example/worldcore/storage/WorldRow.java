package dev.example.worldcore.storage;

import java.util.UUID;

/**
 * A stored world.
 *
 * @param id the world id
 * @param name the world name
 * @param seed the seed that fixes the partition of the world
 * @param cellSize the partition cell size in blocks
 * @param active whether the world is active
 */
public record WorldRow(UUID id, String name, long seed, int cellSize, boolean active) {
}
