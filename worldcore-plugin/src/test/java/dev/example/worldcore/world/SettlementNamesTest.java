package dev.example.worldcore.world;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The ids and names of discovered villages. The expected values are fixed: a village must keep its id and name. */
class SettlementNamesTest {

    @Test
    void idsAreStableForKeysWorldsAndChunks() {
        assertEquals("village_plains_0_0", SettlementNames.idOf("minecraft:village_plains", "", 0, 0));
        assertEquals("village_desert_-3_7", SettlementNames.idOf("minecraft:village_desert", "", -3, 7));
        assertEquals("village_taiga_nether_world_12_-40",
                SettlementNames.idOf("minecraft:village_taiga", "Nether World", 12, -40));
        assertEquals("village_snowy_-1_-1", SettlementNames.idOf("minecraft:village_snowy", "", -1, -1));
        assertEquals("village_savanna_overworld_two_100_250",
                SettlementNames.idOf("minecraft:village_savanna", "Overworld Two", 100, 250));
    }

    @Test
    void namesAreStableForFixedIds() {
        assertEquals("Millhollow", SettlementNames.nameFor("village_plains_0_0", List.of()));
        assertEquals("Ashcrest", SettlementNames.nameFor("village_desert_-3_7", List.of()));
        assertEquals("Elderton", SettlementNames.nameFor("village_taiga_nether_world_12_-40", List.of()));
        assertEquals("Thornhollow", SettlementNames.nameFor("village_snowy_-1_-1", List.of()));
        assertEquals("Highhollow", SettlementNames.nameFor("village_savanna_overworld_two_100_250", List.of()));
    }

    @Test
    void aTakenNameGivesTheNextCombination() {
        assertEquals("Elderhollow", SettlementNames.nameFor("village_plains_0_0", List.of("Millhollow")));
    }

    @Test
    void theSameIdAlwaysGivesTheSameName() {
        assertEquals(SettlementNames.nameFor("village_fox_5_5", List.of()),
                SettlementNames.nameFor("village_fox_5_5", List.of()));
        assertNotEquals(SettlementNames.nameFor("village_plains_0_0", List.of()),
                SettlementNames.nameFor("village_plains_0_1", List.of()));
    }

    @Test
    void namesAreNumberedOnceEveryCombinationIsTaken() {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < 800; i++) {
            names.add(SettlementNames.nameFor("igloo_0_0", names));
        }
        assertEquals(800, names.size());
        assertTrue(names.stream().anyMatch(name -> name.endsWith(" 3")), names.toString());
    }
}
