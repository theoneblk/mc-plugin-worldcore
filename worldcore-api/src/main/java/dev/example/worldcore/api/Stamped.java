package dev.example.worldcore.api;

/**
 * A value together with the time it was written.
 *
 * @param value the stored value
 * @param writtenAt time of the write in epoch milliseconds
 * @param <T> the value type
 */
public record Stamped<T>(T value, long writtenAt) {
}
