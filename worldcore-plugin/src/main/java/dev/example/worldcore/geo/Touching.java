package dev.example.worldcore.geo;

import dev.example.worldcore.api.Box;

import java.util.function.Predicate;

/**
 * Decides whether two groups of cells touch. Cells are not a grid, so the test looks at the block columns:
 * two groups touch if a column of one has a horizontal neighbour in the other.
 */
public final class Touching {

    /** The width of a search tile in blocks. */
    private static final int TILE = 32;

    private Touching() {
    }

    /**
     * Tells whether a column of the first group is next to a column of the second group. Every such pair of
     * columns lies in both boxes, so only the area the two boxes share is searched, in tiles. A tile in which
     * the two groups cannot both own a column is skipped without looking at its columns.
     *
     * @param partition the partition that gives each column's cell
     * @param first the bounds of the first group, which must contain all its cells
     * @param second the bounds of the second group, which must contain all its cells
     * @param inFirst tells whether a cell belongs to the first group
     * @param inSecond tells whether a cell belongs to the second group
     * @return true if some cell of one group touches some cell of the other
     */
    public static boolean touch(Partition partition, Box first, Box second, Predicate<Cell> inFirst,
                                Predicate<Cell> inSecond) {
        int minX = Math.max(first.minX(), second.minX());
        int maxX = Math.min(first.maxX(), second.maxX());
        int minZ = Math.max(first.minZ(), second.minZ());
        int maxZ = Math.min(first.maxZ(), second.maxZ());
        for (int tileX = minX; tileX <= maxX; tileX += TILE) {
            for (int tileZ = minZ; tileZ <= maxZ; tileZ += TILE) {
                int endX = Math.min(tileX + TILE - 1, maxX);
                int endZ = Math.min(tileZ + TILE - 1, maxZ);
                // One more column on the east and south, because the scan looks at those neighbours too.
                if (bothMayOwn(partition, tileX, tileZ, endX + 1, endZ + 1, inFirst, inSecond)
                        && touchInTile(partition, tileX, tileZ, endX, endZ, inFirst, inSecond)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Tells whether each group has a cell that may own a column of a rectangle; never wrongly says no. If the
     * site nearest to the centre is at distance d, and no column is further than r from the centre, then the
     * owner of any column in the rectangle has its site within d + 2r of the centre.
     */
    private static boolean bothMayOwn(Partition partition, int minX, int minZ, int maxX, int maxZ,
                                      Predicate<Cell> inFirst, Predicate<Cell> inSecond) {
        int size = partition.cellSize();
        int fromX = Math.floorDiv(minX, size) - 1;
        int toX = Math.floorDiv(maxX, size) + 1;
        int fromZ = Math.floorDiv(minZ, size) - 1;
        int toZ = Math.floorDiv(maxZ, size) + 1;
        double centreX = (minX + (double) maxX) / 2;
        double centreZ = (minZ + (double) maxZ) / 2;
        double nearest = Double.POSITIVE_INFINITY;
        for (int cx = fromX; cx <= toX; cx++) {
            for (int cz = fromZ; cz <= toZ; cz++) {
                nearest = Math.min(nearest, distance(partition, cx, cz, centreX, centreZ));
            }
        }
        // The extra block covers rounding.
        double reach = nearest + 2 * Math.hypot(maxX - centreX, maxZ - centreZ) + 1;
        boolean first = false;
        boolean second = false;
        for (int cx = fromX; cx <= toX; cx++) {
            for (int cz = fromZ; cz <= toZ; cz++) {
                if (distance(partition, cx, cz, centreX, centreZ) <= reach) {
                    Cell cell = new Cell(cx, cz);
                    first |= inFirst.test(cell);
                    second |= inSecond.test(cell);
                }
            }
        }
        return first && second;
    }

    private static double distance(Partition partition, int cx, int cz, double x, double z) {
        return Math.hypot(partition.siteX(cx, cz) - x, partition.siteZ(cx, cz) - z);
    }

    private static boolean touchInTile(Partition partition, int minX, int minZ, int maxX, int maxZ,
                                       Predicate<Cell> inFirst, Predicate<Cell> inSecond) {
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                Cell here = partition.cellAt(x, z);
                boolean hereFirst = inFirst.test(here);
                boolean hereSecond = inSecond.test(here);
                if (!hereFirst && !hereSecond) {
                    continue;
                }
                // Checking the east and south neighbours finds every adjacent pair, since both of its columns
                // are in the shared area.
                if (linked(partition.cellAt(x + 1, z), here, hereFirst, hereSecond, inFirst, inSecond)
                        || linked(partition.cellAt(x, z + 1), here, hereFirst, hereSecond, inFirst, inSecond)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean linked(Cell neighbour, Cell here, boolean hereFirst, boolean hereSecond,
                                  Predicate<Cell> inFirst, Predicate<Cell> inSecond) {
        if (neighbour.equals(here)) {
            return false;
        }
        return hereFirst && inSecond.test(neighbour) || hereSecond && inFirst.test(neighbour);
    }
}
