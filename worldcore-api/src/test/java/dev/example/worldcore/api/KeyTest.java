package dev.example.worldcore.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KeyTest {

    @Test
    void acceptsLowerCaseLettersDigitsAndUnderscores() {
        Key key = new Key("example_2", "forest_01");
        assertEquals("example_2", key.namespace());
        assertEquals("forest_01", key.name());
    }

    @Test
    void rejectsUpperCaseSpacesAndDashes() {
        assertThrows(IllegalArgumentException.class, () -> new Key("Example", "forest"));
        assertThrows(IllegalArgumentException.class, () -> new Key("eco", "for est"));
        assertThrows(IllegalArgumentException.class, () -> new Key("eco", "forest-1"));
    }

    @Test
    void rejectsEmptyParts() {
        assertThrows(IllegalArgumentException.class, () -> new Key("", "forest"));
        assertThrows(IllegalArgumentException.class, () -> new Key("eco", ""));
    }

    @Test
    void acceptsPartsOf64Characters() {
        String part = "a".repeat(64);
        assertEquals(part, new Key(part, part).name());
    }

    @Test
    void rejectsPartsOf65Characters() {
        String part = "a".repeat(65);
        assertThrows(IllegalArgumentException.class, () -> new Key(part, "forest"));
        assertThrows(IllegalArgumentException.class, () -> new Key("eco", part));
    }

    @Test
    void parsesNamespaceAndName() {
        Key key = Key.parse("example:forest");
        assertEquals(new Key("example", "forest"), key);
        assertEquals("example:forest", key.toString());
    }

    @Test
    void parseRejectsMissingColon() {
        assertThrows(IllegalArgumentException.class, () -> Key.parse("exampleforest"));
    }

    @Test
    void parseRejectsTwoColons() {
        assertThrows(IllegalArgumentException.class, () -> Key.parse("a:b:c"));
    }
}
