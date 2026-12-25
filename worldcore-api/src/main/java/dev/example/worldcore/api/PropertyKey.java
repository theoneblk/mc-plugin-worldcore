package dev.example.worldcore.api;

import java.util.Objects;

/**
 * A typed name for a property stored on a world or a region.
 *
 * @param key the property name
 * @param type the value type; only {@code String.class} and {@code Double.class} are allowed
 * @param <T> the value type
 */
public record PropertyKey<T>(Key key, Class<T> type) {

    /** The longest string value allowed, in characters. */
    private static final int MAX_STRING_LENGTH = 4096;

    /**
     * Checks the value type.
     *
     * @throws IllegalArgumentException if the type is not {@code String.class} or {@code Double.class}
     */
    public PropertyKey {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(type, "type");
        if (type != String.class && type != Double.class) {
            throw new IllegalArgumentException("Unsupported property type: " + type.getName());
        }
    }

    /**
     * Checks that a value can be stored under this key and returns it.
     *
     * @param value the value to check
     * @return the same value
     * @throws NullPointerException if the value is null
     * @throws IllegalArgumentException if the value is not an instance of {@link #type()}, a string is
     *     longer than 4096 characters, or a double is NaN or infinite
     */
    public T requireValid(T value) {
        Objects.requireNonNull(value, "value");
        if (!type.isInstance(value)) {
            throw new IllegalArgumentException("Value must be a " + type.getName() + ": "
                    + value.getClass().getName());
        }
        if (value instanceof String text && text.length() > MAX_STRING_LENGTH) {
            throw new IllegalArgumentException("String value must be at most " + MAX_STRING_LENGTH
                    + " characters: " + text.length());
        }
        if (value instanceof Double number && !Double.isFinite(number)) {
            throw new IllegalArgumentException("Double value must be finite: " + number);
        }
        return value;
    }
}
