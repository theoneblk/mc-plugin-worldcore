package dev.example.worldcore.api.event;

import dev.example.worldcore.api.Region;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

import java.util.List;

/**
 * Called on the main thread when the set of regions a player is in changes: by moving, teleporting,
 * joining or changing world. It cannot be cancelled. It is not called when a player quits.
 */
public final class PlayerRegionChangeEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Location to;
    private final List<Region> entered;
    private final List<Region> left;

    /**
     * Creates the event.
     *
     * @param player the player
     * @param to where the player is now, or is about to be after a teleport
     * @param entered regions the player was not in before, the base region first
     * @param left regions the player is no longer in
     */
    public PlayerRegionChangeEvent(Player player, Location to, List<Region> entered, List<Region> left) {
        super(player);
        this.to = to.clone();
        this.entered = List.copyOf(entered);
        this.left = List.copyOf(left);
    }

    /** Returns a copy of the location the player is at, or is about to be at after a teleport. */
    public Location getTo() {
        return to.clone();
    }

    /** Returns the regions the player entered, the base region first. Unmodifiable. */
    public List<Region> getEntered() {
        return entered;
    }

    /** Returns the regions the player left. Unmodifiable. */
    public List<Region> getLeft() {
        return left;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    /** Returns the handler list Bukkit needs. */
    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
