package dev.example.worldcore.world;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** The ids and names of discovered villages. The expected values come from Reputation's original algorithm. */
class VillageNamesTest {

    @Test
    void idsMatchReputationForKeysWorldsAndChunks() {
        assertEquals("village_plains_0_0", VillageNames.idOf("minecraft:village_plains", "", 0, 0));
        assertEquals("village_desert_-3_7", VillageNames.idOf("minecraft:village_desert", "", -3, 7));
        assertEquals("village_taiga_nether_world_12_-40",
                VillageNames.idOf("minecraft:village_taiga", "Nether World", 12, -40));
        assertEquals("village_snowy_-1_-1", VillageNames.idOf("minecraft:village_snowy", "", -1, -1));
        assertEquals("village_savanna_overworld_two_100_250",
                VillageNames.idOf("minecraft:village_savanna", "Overworld Two", 100, 250));
    }

    @Test
    void namesMatchReputationForFixedIds() {
        assertEquals("Millhollow", VillageNames.nameFor("village_plains_0_0", List.of()));
        assertEquals("Ashcrest", VillageNames.nameFor("village_desert_-3_7", List.of()));
        assertEquals("Elderton", VillageNames.nameFor("village_taiga_nether_world_12_-40", List.of()));
        assertEquals("Thornhollow", VillageNames.nameFor("village_snowy_-1_-1", List.of()));
        assertEquals("Highhollow", VillageNames.nameFor("village_savanna_overworld_two_100_250", List.of()));
    }

    @Test
    void aTakenNameGivesTheNextCombination() {
        assertEquals("Elderhollow", VillageNames.nameFor("village_plains_0_0", List.of("Millhollow")));
    }

    @Test
    void theSameIdAlwaysGivesTheSameName() {
        assertEquals(VillageNames.nameFor("village_fox_5_5", List.of()),
                VillageNames.nameFor("village_fox_5_5", List.of()));
        assertNotEquals(VillageNames.nameFor("village_plains_0_0", List.of()),
                VillageNames.nameFor("village_plains_0_1", List.of()));
    }
}
