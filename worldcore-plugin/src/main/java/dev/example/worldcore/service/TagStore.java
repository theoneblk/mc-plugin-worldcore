package dev.example.worldcore.service;

import dev.example.worldcore.api.Key;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.TagRow;
import dev.example.worldcore.storage.WriteBehind;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Region tags, kept in memory and queued for saving. Main thread only.
 */
final class TagStore {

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
        for (TagRow row : snapshot.tags()) {
            rows.computeIfAbsent(row.region(), region -> new HashSet<>()).add(Key.parse(row.tag()));
        }
    }

    /**
     * Adds or removes a tag. Nothing is queued unless the tag changes.
     *
     * @param region the surviving region id
     * @param tag the tag
     * @param present true to add the tag, false to remove it
     */
    void set(UUID region, Key tag, boolean present) {
        Set<Key> own = rows.get(region);
        boolean has = own != null && own.contains(tag);
        if (has == present) {
            return;
        }
        TagRow row = new TagRow(region, tag.toString());
        if (present) {
            rows.computeIfAbsent(region, id -> new HashSet<>()).add(tag);
            writer.put(row);
        } else {
            own.remove(tag);
            if (own.isEmpty()) {
                rows.remove(region);
            }
            writer.remove(row);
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
     * Copies the tags of a region.
     *
     * @param region the surviving region id
     * @return an unmodifiable set of tags, sorted by key text
     */
    Set<Key> of(UUID region) {
        Set<Key> own = rows.get(region);
        if (own == null) {
            return Set.of();
        }
        Set<Key> sorted = new TreeSet<>(Comparator.comparing(Key::toString));
        sorted.addAll(own);
        return Collections.unmodifiableSet(sorted);
    }
}
