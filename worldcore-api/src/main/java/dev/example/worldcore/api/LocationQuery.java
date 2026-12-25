package dev.example.worldcore.api;

import java.util.OptionalDouble;
import java.util.UUID;

/**
 * Computes a number for a block position, such as a danger level, on the server main thread. Registered
 * with {@link Namespace#registerQuery} and read with {@link WorldCore#query}.
 */
@FunctionalInterface
public interface LocationQuery {

    /**
     * Computes the value at a block position.
     *
     * @param world the world id
     * @param x block x coordinate
     * @param y block y coordinate
     * @param z block z coordinate
     * @return the value, or empty when there is none; NaN and infinity count as no value
     */
    OptionalDouble at(UUID world, int x, int y, int z);
}
