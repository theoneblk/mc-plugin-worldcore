package dev.example.worldcore.command;

import org.bukkit.command.CommandSender;

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Asks a sender to repeat a dangerous command within 30 seconds. A different command in between starts over.
 * Main thread only.
 */
final class Confirmations {

    /** How long a request to confirm waits for the repeat. */
    static final long WINDOW_MILLIS = 30_000L;

    private record Request(String action, long at) {
    }

    private final Map<CommandSender, Request> pending = new HashMap<>();
    private final LongSupplier clock;

    /**
     * Creates the confirmations.
     *
     * @param clock the current time in epoch milliseconds
     */
    Confirmations(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Confirms an action if the sender asked for the same action within the window. Otherwise the request is
     * remembered, and the caller must ask the sender to repeat it.
     *
     * @param sender the sender
     * @param action a key that names the action and its target
     * @return true if the action is confirmed and may run now
     */
    boolean confirm(CommandSender sender, String action) {
        long now = clock.getAsLong();
        Request earlier = pending.remove(sender);
        if (earlier != null && earlier.action().equals(action) && now - earlier.at() <= WINDOW_MILLIS) {
            return true;
        }
        pending.put(sender, new Request(action, now));
        return false;
    }
}
