package dev.example.worldcore.api.event;

import dev.example.worldcore.api.Region;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Optional;

/**
 * Called on the main thread after a settlement is created, changed or removed, once the change is visible
 * to lookups. It cannot be cancelled. A creation has no before, and a removal has no after.
 */
public final class SettlementChangeEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Region before;
    private final Region after;

    /**
     * Creates the event.
     *
     * @param before the settlement before the change, or null if it was created
     * @param after the settlement after the change, or null if it was removed
     * @throws IllegalArgumentException if both are null
     */
    public SettlementChangeEvent(Region before, Region after) {
        if (before == null && after == null) {
            throw new IllegalArgumentException("A settlement change needs a before or an after");
        }
        this.before = before;
        this.after = after;
    }

    /** Returns the settlement before the change, empty if it was created. */
    public Optional<Region> getBefore() {
        return Optional.ofNullable(before);
    }

    /** Returns the settlement after the change, empty if it was removed. */
    public Optional<Region> getAfter() {
        return Optional.ofNullable(after);
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    /** Returns the handler list that Bukkit uses for this event. */
    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
