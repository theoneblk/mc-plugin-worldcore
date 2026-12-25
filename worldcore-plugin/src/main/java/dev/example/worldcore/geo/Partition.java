package dev.example.worldcore.geo;

import dev.example.worldcore.api.Box;

/**
 * Splits the world into square cells. Each cell has one jittered site, and a block belongs to the
 * cell whose site is nearest to it. The result is deterministic for a seed and needs no stored state.
 */
public final class Partition {

    /** The default cell size in blocks. */
    public static final int DEFAULT_CELL_SIZE = 512;

    /** The smallest allowed cell size in blocks. */
    private static final int MIN_CELL_SIZE = 16;

    private static final int MIN_Y = -2048;
    private static final int MAX_Y = 2047;
    private static final long SALT_X = 1;
    private static final long SALT_Z = 2;

    private final long seed;
    private final int cellSize;

    /**
     * Creates a partition.
     *
     * @param seed the seed that fixes every site
     * @param cellSize the width of a cell in blocks, at least 16
     * @throws IllegalArgumentException if the cell size is below 16
     */
    public Partition(long seed, int cellSize) {
        if (cellSize < MIN_CELL_SIZE) {
            throw new IllegalArgumentException("cellSize must be at least " + MIN_CELL_SIZE + ": " + cellSize);
        }
        this.seed = seed;
        this.cellSize = cellSize;
    }

    /**
     * Returns the seed.
     *
     * @return the seed
     */
    public long seed() {
        return seed;
    }

    /**
     * Returns the cell size.
     *
     * @return the width of a cell in blocks
     */
    public int cellSize() {
        return cellSize;
    }

    /**
     * Finds the cell whose site is nearest to a block column. Ties go to the lower x, then the lower z.
     *
     * @param blockX block x coordinate
     * @param blockZ block z coordinate
     * @return the owning cell
     */
    public Cell cellAt(int blockX, int blockZ) {
        int cx0 = Math.floorDiv(blockX, cellSize);
        int cz0 = Math.floorDiv(blockZ, cellSize);
        int bestX = cx0;
        int bestZ = cz0;
        double bestD = Double.POSITIVE_INFINITY;
        // Ascending loops with a strict comparison give the lower x, then lower z, on ties.
        for (int cx = cx0 - 1; cx <= cx0 + 1; cx++) {
            for (int cz = cz0 - 1; cz <= cz0 + 1; cz++) {
                double dx = siteX(cx, cz) - blockX;
                double dz = siteZ(cx, cz) - blockZ;
                double d = dx * dx + dz * dz;
                if (d < bestD) {
                    bestD = d;
                    bestX = cx;
                    bestZ = cz;
                }
            }
        }
        return new Cell(bestX, bestZ);
    }

    /**
     * Returns the block bounds of a cell. The box covers the cell and its neighbours, because a
     * cell's site can take blocks from the cells around it. Values are clamped to the int range.
     *
     * @param cell the cell
     * @return the enclosing box, with y from -2048 to 2047
     */
    public Box bounds(Cell cell) {
        long size = cellSize;
        long minX = ((long) cell.x() - 1) * size;
        long maxX = ((long) cell.x() + 2) * size - 1;
        long minZ = ((long) cell.z() - 1) * size;
        long maxZ = ((long) cell.z() + 2) * size - 1;
        return new Box(clamp(minX), MIN_Y, clamp(minZ), clamp(maxX), MAX_Y, clamp(maxZ));
    }

    /**
     * Returns the x coordinate of a cell's site, in blocks.
     *
     * @param cx cell column
     * @param cz cell row
     * @return the site x coordinate
     */
    double siteX(int cx, int cz) {
        return (cx + 0.25 + 0.5 * unit(hash(seed, cx, cz, SALT_X))) * cellSize;
    }

    /**
     * Returns the z coordinate of a cell's site, in blocks.
     *
     * @param cx cell column
     * @param cz cell row
     * @return the site z coordinate
     */
    double siteZ(int cx, int cz) {
        return (cz + 0.25 + 0.5 * unit(hash(seed, cx, cz, SALT_Z))) * cellSize;
    }

    /**
     * Mixes a seed, two coordinates and a salt into 64 random-looking bits (SplitMix64 steps).
     *
     * @param seed the seed
     * @param a first coordinate
     * @param b second coordinate
     * @param salt distinguishes the purpose of the hash
     * @return the hash
     */
    static long hash(long seed, long a, long b, long salt) {
        long z = mix(seed + salt * 0x9E3779B97F4A7C15L);
        z = mix(z + a * 0xC2B2AE3D27D4EB4FL);
        z = mix(z + b * 0x165667B19E3779F9L);
        return z;
    }

    /**
     * Maps a 64-bit hash to a double in [0, 1).
     *
     * @param h the hash
     * @return a value in [0, 1)
     */
    static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    private static int clamp(long value) {
        return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, value));
    }
}
