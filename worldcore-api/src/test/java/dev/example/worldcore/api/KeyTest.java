package dev.example.worldcore.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KeyTest {

    @Test
    void acceptsLowerCaseLettersDigitsAndUnderscores() {
        Key key = new Key("ecosystem_2", "forest_01");
        assertEquals("ecosystem_2", key.namespace());
        assertEquals("forest_01", key.name());
    }

    @Test
    void rejectsUpperCaseSpacesAndDashes() {
        assertThrows(IllegalArgumentException.class, () -> new Key("Ecosystem", "forest"));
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
        Key key = Key.parse("ecosystem:forest");
        assertEquals(new Key("ecosystem", "forest"), key);
        assertEquals("ecosystem:forest", key.toString());
    }

    @Test
    void parseRejectsMissingColon() {
        assertThrows(IllegalArgumentException.class, () -> Key.parse("ecosystemforest"));
    }

    @Test
    void parseRejectsTwoColons() {
        assertThrows(IllegalArgumentException.class, () -> Key.parse("a:b:c"));
    }
}
