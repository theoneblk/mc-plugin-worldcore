package dev.example.worldcore.geo;

/**
 * A cell of a {@link Partition}, identified by its grid coordinates.
 *
 * @param x cell column; the cell covers blocks from {@code x * cellSize} up to the next column
 * @param z cell row; the cell covers blocks from {@code z * cellSize} up to the next row
 */
public record Cell(int x, int z) {
}
