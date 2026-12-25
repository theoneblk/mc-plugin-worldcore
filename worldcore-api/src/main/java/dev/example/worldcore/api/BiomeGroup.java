package dev.example.worldcore.api;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A coarse grouping of Minecraft biomes. It gives base regions their type and name, and is the one
 * classification every plugin shares.
 */
public enum BiomeGroup {
    FOREST,
    PLAINS,
    DESERT,
    MOUNTAIN,
    SNOW,
    SWAMP,
    OCEAN,
    RIVER,
    JUNGLE,
    NETHER,
    END,
    OTHER;

    /**
     * Substring rules, checked in order. A biome goes where its plants and animals fit, so a snowy taiga is a
     * forest and a meadow is plains. Specific entries come before the general ones they overlap.
     */
    private static final List<Rule> RULES = List.of(
        new Rule("nether_wastes", NETHER),
        new Rule("crimson_forest", NETHER),
        new Rule("warped_forest", NETHER),
        new Rule("soul_sand_valley", NETHER),
        new Rule("basalt_deltas", NETHER),
        new Rule("the_end", END),
        new Rule("end_highlands", END),
        new Rule("end_midlands", END),
        new Rule("end_barrens", END),
        new Rule("small_end_islands", END),
        new Rule("ocean", OCEAN),
        new Rule("river", RIVER),
        new Rule("swamp", SWAMP),
        new Rule("jungle", JUNGLE),
        new Rule("forest", FOREST),
        new Rule("taiga", FOREST),
        new Rule("grove", FOREST),
        new Rule("pale_garden", FOREST),
        new Rule("snow", SNOW),
        new Rule("frozen", SNOW),
        new Rule("ice", SNOW),
        new Rule("beach", OCEAN),
        new Rule("stony_shore", OCEAN),
        new Rule("plains", PLAINS),
        new Rule("meadow", PLAINS),
        new Rule("savanna", PLAINS),
        new Rule("desert", DESERT),
        new Rule("badlands", DESERT),
        new Rule("peak", MOUNTAIN),
        new Rule("hill", MOUNTAIN),
        new Rule("slope", MOUNTAIN)
    );

    /**
     * Maps a biome key to its group. Matching is on substrings of the part after the colon, ignoring case.
     * Biomes with no matching rule, such as caves and the void, map to {@link #OTHER}.
     *
     * @param biomeKey a key such as {@code minecraft:dark_forest} or {@code dark_forest}
     * @return the group of the biome
     * @throws NullPointerException if the key is null
     */
    public static BiomeGroup of(String biomeKey) {
        Objects.requireNonNull(biomeKey, "biomeKey");
        int colon = biomeKey.indexOf(':');
        String name = (colon >= 0 ? biomeKey.substring(colon + 1) : biomeKey).toLowerCase(Locale.ROOT);
        for (Rule rule : RULES) {
            if (name.contains(rule.fragment())) {
                return rule.group();
            }
        }
        return OTHER;
    }

    /**
     * Returns the key used to refer to this group, such as {@code worldcore:forest}.
     *
     * @return the key in the worldcore namespace
     */
    public Key type() {
        return new Key("worldcore", name().toLowerCase(Locale.ROOT));
    }

    /**
     * The biome group of a base region. This is WorldCore's decision for the whole region, so plugins that use it
     * always agree with the region's type, also after an administrator changes it.
     *
     * @param type a region's type
     * @return the group with that type, or {@link #OTHER} for a type that is no biome group
     */
    public static BiomeGroup ofType(Key type) {
        Objects.requireNonNull(type, "type");
        for (BiomeGroup group : values()) {
            if (group.type().equals(type)) {
                return group;
            }
        }
        return OTHER;
    }

    private record Rule(String fragment, BiomeGroup group) {
    }
}
