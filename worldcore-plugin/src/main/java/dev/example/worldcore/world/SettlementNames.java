package dev.example.worldcore.world;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Ids and names for structures turned into settlements. The same structure always gets the same id, and its name
 * depends only on the id unless a settlement already uses it.
 */
public final class SettlementNames {

    private static final List<String> FIRST = List.of("Oak", "Ash", "Stone", "River", "Fern", "Amber", "Frost",
            "Raven", "Copper", "Willow", "Birch", "Thorn", "Mill", "Elder", "Fox", "Salt", "Moss", "High", "Wolf",
            "Clay", "Honey", "Iron", "Sun", "Marsh");
    private static final List<String> LAST = List.of("hollow", "ford", "haven", "wick", "stead", "brook", "field",
            "crest", "ton", "dale", "gate", "reach", "mere", "watch", "barrow", "fell");

    private SettlementNames() {
    }

    /**
     * Builds the id of a structure from its structure, its world and the chunk of its box centre.
     *
     * @param structureKey the structure's key, such as {@code minecraft:village_plains}
     * @param world the world's name, or empty for the main world
     * @param chunkX the chunk column of the box centre
     * @param chunkZ the chunk row of the box centre
     * @return the id, such as {@code village_plains_3_-4}
     */
    public static String idOf(String structureKey, String world, int chunkX, int chunkZ) {
        String structure = structureKey.substring(structureKey.indexOf(':') + 1);
        return slug(structure, 24) + "_" + (world.isEmpty() ? "" : slug(world, 16) + "_") + chunkX + "_" + chunkZ;
    }

    /**
     * Picks a name for a structure id that no settlement uses yet.
     *
     * @param id the structure id
     * @param usedNames the names of the existing settlements
     * @return a name from the lists, with a number such as {@code Oakhollow 2} once every combination is taken
     */
    public static String nameFor(String id, Collection<String> usedNames) {
        Set<String> taken = Set.copyOf(usedNames);
        int combinations = FIRST.size() * LAST.size();
        // Spread out neighbouring ids, whose hash codes are close together.
        int start = Math.floorMod(id.hashCode() * 0x9E3779B9 >>> 8, combinations);
        for (int round = 1; ; round++) {
            String suffix = round == 1 ? "" : " " + round;
            for (int i = 0; i < combinations; i++) {
                int pick = (start + i) % combinations;
                String name = FIRST.get(pick % FIRST.size()) + LAST.get(pick / FIRST.size()) + suffix;
                if (!taken.contains(name)) {
                    return name;
                }
            }
        }
    }

    private static String slug(String text, int maxLength) {
        String slug = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
        return slug.substring(0, Math.min(maxLength, slug.length()));
    }
}
