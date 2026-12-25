package dev.example.worldcore.storage;

import dev.example.worldcore.api.Box;

import java.util.Objects;
import java.util.UUID;

/**
 * A stored region. A base region has cell coordinates and no box. An overlay has a box and null cell
 * coordinates. A row with neither, or with an incomplete box, is not valid.
 *
 * @param id the region id
 * @param world the id of the world the region is in
 * @param cellX the cell column, or null
 * @param cellZ the cell row, or null
 * @param name the display name
 * @param type the region type, such as {@code worldcore:forest}
 * @param owner the owner, as stored by the creating plugin
 * @param createdAt creation time in epoch milliseconds
 * @param mergedInto the id of the region this one was merged into, or null
 * @param box the box of an overlay, or null for a base region
 * @param priority the overlay priority; 0 for a base region
 */
public record RegionRow(
        UUID id,
        UUID world,
        Integer cellX,
        Integer cellZ,
        String name,
        String type,
        String owner,
        long createdAt,
        UUID mergedInto,
        Box box,
        int priority
) {

    /** Creates a base region row, which has no box and priority 0. */
    public RegionRow(UUID id, UUID world, Integer cellX, Integer cellZ, String name, String type, String owner,
                     long createdAt, UUID mergedInto) {
        this(id, world, cellX, cellZ, name, type, owner, createdAt, mergedInto, null, 0);
    }

    /** Checks that the id and world are present. */
    public RegionRow {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(world, "world");
    }

    /** Returns a copy with another name. */
    public RegionRow withName(String newName) {
        return new RegionRow(id, world, cellX, cellZ, newName, type, owner, createdAt, mergedInto, box, priority);
    }

    /** Returns a copy with another type. */
    public RegionRow withType(String newType) {
        return new RegionRow(id, world, cellX, cellZ, name, newType, owner, createdAt, mergedInto, box, priority);
    }

    /** Returns a copy merged into a surviving record. */
    public RegionRow mergedInto(UUID survivor) {
        return new RegionRow(id, world, cellX, cellZ, name, type, owner, createdAt, survivor, box, priority);
    }
}
