package dev.example.worldcore.api;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SettlementSpecTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final Box SMALL = new Box(0, 0, 0, 1, 1, 1);

    @Test
    void acceptsANameOf255CharactersAndRefusesBlankAndLongerNames() {
        assertDoesNotThrow(() -> new SettlementSpec(null, WORLD, "a".repeat(255), SMALL));
        assertThrows(IllegalArgumentException.class, () -> new SettlementSpec(null, WORLD, "", SMALL));
        assertThrows(IllegalArgumentException.class, () -> new SettlementSpec(null, WORLD, "   ", SMALL));
        assertThrows(IllegalArgumentException.class, () -> new SettlementSpec(null, WORLD, "a".repeat(256), SMALL));
    }

    @Test
    void refusesNullPartsOtherThanTheId() {
        assertThrows(NullPointerException.class, () -> new SettlementSpec(null, null, "Town", SMALL));
        assertThrows(NullPointerException.class, () -> new SettlementSpec(null, WORLD, null, SMALL));
        assertThrows(NullPointerException.class, () -> new SettlementSpec(null, WORLD, "Town", null));
        assertDoesNotThrow(() -> new SettlementSpec(UUID.randomUUID(), WORLD, "Town", SMALL));
    }

    @Test
    void allowsExactly256ChunkColumnsInXAndInZAndRefusesOneMore() {
        assertDoesNotThrow(() -> new SettlementSpec(null, WORLD, "Wide", new Box(-16, 0, 0, 4079, 1, 15)));
        assertDoesNotThrow(() -> new SettlementSpec(null, WORLD, "Tall", new Box(0, 0, -16, 15, 1, 4079)));
        assertThrows(IllegalArgumentException.class,
                () -> new SettlementSpec(null, WORLD, "Wider", new Box(-16, 0, 0, 4080, 1, 15)));
        assertThrows(IllegalArgumentException.class,
                () -> new SettlementSpec(null, WORLD, "Taller", new Box(0, 0, -16, 15, 1, 4080)));
    }

    @Test
    void countsChunksAcrossZeroUsingFloorDivision() {
        assertDoesNotThrow(() -> new SettlementSpec(null, WORLD, "Edge", new Box(-1, 0, -1, 0, 1, 0)));
        assertThrows(IllegalArgumentException.class,
                () -> new SettlementSpec(null, WORLD, "Edge", new Box(-4097, 0, 0, 0, 1, 0)));
    }
}
