package dev.example.worldcore.api;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BiomeGroupTest {

    @ParameterizedTest
    @CsvSource({
        "snowy_taiga, FOREST",
        "ice_spikes, SNOW",
        "frozen_ocean, OCEAN",
        "frozen_river, RIVER",
        "snowy_beach, SNOW",
        "grove, FOREST",
        "jagged_peaks, MOUNTAIN",
        "stony_peaks, MOUNTAIN",
        "frozen_peaks, SNOW",
        "snowy_slopes, SNOW",
        "windswept_hills, MOUNTAIN",
        "windswept_forest, FOREST",
        "meadow, PLAINS",
        "taiga, FOREST",
        "birch_forest, FOREST",
        "flower_forest, FOREST",
        "dark_forest, FOREST",
        "cherry_grove, FOREST",
        "pale_garden, FOREST",
        "bamboo_jungle, JUNGLE",
        "sparse_jungle, JUNGLE",
        "mangrove_swamp, SWAMP",
        "badlands, DESERT",
        "wooded_badlands, DESERT",
        "desert, DESERT",
        "savanna, PLAINS",
        "windswept_savanna, PLAINS",
        "plains, PLAINS",
        "sunflower_plains, PLAINS",
        "mushroom_fields, OTHER",
        "snowy_plains, SNOW",
        "river, RIVER",
        "beach, OCEAN",
        "stony_shore, OCEAN",
        "warm_ocean, OCEAN",
        "nether_wastes, NETHER",
        "crimson_forest, NETHER",
        "warped_forest, NETHER",
        "soul_sand_valley, NETHER",
        "basalt_deltas, NETHER",
        "the_end, END",
        "end_highlands, END",
        "end_midlands, END",
        "end_barrens, END",
        "small_end_islands, END",
        "dripstone_caves, OTHER",
        "lush_caves, OTHER",
        "deep_dark, OTHER",
        "the_void, OTHER",
        "unknown_biome, OTHER"
    })
    void mapsBiomeKeysToGroups(String biome, BiomeGroup expected) {
        assertEquals(expected, BiomeGroup.of(biome));
        assertEquals(expected, BiomeGroup.of("minecraft:" + biome));
        assertEquals(expected, BiomeGroup.of("minecraft:" + biome.toUpperCase()));
    }

    @Test
    void typeUsesWorldcoreNamespaceInLowerCase() {
        assertEquals(new Key("worldcore", "forest"), BiomeGroup.FOREST.type());
        assertEquals("worldcore:forest", BiomeGroup.FOREST.type().toString());
        assertEquals("worldcore:other", BiomeGroup.OTHER.type().toString());
    }

    @Test
    void aRegionTypeGivesItsGroupAndAnyOtherTypeGivesOther() {
        for (BiomeGroup group : BiomeGroup.values()) {
            assertEquals(group, BiomeGroup.ofType(group.type()));
        }
        assertEquals(BiomeGroup.OTHER, BiomeGroup.ofType(new Key("someplugin", "forest")));
    }
}
