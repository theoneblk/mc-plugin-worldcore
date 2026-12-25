package dev.example.worldcore.storage;

import java.util.Objects;
import java.util.UUID;

/**
 * A tag on a region.
 *
 * @param region the region id
 * @param tag the tag key in text form, {@code namespace:name}
 */
public record TagRow(UUID region, String tag) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if the region or tag is null
     */
    public TagRow {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(tag, "tag");
    }
}
