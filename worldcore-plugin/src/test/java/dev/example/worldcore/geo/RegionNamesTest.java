package dev.example.worldcore.geo;

import dev.example.worldcore.api.BiomeGroup;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionNamesTest {

    private static final long SEED = 42L;
    private static final int MAX_NAME_LENGTH = 40;

    @Test
    void generatedNamesAreUniqueWithGrowingTakenSet() {
        for (BiomeGroup group : BiomeGroup.values()) {
            Set<String> taken = new HashSet<>();
            for (int i = 0; i < 2_000; i++) {
                String name = RegionNames.nameFor(SEED, new Cell(i, -i), group, taken::contains);
                assertTrue(taken.add(name), "duplicate name " + name + " for " + group);
                assertTrue(name.length() <= MAX_NAME_LENGTH, "name too long: " + name);
            }
        }
    }

    @Test
    void sameInputGivesSameName() {
        Cell cell = new Cell(-17, 933);
        String first = RegionNames.nameFor(SEED, cell, BiomeGroup.DESERT, name -> false);
        String second = RegionNames.nameFor(SEED, cell, BiomeGroup.DESERT, name -> false);
        assertEquals(first, second);
    }

    @Test
    void fallsBackToNumeralWhenEveryCombinationIsTaken() {
        Set<String> all = new HashSet<>();
        for (String adjective : RegionNames.adjectives(BiomeGroup.SNOW)) {
            for (String landform : RegionNames.landforms(BiomeGroup.SNOW)) {
                all.add(adjective + " " + landform);
            }
        }
        String name = RegionNames.nameFor(SEED, new Cell(3, 4), BiomeGroup.SNOW, all::contains);
        assertTrue(name.endsWith(" 2"), name);
        assertTrue(all.contains(name.substring(0, name.length() - 2)), name);
    }

    @Test
    void wordListsMeetMinimumSizesAndHaveNoDuplicates() {
        for (BiomeGroup group : BiomeGroup.values()) {
            String[] adjectives = RegionNames.adjectives(group);
            String[] landforms = RegionNames.landforms(group);
            assertTrue(adjectives.length >= 36, group + " adjectives: " + adjectives.length);
            assertTrue(landforms.length >= 12, group + " landforms: " + landforms.length);
            assertNoDuplicates(group, adjectives);
            assertNoDuplicates(group, landforms);
        }
    }

    @Test
    void adjectivesAndLandformsShareNoRoot() {
        for (BiomeGroup group : BiomeGroup.values()) {
            for (String adjective : RegionNames.adjectives(group)) {
                for (String landform : RegionNames.landforms(group)) {
                    assertFalse(sharesRoot(adjective, landform),
                        group + ": " + adjective + " and " + landform + " share a root");
                }
            }
        }
    }

    @Test
    void everyCombinationFitsInMaxLength() {
        for (BiomeGroup group : BiomeGroup.values()) {
            for (String adjective : RegionNames.adjectives(group)) {
                for (String landform : RegionNames.landforms(group)) {
                    assertTrue((adjective + " " + landform).length() <= MAX_NAME_LENGTH);
                }
            }
        }
    }

    private static void assertNoDuplicates(BiomeGroup group, String[] words) {
        Set<String> seen = new HashSet<>();
        for (String word : words) {
            assertTrue(seen.add(word.toLowerCase(Locale.ROOT)), group + " duplicate: " + word);
        }
    }

    /** Two words share a root when their first four letters (or fewer, for short words) match. */
    private static boolean sharesRoot(String a, String b) {
        String x = a.toLowerCase(Locale.ROOT);
        String y = b.toLowerCase(Locale.ROOT);
        int length = Math.min(4, Math.min(x.length(), y.length()));
        return x.regionMatches(0, y, 0, length);
    }
}
