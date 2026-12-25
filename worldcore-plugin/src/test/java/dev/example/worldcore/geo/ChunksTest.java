package dev.example.worldcore.geo;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Chunk arithmetic rounds down, also for negative coordinates. */
class ChunksTest {

    @Test
    void blocksRoundDownToChunks() {
        assertEquals(0, Chunks.chunkOf(15));
        assertEquals(1, Chunks.chunkOf(16));
        assertEquals(-1, Chunks.chunkOf(-1));
        assertEquals(-1, Chunks.chunkOf(-16));
        assertEquals(-2, Chunks.chunkOf(-17));
    }

    @Test
    void centresRoundDownBeforeTheChunkIsTaken() {
        assertEquals(0, Chunks.centreChunk(0, 19));
        assertEquals(-2, Chunks.centreChunk(-40, -20));
        // The centre of -17..-1 is -9, which is in chunk -1 (truncating division would say 0).
        assertEquals(-1, Chunks.centreChunk(-17, -1));
    }
}
