package dev.example.worldcore.api;

import net.kyori.adventure.text.Component;

import java.util.UUID;

/**
 * Adds a line to the message a player sees when entering a region. Registered with
 * {@link Namespace#registerFragment}. Main thread only.
 */
@FunctionalInterface
public interface EntryFragment {

    /**
     * Describes the region for a player who is entering it.
     *
     * @param player the player id
     * @param region the region being entered
     * @return the line to add, or null when there is nothing to add
     */
    Component describe(UUID player, Region region);
}
