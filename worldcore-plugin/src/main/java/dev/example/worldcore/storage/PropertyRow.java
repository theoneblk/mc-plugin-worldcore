package dev.example.worldcore.storage;

import java.util.Objects;

/**
 * A stored property value.
 *
 * @param id the property identity
 * @param valueType {@code STRING} or {@code DOUBLE}
 * @param value the value in text form
 * @param writtenAt time of the write in epoch milliseconds
 */
public record PropertyRow(PropertyId id, String valueType, String value, long writtenAt) {

    /**
     * Checks the value type.
     *
     * @throws IllegalArgumentException if the value type is not {@code STRING} or {@code DOUBLE}
     */
    public PropertyRow {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(value, "value");
        if (!"STRING".equals(valueType) && !"DOUBLE".equals(valueType)) {
            throw new IllegalArgumentException("Unsupported value type: " + valueType);
        }
    }
}
