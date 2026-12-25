package dev.example.worldcore.api;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import org.bukkit.block.Block;
import java.util.UUID;

/**
 * A plugin's write access to properties, conditions, history and queries. Keys and event types from
 * another namespace are rejected with {@link IllegalArgumentException}.
 *
 * <p>A namespace object stops working once another plugin has claimed the namespace after its holder
 * was disabled. Its write methods then throw {@link IllegalStateException}.
 *
 * <p>Conditions: {@link #replaceConditions} makes the map the complete set of conditions with that key.
 * Regions not in the map lose the condition. A region whose value is unchanged keeps its {@code since}
 * time; a new or changed value gets the current time. An empty map clears the key everywhere. Everything
 * is validated before anything changes.
 *
 * <p>History: {@link #record} ignores an event whose idempotency key this namespace has already recorded,
 * without an error.
 *
 * <p>Merged region ids mean the surviving region for every write, as they do for properties.
 */
public interface Namespace {

    /**
     * Returns the namespace name.
     *
     * @return the name, the plugin name in lower case
     */
    String name();

    /**
     * Sets a property on a world or a region.
     *
     * @param target a world id or a region id
     * @param key the typed property name; must belong to this namespace
     * @param value the value to store
     * @param <T> the value type
     * @throws IllegalArgumentException if the key belongs to another namespace
     */
    <T> void setProperty(UUID target, PropertyKey<T> key, T value);

    /**
     * Removes a property from a world or a region.
     *
     * @param target a world id or a region id
     * @param key the property name; must belong to this namespace
     * @throws IllegalArgumentException if the key belongs to another namespace
     */
    void clearProperty(UUID target, PropertyKey<?> key);

    /**
     * Makes the given map the complete set of conditions with this key. Regions not in the map lose the
     * condition. An empty map clears the key everywhere.
     *
     * <p>A region whose value is unchanged keeps its {@code since} time. A new or changed value gets the
     * current time. Nothing changes if any value is invalid.
     *
     * @param key the condition key; must belong to this namespace
     * @param valueByRegion the value of each region that has the condition
     * @throws IllegalArgumentException if the key belongs to another namespace, or a value is longer than
     *     1024 characters
     * @throws NullPointerException if the key, the map, a region id or a value is null
     */
    void replaceConditions(Key key, Map<UUID, String> valueByRegion);

    /**
     * Records an event in the history of a world or region. An event whose idempotency key this namespace
     * has already recorded is ignored without an error.
     *
     * @param event the event; its type must belong to this namespace
     * @throws IllegalArgumentException if the event type belongs to another namespace
     */
    void record(HistoryEvent event);

    /**
     * Registers the query for a key in this namespace, or for the shared {@link WorldCore#TEMPERATURE}.
     * Registering again replaces this plugin's earlier query. The query is dropped when this plugin is
     * disabled.
     *
     * @param key the key to register under; must belong to this namespace or be the shared key
     * @param query the query to call
     * @throws IllegalArgumentException if the key belongs to another namespace and is not shared
     * @throws IllegalStateException if another plugin already provides the shared key
     */
    void registerQuery(Key key, LocationQuery query);

    /**
     * Registers the entry fragment for a key in this namespace. Registering again replaces the earlier
     * fragment. The fragment is dropped when this plugin is disabled.
     *
     * @param key the key to register under; must belong to this namespace
     * @param fragment the fragment to call when a player enters a region
     * @throws IllegalArgumentException if the key belongs to another namespace
     */
    void registerFragment(Key key, EntryFragment fragment);

    /**
     * Asks WorldCore to remember which of these blocks players place, for {@link WorldCore#placedBlocks}. Choose as
     * few as you need, since each one is stored until it is gone. Replaces what this namespace asked for before,
     * and ends when the plugin is disabled; blocks that are already remembered stay so.
     *
     * @param blocks tells whether to remember a block that has just been placed
     * @throws IllegalStateException if this object is stale
     */
    void rememberPlaced(Predicate<Block> blocks);

    /**
     * Saves everything written so far.
     *
     * @return a future that completes when everything written so far is saved
     */
    CompletableFuture<Void> flush();

    /**
     * Creates a settlement owned by this namespace, or updates one this namespace owns.
     *
     * <p>A null id creates a settlement with a random id and priority 0. A known id updates the name, world
     * box, settlement type and landowner, and keeps the id, creation time, priority and owner. Saving identical values changes
     * nothing and fires no event. Creating a settlement records {@code worldcore:settlement_created} on it.
     * A change fires a {@link dev.example.worldcore.api.event.SettlementChangeEvent} after it is visible to
     * lookups. A change of only the settlement type or landowner fires none.
     *
     * @param spec the settlement; its id is null to create one
     * @return the settlement region after the save
     * @throws IllegalArgumentException if the id is unknown or is not a settlement
     * @throws IllegalStateException if the settlement is owned by someone else, or this object is stale
     */
    Region saveSettlement(SettlementSpec spec);

    /**
     * Removes a settlement that this namespace owns, with its properties, conditions and tags. Its history
     * is kept. An unknown id does nothing.
     *
     * @param id the settlement id
     * @throws IllegalArgumentException if the id is a known region that is not a settlement
     * @throws IllegalStateException if the settlement is owned by someone else, or this object is stale
     */
    void removeSettlement(UUID id);
}
