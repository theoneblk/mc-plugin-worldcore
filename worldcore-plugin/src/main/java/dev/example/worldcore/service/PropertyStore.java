package dev.example.worldcore.service;

import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.PropertyKey;
import dev.example.worldcore.api.Stamped;
import dev.example.worldcore.storage.PropertyId;
import dev.example.worldcore.storage.PropertyRow;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WriteBehind;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Property values of worlds and regions, kept in memory and queued for saving. Main thread only.
 *
 * <p>Doubles are stored as their {@link Double#toString} text, so a stored value reads back exactly.
 */
final class PropertyStore {

    private static final String STRING = "STRING";
    private static final String DOUBLE = "DOUBLE";

    private final Map<UUID, Map<Key, PropertyRow>> rows = new HashMap<>();
    private final WriteBehind writer;
    private final LongSupplier clock;

    /**
     * Loads the stored properties.
     *
     * @param snapshot the stored rows
     * @param writer receives every change
     * @param clock current time in epoch milliseconds
     */
    PropertyStore(Snapshot snapshot, WriteBehind writer, LongSupplier clock) {
        this.writer = writer;
        this.clock = clock;
        for (PropertyRow row : snapshot.properties()) {
            Key key = new Key(row.id().namespace(), row.id().name());
            rows.computeIfAbsent(row.id().target(), target -> new HashMap<>()).put(key, row);
        }
    }

    /**
     * Sets a value. An equal value of the same type changes nothing, so the time stays.
     *
     * @param target the world or region id
     * @param key the typed key, already checked
     * @param value the value, already checked
     * @param <T> the value type
     */
    <T> void set(UUID target, PropertyKey<T> key, T value) {
        String type = valueType(key.type());
        String encoded = encode(value);
        PropertyRow current = find(target, key.key());
        if (current != null && current.valueType().equals(type) && current.value().equals(encoded)) {
            return;
        }
        PropertyRow row = new PropertyRow(new PropertyId(target, key.key().namespace(), key.key().name()),
                type, encoded, clock.getAsLong());
        rows.computeIfAbsent(target, id -> new HashMap<>()).put(key.key(), row);
        writer.put(row);
    }

    /**
     * Reads a value. Empty if it is absent or stored with another type.
     *
     * @param target the world or region id
     * @param key the typed key
     * @param <T> the value type
     * @return the stamped value
     */
    <T> Optional<Stamped<T>> get(UUID target, PropertyKey<T> key) {
        PropertyRow row = find(target, key.key());
        if (row == null || !row.valueType().equals(valueType(key.type()))) {
            return Optional.empty();
        }
        return Optional.of(new Stamped<>(key.type().cast(decode(row)), row.writtenAt()));
    }

    /**
     * Removes a value. Removing an absent value does nothing and queues nothing.
     *
     * @param target the world or region id
     * @param key the key
     */
    void clear(UUID target, Key key) {
        Map<Key, PropertyRow> own = rows.get(target);
        if (own == null || own.remove(key) == null) {
            return;
        }
        if (own.isEmpty()) {
            rows.remove(target);
        }
        writer.remove(new PropertyId(target, key.namespace(), key.name()));
    }

    /**
     * Copies every property of a target, sorted by the key text.
     *
     * @param target the world or region id
     * @return an unmodifiable map of key to stamped value
     */
    Map<Key, Stamped<?>> of(UUID target) {
        Map<Key, PropertyRow> own = rows.get(target);
        if (own == null) {
            return Map.of();
        }
        Map<Key, Stamped<?>> sorted = new TreeMap<>(Comparator.comparing(Key::toString));
        for (Map.Entry<Key, PropertyRow> entry : own.entrySet()) {
            sorted.put(entry.getKey(), new Stamped<>(decode(entry.getValue()), entry.getValue().writtenAt()));
        }
        return Collections.unmodifiableMap(sorted);
    }

    private PropertyRow find(UUID target, Key key) {
        Map<Key, PropertyRow> own = rows.get(target);
        return own == null ? null : own.get(key);
    }

    private static String valueType(Class<?> type) {
        return type == Double.class ? DOUBLE : STRING;
    }

    private static String encode(Object value) {
        return value instanceof Double number ? Double.toString(number) : value.toString();
    }

    private static Object decode(PropertyRow row) {
        return DOUBLE.equals(row.valueType()) ? (Object) Double.valueOf(row.value()) : row.value();
    }

    /**
     * Lists the namespaces that have at least one property.
     *
     * @return the namespace names
     */
    Set<String> namespaces() {
        Set<String> names = new HashSet<>();
        for (Map<Key, PropertyRow> own : rows.values()) {
            for (Key key : own.keySet()) {
                names.add(key.namespace());
            }
        }
        return names;
    }

    /**
     * Counts the properties of a namespace, on every target.
     *
     * @param namespace the namespace name
     * @return the number of properties
     */
    int countNamespace(String namespace) {
        int count = 0;
        for (Map<Key, PropertyRow> own : rows.values()) {
            for (Key key : own.keySet()) {
                if (key.namespace().equals(namespace)) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * Removes every property of one target, such as a settlement that is being removed. Each removal is queued.
     *
     * @param target the world or region id
     */
    void removeTarget(UUID target) {
        Map<Key, PropertyRow> own = rows.remove(target);
        if (own == null) {
            return;
        }
        for (PropertyRow row : own.values()) {
            writer.remove(row.id());
        }
    }

    /**
     * Removes every property of a namespace, on every target. Each removal is queued for saving.
     *
     * @param namespace the namespace name
     * @return the number of properties removed
     */
    int removeNamespace(String namespace) {
        int removed = 0;
        Iterator<Map<Key, PropertyRow>> targets = rows.values().iterator();
        while (targets.hasNext()) {
            Map<Key, PropertyRow> own = targets.next();
            Iterator<PropertyRow> props = own.values().iterator();
            while (props.hasNext()) {
                PropertyRow row = props.next();
                if (row.id().namespace().equals(namespace)) {
                    props.remove();
                    writer.remove(row.id());
                    removed++;
                }
            }
            if (own.isEmpty()) {
                targets.remove();
            }
        }
        return removed;
    }
}
