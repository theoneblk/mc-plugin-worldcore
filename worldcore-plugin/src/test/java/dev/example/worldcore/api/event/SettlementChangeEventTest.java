package dev.example.worldcore.api.event;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettlementChangeEventTest {

    private static final Region TOWN = new Region(UUID.randomUUID(), UUID.randomUUID(), true, "Town",
            new Key("worldcore", "settlement"), "worldcore", new Box(0, 0, 0, 9, 9, 9), 0, 1L);

    @Test
    void aChangeNeedsABeforeOrAnAfter() {
        assertThrows(IllegalArgumentException.class, () -> new SettlementChangeEvent(null, null));
    }

    @Test
    void aCreationHasNoBeforeAndARemovalHasNoAfter() {
        SettlementChangeEvent created = new SettlementChangeEvent(null, TOWN);
        SettlementChangeEvent removed = new SettlementChangeEvent(TOWN, null);

        assertTrue(created.getBefore().isEmpty());
        assertEquals(TOWN, created.getAfter().orElseThrow());
        assertEquals(TOWN, removed.getBefore().orElseThrow());
        assertTrue(removed.getAfter().isEmpty());
        assertEquals(SettlementChangeEvent.getHandlerList(), created.getHandlers());
    }
}
