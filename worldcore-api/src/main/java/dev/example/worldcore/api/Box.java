package dev.example.worldcore.api;

/**
 * An axis-aligned box of blocks. All bounds are inclusive.
 *
 * @param minX smallest x coordinate
 * @param minY smallest y coordinate
 * @param minZ smallest z coordinate
 * @param maxX largest x coordinate
 * @param maxY largest y coordinate
 * @param maxZ largest z coordinate
 */
public record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

    /**
     * Checks that no minimum is greater than its maximum.
     *
     * @throws IllegalArgumentException if a minimum is greater than the matching maximum
     */
    public Box {
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            throw new IllegalArgumentException("Box minimum must not exceed maximum");
        }
    }

    /** The box between two opposite corners, given in any order. */
    public static Box between(int x1, int y1, int z1, int x2, int y2, int z2) {
        return new Box(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2));
    }

    /**
     * Tells whether a block lies inside this box, bounds included.
     *
     * @param x block x coordinate
     * @param y block y coordinate
     * @param z block z coordinate
     * @return true if the block is inside
     */
    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX
            && y >= minY && y <= maxY
            && z >= minZ && z <= maxZ;
    }

    /**
     * Tells whether this box shares at least one block with another box. Touching boxes intersect.
     *
     * @param other the box to compare with
     * @return true if the boxes share a block
     */
    public boolean intersects(Box other) {
        return minX <= other.maxX && other.minX <= maxX
            && minY <= other.maxY && other.minY <= maxY
            && minZ <= other.maxZ && other.minZ <= maxZ;
    }

    /**
     * Counts the blocks in this box.
     *
     * @return the number of blocks, computed with long arithmetic
     */
    public long volume() {
        return ((long) maxX - minX + 1L)
            * ((long) maxY - minY + 1L)
            * ((long) maxZ - minZ + 1L);
    }
}
