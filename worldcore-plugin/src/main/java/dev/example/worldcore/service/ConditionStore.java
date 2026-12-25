package dev.example.worldcore.service;

import dev.example.worldcore.api.Condition;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.storage.ConditionId;
import dev.example.worldcore.storage.ConditionRow;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WriteBehind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Region conditions, kept in memory and queued for saving. Main thread only.
 */
final class ConditionStore {

    private final Map<UUID, Map<Key, Condition>> rows = new HashMap<>();
    private final WriteBehind writer;
    private final LongSupplier clock;

    /**
     * Loads the stored conditions.
     *
     * @param snapshot the stored rows
     * @param writer receives every change for saving
     * @param clock current time in epoch milliseconds
     * @throws IllegalArgumentException if a stored row is invalid
     */
    ConditionStore(Snapshot snapshot, WriteBehind writer, LongSupplier clock) {
        this.writer = writer;
        this.clock = clock;
        for (ConditionRow row : snapshot.conditions()) {
            Key key = new Key(row.id().namespace(), row.id().name());
            Condition condition = new Condition(key, row.id().region(), row.value(), row.since());
            rows.computeIfAbsent(row.id().region(), region -> new HashMap<>()).put(key, condition);
        }
    }

    /**
     * Makes the given values the complete set of conditions with a key. The caller has validated the
     * values and resolved merged regions to their survivors. A value that did not change keeps its time.
     *
     * @param key the condition key
     * @param valueByRegion the value of each region that has the condition, by surviving region id
     */
    void replace(Key key, Map<UUID, String> valueByRegion) {
        long now = clock.getAsLong();
        for (UUID region : new ArrayList<>(rows.keySet())) {
            Map<Key, Condition> own = rows.get(region);
            if (own.containsKey(key) && !valueByRegion.containsKey(region)) {
                own.remove(key);
                if (own.isEmpty()) {
                    rows.remove(region);
                }
                writer.remove(new ConditionId(region, key.namespace(), key.name()));
            }
        }
        for (Map.Entry<UUID, String> entry : valueByRegion.entrySet()) {
            UUID region = entry.getKey();
            String value = entry.getValue();
            Condition current = find(region, key);
            if (current != null && current.value().equals(value)) {
                continue;
            }
            Condition condition = new Condition(key, region, value, now);
            rows.computeIfAbsent(region, id -> new HashMap<>()).put(key, condition);
            writer.put(new ConditionRow(new ConditionId(region, key.namespace(), key.name()), value, now));
        }
    }

    /**
     * Copies the conditions of a region, sorted by key text.
     *
     * @param region the surviving region id
     * @return an unmodifiable list of conditions
     */
    List<Condition> of(UUID region) {
        Map<Key, Condition> own = rows.get(region);
        if (own == null) {
            return List.of();
        }
        List<Condition> sorted = new ArrayList<>(own.values());
        sorted.sort(Comparator.comparing(condition -> condition.key().toString()));
        return Collections.unmodifiableList(sorted);
    }

    private Condition find(UUID region, Key key) {
        Map<Key, Condition> own = rows.get(region);
        return own == null ? null : own.get(key);
    }

    /**
     * Lists the namespaces that have at least one condition.
     *
     * @return the namespace names
     */
    Set<String> namespaces() {
        Set<String> names = new HashSet<>();
        for (Map<Key, Condition> own : rows.values()) {
            for (Key key : own.keySet()) {
                names.add(key.namespace());
            }
        }
        return names;
    }

    /**
     * Counts the conditions of a namespace, on every region.
     *
     * @param namespace the namespace name
     * @return the number of conditions
     */
    int countNamespace(String namespace) {
        int count = 0;
        for (Map<Key, Condition> own : rows.values()) {
            for (Key key : own.keySet()) {
                if (key.namespace().equals(namespace)) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * Removes every condition of one region. Each removal is queued for saving.
     *
     * @param region the region id
     */
    void removeRegion(UUID region) {
        Map<Key, Condition> own = rows.remove(region);
        if (own == null) {
            return;
        }
        for (Key key : own.keySet()) {
            writer.remove(new ConditionId(region, key.namespace(), key.name()));
        }
    }

    /**
     * Removes every condition of a namespace, on every region. Each removal is queued for saving.
     *
     * @param namespace the namespace name
     * @return the number of conditions removed
     */
    int removeNamespace(String namespace) {
        int removed = 0;
        Iterator<Map.Entry<UUID, Map<Key, Condition>>> regions = rows.entrySet().iterator();
        while (regions.hasNext()) {
            Map.Entry<UUID, Map<Key, Condition>> region = regions.next();
            Iterator<Key> keys = region.getValue().keySet().iterator();
            while (keys.hasNext()) {
                Key key = keys.next();
                if (key.namespace().equals(namespace)) {
                    keys.remove();
                    writer.remove(new ConditionId(region.getKey(), key.namespace(), key.name()));
                    removed++;
                }
            }
            if (region.getValue().isEmpty()) {
                regions.remove();
            }
        }
        return removed;
    }
}
