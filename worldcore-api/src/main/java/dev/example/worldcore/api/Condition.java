package dev.example.worldcore.api;

import java.util.Objects;
import java.util.UUID;

/**
 * A text condition on a region, such as a danger level set by a plugin.
 *
 * @param key the condition key; its namespace is the plugin that set it
 * @param region the region the condition applies to
 * @param value the value, at most 1024 characters
 * @param since the time the value was set, in epoch milliseconds
 */
public record Condition(Key key, UUID region, String value, long since) {

    /** The longest allowed value, in characters. */
    public static final int MAX_VALUE_LENGTH = 1024;

    /**
     * Checks the components.
     *
     * @throws NullPointerException if a component is null
     * @throws IllegalArgumentException if the value is longer than 1024 characters
     */
    public Condition {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(value, "value");
        if (value.length() > MAX_VALUE_LENGTH) {
            throw new IllegalArgumentException("Condition value must be at most " + MAX_VALUE_LENGTH
                    + " characters: " + value.length());
        }
    }
}
