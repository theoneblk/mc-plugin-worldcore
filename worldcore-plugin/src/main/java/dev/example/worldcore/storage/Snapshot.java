package dev.example.worldcore.storage;

import java.util.List;
import java.util.Set;

/**
 * Everything read from storage at startup.
 *
 * @param worlds all stored worlds
 * @param regions all stored regions
 * @param properties all stored properties
 * @param conditions all stored region conditions
 * @param tags all stored region tags
 * @param historyNamespaces the namespaces that appear in stored history types, such as {@code alpha}
 * @param ignoredVillages the villages that discovery must not settle, by centre chunk
 * @param players the players and their names, the latest holder of a name last
 * @param placedBlocks the blocks players placed
 */
public record Snapshot(List<WorldRow> worlds, List<RegionRow> regions, List<PropertyRow> properties,
                       List<ConditionRow> conditions, List<TagRow> tags, Set<String> historyNamespaces,
                       List<IgnoredVillageRow> ignoredVillages, List<PlayerRow> players,
                       List<PlacedBlockRow> placedBlocks) {

    /** Creates a snapshot with no ignored villages, players or placed blocks. */
    public Snapshot(List<WorldRow> worlds, List<RegionRow> regions, List<PropertyRow> properties,
                    List<ConditionRow> conditions, List<TagRow> tags, Set<String> historyNamespaces) {
        this(worlds, regions, properties, conditions, tags, historyNamespaces, List.of(), List.of(), List.of());
    }

    public Snapshot {
        worlds = List.copyOf(worlds);
        regions = List.copyOf(regions);
        properties = List.copyOf(properties);
        conditions = List.copyOf(conditions);
        tags = List.copyOf(tags);
        historyNamespaces = Set.copyOf(historyNamespaces);
        ignoredVillages = List.copyOf(ignoredVillages);
        players = List.copyOf(players);
        placedBlocks = List.copyOf(placedBlocks);
    }
}
