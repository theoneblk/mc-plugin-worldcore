package dev.example.worldcore.geo;

import dev.example.worldcore.api.BiomeGroup;

import java.util.Objects;
import java.util.function.Predicate;

/**
 * Builds region names of the form {@code Adjective Landform}, with the word lists chosen per
 * {@link BiomeGroup}. Names are deterministic for a seed and cell, and unique among the names the
 * caller has taken.
 */
public final class RegionNames {

    private static final long SALT_NAME = 5;

    private static final String[] FOREST_ADJECTIVES = {
        "Ashen", "Mossy", "Emerald", "Whispering", "Tangled", "Verdant", "Misty", "Ancient", "Silent",
        "Dappled", "Gloaming", "Briar", "Shadowed", "Sunlit", "Wild", "Oaken", "Thorny", "Elder", "Gnarled",
        "Sylvan", "Dense", "Hushed", "Lush", "Rustling", "Shaded", "Murmuring", "Hidden", "Deep", "Quiet",
        "Green", "Gentle", "Moonlit", "Bramble", "Velvet", "Sleepy", "Storied"
    };
    private static final String[] FOREST_LANDFORMS = {
        "Woods", "Weald", "Glade", "Grove", "Thicket", "Copse", "Coppice", "Brake", "Holt", "Dell",
        "Spinney", "Forest"
    };

    private static final String[] PLAINS_ADJECTIVES = {
        "Golden", "Open", "Rolling", "Amber", "Quiet", "Wheaten", "Broad", "Sunlit", "Pale", "Gentle",
        "Lone", "Distant", "Dusty", "Harvest", "Silver", "Windswept", "Sunny", "Verdant", "Level", "Breezy",
        "Wide", "Endless", "Tawny", "Honeyed", "Barley", "Sweet", "Clover", "Bright", "Calm", "Mellow",
        "Lazy", "Summer", "Fair", "Serene", "Drowsy", "Yellow"
    };
    private static final String[] PLAINS_LANDFORMS = {
        "Downs", "Fields", "Meadows", "Steppe", "Prairie", "Heath", "Pastures", "Grasslands", "Lea", "Wolds",
        "Plain", "Lowlands"
    };

    private static final String[] DESERT_ADJECTIVES = {
        "Scorched", "Sunbleached", "Burning", "Red", "Parched", "Dry", "Sable", "Ochre", "Shifting", "Silent",
        "Bleached", "Dusky", "Glaring", "Ember", "Bone", "Sunbaked", "Arid", "Barren", "Thirsty", "Searing",
        "Blistering", "Cracked", "Rust", "Dusted", "Sunscorched", "Tawny", "Golden", "Windcarved", "Salted",
        "Vast", "Lonesome", "Hot", "Stark", "Scoured", "Smoldering", "Empty"
    };
    private static final String[] DESERT_LANDFORMS = {
        "Sands", "Wastes", "Dunes", "Mesas", "Flats", "Basin", "Oases", "Plateaus", "Canyons", "Erg",
        "Badlands", "Playas"
    };

    private static final String[] MOUNTAIN_ADJECTIVES = {
        "Grey", "Jagged", "High", "Storm", "Iron", "Thunder", "Stone", "Cold", "Broken", "Craggy", "Lofty",
        "Sharp", "Dark", "Eagle", "Frost", "Rugged", "Snowcapped", "Windy", "Granite", "Shattered", "Towering",
        "Sheer", "Rocky", "Hoary", "Steep", "Cloudy", "Gaunt", "Ironclad", "Ancient", "Bleak", "Austere",
        "Harsh", "Lonely", "Raw", "Hard", "Wild"
    };
    private static final String[] MOUNTAIN_LANDFORMS = {
        "Peaks", "Ridges", "Spires", "Bluffs", "Summits", "Cliffs", "Pinnacles", "Tors", "Escarpments", "Fells",
        "Heights", "Scarps"
    };

    private static final String[] SNOW_ADJECTIVES = {
        "Frozen", "White", "Glacial", "Pale", "Frosted", "Winter", "Silent", "Blue", "Drifting", "Howling",
        "Bitter", "Crystal", "Silver", "Still", "Arctic", "Rimed", "Icy", "Snowbound", "Polar", "Glassy",
        "Bleak", "Hushed", "Sleeting", "Boreal", "Hoary", "Gelid", "Windscoured", "Snowy", "Crisp", "Brittle",
        "Stark", "Endless", "Sunless", "Ashen", "Wintry", "Numb"
    };
    private static final String[] SNOW_LANDFORMS = {
        "Tundra", "Barrens", "Icefalls", "Expanse", "Permafrost", "Floes", "Shelves", "Crevasses", "Moraines",
        "Nunataks", "Hummocks", "Sastrugi"
    };

    private static final String[] SWAMP_ADJECTIVES = {
        "Murky", "Sodden", "Reedy", "Fetid", "Still", "Greenish", "Sunken", "Brackish", "Gloomy", "Inky",
        "Tangled", "Soggy", "Misty", "Rotten", "Lichened", "Stagnant", "Sluggish", "Oozing", "Dank", "Humid",
        "Heavy", "Drowned", "Muddy", "Ashen", "Hidden", "Dim", "Weeping", "Rank", "Sallow", "Mossy", "Foggy",
        "Toxic", "Dismal", "Creeping", "Boggy", "Venomous"
    };
    private static final String[] SWAMP_LANDFORMS = {
        "Fens", "Marshes", "Bogs", "Mires", "Sloughs", "Quagmire", "Wetlands", "Swales", "Morasses", "Carrs",
        "Backwaters", "Moors"
    };

    private static final String[] OCEAN_ADJECTIVES = {
        "Azure", "Tidal", "Salt", "Wide", "Sapphire", "Sunken", "Stormy", "Silver", "Rolling", "Coral", "Foamy",
        "Pale", "Restless", "Cerulean", "Abyssal", "Briny", "Glassy", "Calm", "Swelling", "Boundless",
        "Turquoise", "Teal", "Seagreen", "Vast", "Cold", "Dark", "Lonely", "Wild", "Swift", "Gentle",
        "Shimmering", "Salty", "Mirrored", "Blue", "Limitless", "Deep"
    };
    private static final String[] OCEAN_LANDFORMS = {
        "Shoals", "Reaches", "Banks", "Trenches", "Sounds", "Straits", "Gulfs", "Basins", "Channels", "Shelves",
        "Reefs", "Currents"
    };

    private static final String[] RIVER_ADJECTIVES = {
        "Winding", "Silver", "Rushing", "Clear", "Quiet", "Reedy", "Swift", "Murmuring", "Gentle", "Misty",
        "Glassy", "Meandering", "Babbling", "Cool", "Green", "Shallow", "Old", "Willowed", "Lazy", "Sparkling",
        "Pebbled", "Wandering", "Bright", "Foaming", "Muddy", "Singing", "Still", "Dappled", "Restless", "Broad",
        "Amber", "Ferny", "Trickling", "Hidden", "Sunlit", "Deep"
    };
    private static final String[] RIVER_LANDFORMS = {
        "Fords", "Banks", "Bends", "Rapids", "Narrows", "Waters", "Currents", "Eddies", "Crossings", "Runs",
        "Pools", "Riverlands"
    };

    private static final String[] JUNGLE_ADJECTIVES = {
        "Vined", "Steaming", "Emerald", "Verdant", "Howling", "Lush", "Dense", "Tangled", "Dripping", "Canopied",
        "Jade", "Humid", "Green", "Ember", "Hidden", "Ancient", "Sweltering", "Teeming", "Savage", "Feral",
        "Roaring", "Mossy", "Overgrown", "Wild", "Rampant", "Primal", "Tropical", "Vibrant", "Luminous",
        "Buzzing", "Sunless", "Heavy", "Musky", "Fierce", "Sultry", "Thriving"
    };
    private static final String[] JUNGLE_LANDFORMS = {
        "Thickets", "Ravines", "Groves", "Falls", "Glades", "Basins", "Gorges", "Valleys", "Streams", "Terraces",
        "Lagoons", "Bluffs"
    };

    private static final String[] NETHER_ADJECTIVES = {
        "Crimson", "Warped", "Burning", "Ashen", "Smoldering", "Sulfurous", "Scorched", "Molten", "Blazing",
        "Scarlet", "Hellish", "Infernal", "Searing", "Ember", "Bleeding", "Ruined", "Cinder", "Hollow", "Fiery",
        "Sooty", "Choking", "Cursed", "Haunted", "Lost", "Gloomy", "Dead", "Forsaken", "Obsidian", "Charred",
        "Pallid", "Lurid", "Rotten", "Violet", "Ashy", "Vile", "Sinister"
    };
    private static final String[] NETHER_LANDFORMS = {
        "Wastes", "Forests", "Valleys", "Deltas", "Bastions", "Fields", "Caverns", "Lakes", "Pits", "Crags",
        "Chasms", "Spires"
    };

    private static final String[] END_ADJECTIVES = {
        "Void", "Violet", "Obsidian", "Silent", "Pale", "Endless", "Shattered", "Barren", "Lonely", "Floating",
        "Dim", "Gray", "Withered", "Starless", "Dusky", "Eternal", "Cold", "Forsaken", "Abandoned", "Haunted",
        "Sunless", "Desolate", "Ashen", "Drifting", "Hollow", "Glowing", "Purple", "Black", "Hushed", "Ruined",
        "Lost", "Bleak", "Ancient", "Infinite", "Gleaming", "Shadowed"
    };
    private static final String[] END_LANDFORMS = {
        "Isles", "Islands", "Midlands", "Highlands", "Expanse", "Reaches", "Shores", "Wastes", "Plateaus", "Rifts",
        "Outskirts", "Peaks"
    };

    private static final String[] OTHER_ADJECTIVES = {
        "Dripping", "Dark", "Hidden", "Sunken", "Echoing", "Murky", "Silent", "Glowing", "Deep", "Ancient",
        "Crystal", "Damp", "Lurking", "Sealed", "Forgotten", "Lonely", "Still", "Shrouded", "Shadowy", "Lichened",
        "Mossy", "Gloomy", "Bottomless", "Yawning", "Hollowed", "Labyrinthine", "Twisting", "Boundless", "Empty",
        "Cold", "Vaulted", "Subterranean", "Stony", "Buried", "Nameless", "Forsaken"
    };
    private static final String[] OTHER_LANDFORMS = {
        "Caverns", "Grottos", "Depths", "Galleries", "Chambers", "Tunnels", "Pits", "Chasms", "Warrens", "Passages",
        "Recesses", "Sinks"
    };

    private RegionNames() {
    }

    /**
     * Picks a name for a cell. The first candidate is chosen by a hash of the seed and cell, then the
     * candidates are visited in a fixed order that steps through every combination. The first one the
     * caller has not taken is returned. If every combination is taken, the first candidate gets a numeral
     * suffix: {@code " 2"}, then {@code " 3"}, and so on.
     *
     * @param seed the world seed
     * @param cell the cell being named
     * @param group the biome group of the cell, which selects the word lists
     * @param taken tells whether a name is already in use; must return false for some name eventually
     * @return the chosen name, at most 40 characters for the built-in lists
     * @throws NullPointerException if any argument is null
     */
    public static String nameFor(long seed, Cell cell, BiomeGroup group, Predicate<String> taken) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(taken, "taken");
        String[] adjectives = adjectives(group);
        String[] landforms = landforms(group);
        int landCount = landforms.length;
        int total = adjectives.length * landCount;
        int stride = coprimeStride(landCount + 1, total);
        int start = (int) Math.floorMod(Partition.hash(seed, cell.x(), cell.z(), SALT_NAME), (long) total);
        for (int i = 0; i < total; i++) {
            int k = (int) Math.floorMod(start + (long) i * stride, (long) total);
            String name = adjectives[k / landCount] + " " + landforms[k % landCount];
            if (!taken.test(name)) {
                return name;
            }
        }
        String base = adjectives[start / landCount] + " " + landforms[start % landCount];
        for (int n = 2; ; n++) {
            String name = base + " " + n;
            if (!taken.test(name)) {
                return name;
            }
        }
    }

    /**
     * Returns the adjectives used for a group.
     *
     * @param group the biome group
     * @return the word list, which must not be modified
     */
    static String[] adjectives(BiomeGroup group) {
        return switch (group) {
            case FOREST -> FOREST_ADJECTIVES;
            case PLAINS -> PLAINS_ADJECTIVES;
            case DESERT -> DESERT_ADJECTIVES;
            case MOUNTAIN -> MOUNTAIN_ADJECTIVES;
            case SNOW -> SNOW_ADJECTIVES;
            case SWAMP -> SWAMP_ADJECTIVES;
            case OCEAN -> OCEAN_ADJECTIVES;
            case RIVER -> RIVER_ADJECTIVES;
            case JUNGLE -> JUNGLE_ADJECTIVES;
            case NETHER -> NETHER_ADJECTIVES;
            case END -> END_ADJECTIVES;
            case OTHER -> OTHER_ADJECTIVES;
        };
    }

    /**
     * Returns the landforms used for a group.
     *
     * @param group the biome group
     * @return the word list, which must not be modified
     */
    static String[] landforms(BiomeGroup group) {
        return switch (group) {
            case FOREST -> FOREST_LANDFORMS;
            case PLAINS -> PLAINS_LANDFORMS;
            case DESERT -> DESERT_LANDFORMS;
            case MOUNTAIN -> MOUNTAIN_LANDFORMS;
            case SNOW -> SNOW_LANDFORMS;
            case SWAMP -> SWAMP_LANDFORMS;
            case OCEAN -> OCEAN_LANDFORMS;
            case RIVER -> RIVER_LANDFORMS;
            case JUNGLE -> JUNGLE_LANDFORMS;
            case NETHER -> NETHER_LANDFORMS;
            case END -> END_LANDFORMS;
            case OTHER -> OTHER_LANDFORMS;
        };
    }

    /** Returns the first value at or above the start that shares no factor with the total. */
    private static int coprimeStride(int start, int total) {
        int stride = start;
        while (gcd(stride, total) != 1) {
            stride++;
        }
        return stride;
    }

    private static int gcd(int a, int b) {
        int x = a;
        int y = b;
        while (y != 0) {
            int t = x % y;
            x = y;
            y = t;
        }
        return x;
    }
}
