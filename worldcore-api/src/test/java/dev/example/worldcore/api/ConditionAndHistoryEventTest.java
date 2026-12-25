package dev.example.worldcore.api;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConditionAndHistoryEventTest {

    private static final Key KEY = new Key("alpha", "zone");
    private static final UUID REGION = UUID.randomUUID();

    @Test
    void conditionValueIsLimitedTo1024Characters() {
        assertEquals(1024, new Condition(KEY, REGION, "x".repeat(1024), 1L).value().length());
        assertThrows(IllegalArgumentException.class, () -> new Condition(KEY, REGION, "x".repeat(1025), 1L));
        assertThrows(NullPointerException.class, () -> new Condition(null, REGION, "x", 1L));
        assertThrows(NullPointerException.class, () -> new Condition(KEY, null, "x", 1L));
        assertThrows(NullPointerException.class, () -> new Condition(KEY, REGION, null, 1L));
    }

    @Test
    void historyDetailIsLimitedTo1024Characters() {
        assertEquals(1024, new HistoryEvent(REGION, KEY, 1L, "x".repeat(1024), "k").detail().length());
        assertThrows(IllegalArgumentException.class,
                () -> new HistoryEvent(REGION, KEY, 1L, "x".repeat(1025), "k"));
    }

    @Test
    void historyIdempotencyKeyIsOneToOneHundredNinetyCharacters() {
        assertEquals(190, new HistoryEvent(REGION, KEY, 1L, "d", "k".repeat(190)).idempotencyKey().length());
        assertThrows(IllegalArgumentException.class, () -> new HistoryEvent(REGION, KEY, 1L, "d", ""));
        assertThrows(IllegalArgumentException.class,
                () -> new HistoryEvent(REGION, KEY, 1L, "d", "k".repeat(191)));
    }

    @Test
    void historyComponentsAreRequired() {
        assertThrows(NullPointerException.class, () -> new HistoryEvent(null, KEY, 1L, "d", "k"));
        assertThrows(NullPointerException.class, () -> new HistoryEvent(REGION, null, 1L, "d", "k"));
        assertThrows(NullPointerException.class, () -> new HistoryEvent(REGION, KEY, 1L, null, "k"));
        assertThrows(NullPointerException.class, () -> new HistoryEvent(REGION, KEY, 1L, "d", null));
    }
}
