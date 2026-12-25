package dev.example.worldcore.storage;

import java.util.Objects;
import java.util.UUID;

/**
 * A stored history event. Rows are kept in the order they were recorded; the database assigns the
 * order itself, so a row has no id here.
 *
 * @param target the world or region id the event belongs to
 * @param type the event type in text form, {@code namespace:name}
 * @param happenedAt time of the event, in epoch milliseconds
 * @param detail the detail text
 * @param idempotencyKey the stored key, {@code namespace:key}, unique in the table
 */
public record HistoryRow(UUID target, String type, long happenedAt, String detail, String idempotencyKey) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if a component is null
     */
    public HistoryRow {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(detail, "detail");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    }
}
