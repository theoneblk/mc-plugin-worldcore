package dev.example.worldcore.storage;

import java.util.Objects;

/**
 * A stored region condition.
 *
 * @param id the condition identity
 * @param value the value in text form, at most 1024 characters
 * @param since time the value was set, in epoch milliseconds
 */
public record ConditionRow(ConditionId id, String value, long since) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if the id or value is null
     */
    public ConditionRow {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(value, "value");
    }
}
