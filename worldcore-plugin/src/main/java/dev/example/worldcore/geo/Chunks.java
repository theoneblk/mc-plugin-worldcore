package dev.example.worldcore.geo;

/** Chunk arithmetic that rounds down for negative coordinates, as chunk coordinates do in Minecraft. */
public final class Chunks {

    /** The width of a chunk in blocks. */
    public static final int CHUNK_SIZE = 16;

    private Chunks() {
    }

    /** Returns the chunk column or row that holds a block coordinate. */
    public static int chunkOf(int block) {
        return Math.floorDiv(block, CHUNK_SIZE);
    }

    /**
     * Returns the chunk that holds the centre of a range. The centre is rounded down to a block first, as the
     * centre of a structure's bounding box is in Minecraft.
     *
     * @param min the lowest block coordinate of the range
     * @param max the highest block coordinate of the range
     */
    public static int centreChunk(int min, int max) {
        return chunkOf((int) Math.floorDiv((long) min + max, 2L));
    }
}
