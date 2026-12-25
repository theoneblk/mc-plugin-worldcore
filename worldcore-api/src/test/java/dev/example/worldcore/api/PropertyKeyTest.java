package dev.example.worldcore.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PropertyKeyTest {

    private static final Key NAME = new Key("ecosystem", "level");

    @Test
    void acceptsStringAndDouble() {
        assertDoesNotThrow(() -> new PropertyKey<>(NAME, String.class));
        assertDoesNotThrow(() -> new PropertyKey<>(NAME, Double.class));
    }

    @Test
    void rejectsIntegerAndOtherTypes() {
        assertThrows(IllegalArgumentException.class, () -> new PropertyKey<>(NAME, Integer.class));
        assertThrows(IllegalArgumentException.class, () -> new PropertyKey<>(NAME, Boolean.class));
    }

    @Test
    void requireValidReturnsAcceptedValues() {
        PropertyKey<String> text = new PropertyKey<>(NAME, String.class);
        PropertyKey<Double> number = new PropertyKey<>(NAME, Double.class);
        assertEquals("note", text.requireValid("note"));
        assertEquals(-0.5, number.requireValid(-0.5));
        assertEquals("", text.requireValid(""));
        assertEquals("a".repeat(4096), text.requireValid("a".repeat(4096)));
    }

    @Test
    void requireValidRejectsNull() {
        PropertyKey<String> text = new PropertyKey<>(NAME, String.class);
        assertThrows(NullPointerException.class, () -> text.requireValid(null));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void requireValidRejectsWrongTypeThroughRawTypes() {
        PropertyKey raw = new PropertyKey<>(NAME, String.class);
        assertThrows(IllegalArgumentException.class, () -> raw.requireValid(1.0));
        PropertyKey rawNumber = new PropertyKey<>(NAME, Double.class);
        assertThrows(IllegalArgumentException.class, () -> rawNumber.requireValid("1.0"));
    }

    @Test
    void requireValidRejectsStringsLongerThan4096() {
        PropertyKey<String> text = new PropertyKey<>(NAME, String.class);
        assertThrows(IllegalArgumentException.class, () -> text.requireValid("a".repeat(4097)));
    }

    @Test
    void requireValidRejectsNaNAndInfinity() {
        PropertyKey<Double> number = new PropertyKey<>(NAME, Double.class);
        assertThrows(IllegalArgumentException.class, () -> number.requireValid(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> number.requireValid(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> number.requireValid(Double.NEGATIVE_INFINITY));
    }
}
