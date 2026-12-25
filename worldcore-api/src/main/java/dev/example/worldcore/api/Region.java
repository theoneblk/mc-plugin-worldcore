package dev.example.worldcore.api;

import java.util.Objects;
import java.util.UUID;

/**
 * A named area of a world. A base region is a plain area; an overlay region is laid on top of base regions.
 *
 * <p>For a base region, {@code bounds} is only an enclosing box, not the exact shape of the region.
 *
 * @param id unique region id
 * @param world id of the world the region is in
 * @param overlay true for an overlay region, false for a base region
 * @param name display name
 * @param type the kind of region
 * @param owner the owner, as stored by the creating plugin
 * @param bounds the enclosing box
 * @param priority the priority used when regions overlap; higher wins
 * @param createdAt creation time in epoch milliseconds
 */
public record Region(
    UUID id,
    UUID world,
    boolean overlay,
    String name,
    Key type,
    String owner,
    Box bounds,
    int priority,
    long createdAt
) {

    /** The owner of an overlay or base region that WorldCore itself creates. */
    public static final String OWNER_WORLDCORE = "worldcore";

    /** The owner of an overlay that an administrator made. The colon means no plugin namespace can equal it. */
    public static final String OWNER_ADMIN = "worldcore:admin";

    /**
     * Checks that no reference component is null.
     *
     * @throws NullPointerException if a reference component is null
     */
    public Region {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(bounds, "bounds");
    }
}
