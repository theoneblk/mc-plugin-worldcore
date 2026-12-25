package dev.example.worldcore.storage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The changes that {@link WriteBehind} has not handed to the storage yet. The maps mean the same as those of
 * {@link Batch}. Not thread-safe: {@link WriteBehind} guards it with its lock.
 */
final class PendingChanges {

    final Map<UUID, WorldRow> worlds = new HashMap<>();
    final Map<UUID, Optional<RegionRow>> regions = new HashMap<>();
    final Map<PropertyId, Optional<PropertyRow>> properties = new HashMap<>();
    final Map<ConditionId, Optional<ConditionRow>> conditions = new HashMap<>();
    final Map<TagRow, Boolean> tags = new HashMap<>();
    /** In recording order. */
    final List<HistoryRow> history = new ArrayList<>();
    final Set<IgnoredVillageRow> villages = new HashSet<>();
    final Map<UUID, PlayerRow> players = new HashMap<>();
    final Map<PlacedBlockRow, Boolean> placedBlocks = new HashMap<>();

    boolean isEmpty() {
        return size() == 0;
    }

    int size() {
        return worlds.size() + regions.size() + properties.size() + conditions.size() + tags.size()
                + history.size() + villages.size() + players.size() + placedBlocks.size();
    }

    /** Copies the changes. */
    Batch toBatch() {
        return new Batch(worlds, regions, properties, conditions, tags, history, List.copyOf(villages),
                List.copyOf(players.values()), placedBlocks);
    }

    /** Adds an older batch that was not saved. A row that was put or removed again since keeps its newer value. */
    void putBack(Batch batch) {
        batch.worlds().forEach(worlds::putIfAbsent);
        batch.regions().forEach(regions::putIfAbsent);
        batch.properties().forEach(properties::putIfAbsent);
        batch.conditions().forEach(conditions::putIfAbsent);
        batch.tags().forEach(tags::putIfAbsent);
        villages.addAll(batch.villages());
        batch.players().forEach(row -> players.putIfAbsent(row.id(), row));
        batch.placedBlocks().forEach(placedBlocks::putIfAbsent);
        // The older rows go before the newer ones. A newer row with the same key is dropped, since the
        // first recorded event wins.
        Set<String> olderKeys = new HashSet<>();
        batch.history().forEach(row -> olderKeys.add(row.idempotencyKey()));
        history.removeIf(row -> olderKeys.contains(row.idempotencyKey()));
        history.addAll(0, batch.history());
    }

    /** One line for each change, for the log. */
    List<String> describe() {
        List<String> unsaved = new ArrayList<>();
        for (WorldRow row : worlds.values()) {
            unsaved.add("world " + row.id() + " (" + row.name() + ")");
        }
        for (Map.Entry<UUID, Optional<RegionRow>> entry : regions.entrySet()) {
            unsaved.add(entry.getValue()
                    .map(row -> "region " + row.id() + " (" + row.name() + ") in world " + row.world())
                    .orElse("region " + entry.getKey() + " (removed)"));
        }
        for (Map.Entry<PropertyId, Optional<PropertyRow>> entry : properties.entrySet()) {
            PropertyId id = entry.getKey();
            String change = entry.getValue().map(row -> "set to " + row.value()).orElse("removed");
            unsaved.add("property " + id.namespace() + ":" + id.name() + " on " + id.target()
                    + " (" + change + ")");
        }
        for (Map.Entry<ConditionId, Optional<ConditionRow>> entry : conditions.entrySet()) {
            ConditionId id = entry.getKey();
            String change = entry.getValue().map(row -> "set to " + row.value()).orElse("removed");
            unsaved.add("condition " + id.namespace() + ":" + id.name() + " on " + id.region()
                    + " (" + change + ")");
        }
        for (Map.Entry<TagRow, Boolean> entry : tags.entrySet()) {
            unsaved.add("tag " + entry.getKey().tag() + " on " + entry.getKey().region()
                    + " (" + (entry.getValue() ? "added" : "removed") + ")");
        }
        for (HistoryRow row : history) {
            unsaved.add("history event " + row.type() + " on " + row.target());
        }
        if (!placedBlocks.isEmpty()) {
            unsaved.add("changes to " + placedBlocks.size() + " blocks that players placed");
        }
        for (IgnoredVillageRow row : villages) {
            unsaved.add("deleted village at chunk " + row.chunkX() + ", " + row.chunkZ() + " in world "
                    + row.world() + " (it may be found again)");
        }
        for (PlayerRow row : players.values()) {
            unsaved.add("name of player " + row.id() + " (" + row.name() + ")");
        }
        return unsaved;
    }
}
