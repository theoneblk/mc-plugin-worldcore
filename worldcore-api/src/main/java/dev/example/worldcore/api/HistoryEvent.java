package dev.example.worldcore.api;

import java.util.Objects;
import java.util.UUID;

/**
 * An entry in the history of a world or region.
 *
 * @param target the world or region id the event belongs to
 * @param type the event type; its namespace is the plugin that recorded it
 * @param at the time of the event, in epoch milliseconds
 * @param detail a short description, at most 1024 characters
 * @param idempotencyKey a key that makes recording the same event twice harmless, 1 to 190 characters
 */
public record HistoryEvent(UUID target, Key type, long at, String detail, String idempotencyKey) {

    /** The longest allowed detail, in characters. */
    public static final int MAX_DETAIL_LENGTH = 1024;

    /** The longest allowed idempotency key, in characters. */
    public static final int MAX_KEY_LENGTH = 190;

    /**
     * Checks the components.
     *
     * @throws NullPointerException if a component is null
     * @throws IllegalArgumentException if the detail is longer than 1024 characters, or the
     *     idempotency key is empty or longer than 190 characters
     */
    public HistoryEvent {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(detail, "detail");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        if (detail.length() > MAX_DETAIL_LENGTH) {
            throw new IllegalArgumentException("Detail must be at most " + MAX_DETAIL_LENGTH
                    + " characters: " + detail.length());
        }
        if (idempotencyKey.isEmpty() || idempotencyKey.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("Idempotency key must be 1 to " + MAX_KEY_LENGTH
                    + " characters: " + idempotencyKey.length());
        }
    }
}
