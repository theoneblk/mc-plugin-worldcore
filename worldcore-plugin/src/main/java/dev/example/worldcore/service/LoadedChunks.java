package dev.example.worldcore.service;

import java.util.UUID;

/** Tells whether a chunk of a world is loaded on the server. Queries are not run for unloaded chunks. */
public interface LoadedChunks {

    /**
     * Tells whether a chunk is loaded.
     *
     * @param world the world id
     * @param chunkX the chunk x coordinate
     * @param chunkZ the chunk z coordinate
     * @return true if the world exists and the chunk is loaded
     */
    boolean isLoaded(UUID world, int chunkX, int chunkZ);
}
