package dev.example.worldcore.service;

import dev.example.worldcore.api.Key;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.TagRow;
import dev.example.worldcore.storage.WriteBehind;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Region tags, kept in memory and queued for saving. Main thread only.
 */
final class TagStore {

    /** Unmodifiable sets, sorted by key text. A change replaces the set, so one that was handed out stays as it was. */
    private final Map<UUID, Set<Key>> rows = new HashMap<>();
    private final WriteBehind writer;

    /**
     * Loads the stored tags.
     *
     * @param snapshot the stored rows
     * @param writer receives every change for saving
     * @throws IllegalArgumentException if a stored tag is invalid
     */
    TagStore(Snapshot snapshot, WriteBehind writer) {
        this.writer = writer;
        Map<UUID, List<Key>> stored = new HashMap<>();
        for (TagRow row : snapshot.tags()) {
            stored.computeIfAbsent(row.region(), region -> new ArrayList<>()).add(Key.parse(row.tag()));
        }
        stored.forEach((region, tags) -> rows.put(region, sorted(tags)));
    }

    /**
     * Adds or removes a tag. Nothing is queued unless the tag changes.
     *
     * @param region the surviving region id
     * @param tag the tag
     * @param present true to add the tag, false to remove it
     */
    void set(UUID region, Key tag, boolean present) {
        if (has(region, tag) == present) {
            return;
        }
        List<Key> changed = new ArrayList<>(of(region));
        TagRow row = new TagRow(region, tag.toString());
        if (present) {
            changed.add(tag);
            writer.put(row);
        } else {
            changed.remove(tag);
            writer.remove(row);
        }
        if (changed.isEmpty()) {
            rows.remove(region);
        } else {
            rows.put(region, sorted(changed));
        }
    }

    /**
     * Removes every tag of one region. Each removal is queued for saving.
     *
     * @param region the region id
     */
    void removeRegion(UUID region) {
        Set<Key> own = rows.remove(region);
        if (own == null) {
            return;
        }
        for (Key tag : own) {
            writer.remove(new TagRow(region, tag.toString()));
        }
    }

    /**
     * Finds the regions that have a tag.
     *
     * @param tag the tag
     * @return the region ids
     */
    List<UUID> regionsWith(Key tag) {
        return rows.entrySet().stream().filter(row -> row.getValue().contains(tag)).map(Map.Entry::getKey).toList();
    }

    /**
     * Returns the tags of a region.
     *
     * @param region the surviving region id
     * @return an unmodifiable set of tags, sorted by key text, that later changes do not affect
     */
    Set<Key> of(UUID region) {
        return rows.getOrDefault(region, Set.of());
    }

    /** Whether a surviving region has a tag. */
    boolean has(UUID region, Key tag) {
        return of(region).contains(tag);
    }

    private static Set<Key> sorted(Collection<Key> tags) {
        List<Key> ordered = new ArrayList<>(tags);
        ordered.sort(Comparator.comparing(Key::toString));
        return Collections.unmodifiableSet(new LinkedHashSet<>(ordered));
    }
}
