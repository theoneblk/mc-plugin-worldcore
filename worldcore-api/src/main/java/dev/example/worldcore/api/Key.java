package dev.example.worldcore.api;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A namespaced identifier such as {@code ecosystem:forest}.
 *
 * @param namespace the owning namespace, lower case letters, digits or underscores
 * @param name the name within the namespace, lower case letters, digits or underscores
 */
public record Key(String namespace, String name) {

    private static final Pattern PART = Pattern.compile("[a-z0-9_]+");
    private static final int MAX_PART_LENGTH = 64;

    /**
     * Validates both parts.
     *
     * @throws IllegalArgumentException if either part is not made of {@code [a-z0-9_]+}, or is longer
     *     than 64 characters
     */
    public Key {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(name, "name");
        requirePart("namespace", namespace);
        requirePart("name", name);
    }

    /**
     * Parses text of the form {@code namespace:name}.
     *
     * @param text the text to parse
     * @return the parsed key
     * @throws IllegalArgumentException if the text does not contain exactly one colon or a part is invalid
     */
    public static Key parse(String text) {
        Objects.requireNonNull(text, "text");
        String[] parts = text.split(":", -1);
        if (parts.length != 2) {
            throw new IllegalArgumentException("Key must contain exactly one colon: " + text);
        }
        return new Key(parts[0], parts[1]);
    }

    @Override
    public String toString() {
        return namespace + ":" + name;
    }

    private static void requirePart(String label, String value) {
        if (!PART.matcher(value).matches()) {
            throw new IllegalArgumentException(label + " must match [a-z0-9_]+: " + value);
        }
        if (value.length() > MAX_PART_LENGTH) {
            throw new IllegalArgumentException(label + " must be at most " + MAX_PART_LENGTH
                    + " characters: " + value.length());
        }
    }
}
