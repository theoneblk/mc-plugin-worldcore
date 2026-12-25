package dev.example.worldcore.api;

import java.util.Optional;
import java.util.UUID;

/**
 * Whom a container belongs to: a player, or the place it stands in.
 *
 * @param player the player, or empty if it belongs to the place
 */
public record ContainerOwner(Optional<UUID> player) {

    /** The place around the container, such as a village. World generation's chests belong to it. */
    public static final ContainerOwner PLACE = new ContainerOwner(Optional.empty());

    /** A player. */
    public static ContainerOwner player(UUID player) {
        return new ContainerOwner(Optional.of(player));
    }

    /** Whether it belongs to this player. */
    public boolean is(UUID other) {
        return player.filter(other::equals).isPresent();
    }
}
