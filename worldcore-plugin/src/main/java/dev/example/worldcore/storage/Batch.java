package dev.example.worldcore.storage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * An immutable set of changes to save together. A region or property or condition mapped to an empty
 * Optional is deleted. A tag mapped to false is removed. History rows keep their recording order, and only the first
 * row for each idempotency key is kept.
 *
 * @param worlds worlds to save, by id
 * @param regions regions to save, by id; an empty Optional deletes the region
 * @param properties properties to save or delete, by identity
 * @param conditions conditions to save or delete, by identity
 * @param tags tags to save ({@code true}) or remove ({@code false}), by identity
 * @param history history rows to insert, in recording order
 * @param villages ignored villages to save
 * @param players player names to save
 */
public record Batch(
        Map<UUID, WorldRow> worlds,
        Map<UUID, Optional<RegionRow>> regions,
        Map<PropertyId, Optional<PropertyRow>> properties,
        Map<ConditionId, Optional<ConditionRow>> conditions,
        Map<TagRow, Boolean> tags,
        List<HistoryRow> history,
        List<IgnoredVillageRow> villages,
        List<PlayerRow> players,
        Map<PlacedBlockRow, Boolean> placedBlocks
) {

    /** Creates a batch with no ignored villages, players or placed blocks. */
    public Batch(Map<UUID, WorldRow> worlds, Map<UUID, Optional<RegionRow>> regions,
                 Map<PropertyId, Optional<PropertyRow>> properties,
                 Map<ConditionId, Optional<ConditionRow>> conditions, Map<TagRow, Boolean> tags,
                 List<HistoryRow> history) {
        this(worlds, regions, properties, conditions, tags, history, List.of(), List.of(), Map.of());
    }

    public Batch {
        worlds = Map.copyOf(worlds);
        regions = Map.copyOf(regions);
        properties = Map.copyOf(properties);
        conditions = Map.copyOf(conditions);
        tags = Map.copyOf(tags);
        history = firstPerKey(history);
        villages = List.copyOf(villages);
        players = List.copyOf(players);
        placedBlocks = Map.copyOf(placedBlocks);
    }

    /**
     * Tells whether the batch has no changes.
     *
     * @return true if there is nothing to save
     */
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Counts the changes in the batch.
     *
     * @return the number of rows of every kind in the batch
     */
    public int size() {
        return worlds.size() + regions.size() + properties.size() + conditions.size() + tags.size()
                + history.size() + villages.size() + players.size() + placedBlocks.size();
    }

    private static List<HistoryRow> firstPerKey(List<HistoryRow> rows) {
        Map<String, HistoryRow> first = new LinkedHashMap<>();
        for (HistoryRow row : rows) {
            first.putIfAbsent(row.idempotencyKey(), row);
        }
        return List.copyOf(first.values());
    }
}
