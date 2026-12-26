package dev.example.worldcore.api;

import dev.example.worldcore.api.actionbar.ActionBar;
import dev.example.worldcore.api.sidebar.Sidebar;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Entry point to the WorldCore data store.
 *
 * <p>Everything in this API is main-thread only and in memory, except {@link #history}, whose future
 * completes on a storage thread. Call the rest from the server main thread. Writes are held in memory
 * until {@link Namespace#flush()} completes or the plugin saves them.
 *
 * <p>Property rules:
 * <ul>
 *   <li>Any world or region UUID is accepted as a property target. WorldCore does not check that it
 *       exists. The id of a merged region means the surviving region.</li>
 *   <li>{@link #property} returns empty if the value is absent or stored with another type.</li>
 *   <li>Setting a value equal to the current one (same type) does nothing, so {@code writtenAt} is the
 *       time the value last changed.</li>
 * </ul>
 *
 * <p>Condition, tag and history rules:
 * <ul>
 *   <li>{@link #conditions} lists the conditions of a region sorted by key text. {@link #tags} lists
 *       the tags of a region. Both return unmodifiable copies.</li>
 *   <li>{@link #history} returns the events of a world or region, newest first. For a region it includes
 *       the history of the regions merged into it. It includes everything recorded before the call.</li>
 *   <li>{@link #query} returns empty, without calling the provider, if the chunk at the position is not
 *       loaded or no provider is registered for the key.</li>
 * </ul>
 */
public interface WorldCore {

    /** The type of a settlement, a village or town, stored as an overlay. */
    Key SETTLEMENT = new Key("worldcore", "settlement");

    /**
     * The shared query for the temperature at a block, on the scale of {@code Block#getTemperature}. Any
     * plugin may provide it with {@link Namespace#registerQuery}, one at a time, and any plugin may read it
     * with {@link #query}. It is empty while no plugin provides it.
     *
     * @since 1.1.0
     */
    Key TEMPERATURE = new Key("worldcore", "temperature");

    /**
     * Connects a plugin to the running WorldCore. Call it first in {@code onEnable}. If it throws, log the
     * message and disable the plugin.
     *
     * @param plugin the plugin that connects
     * @param builtAgainst always {@code ApiVersion.CURRENT}. The compiler copies that constant into the
     *     plugin's jar, so it is the version the plugin was built against and not the installed one
     * @return the running WorldCore
     * @throws IllegalStateException if WorldCore did not start, or its API version is not compatible
     */
    static WorldCore connect(Plugin plugin, String builtAgainst) {
        WorldCore service = plugin.getServer().getServicesManager().load(WorldCore.class);
        if (service == null) {
            throw new IllegalStateException("WorldCore is not running; see its startup error above.");
        }
        if (!ApiVersion.isCompatible(service.apiVersion(), builtAgainst)) {
            throw new IllegalStateException("WorldCore API " + service.apiVersion()
                    + " is not compatible with the " + builtAgainst + " this plugin was built against.");
        }
        return service;
    }

    /**
     * Returns the API version this WorldCore provides.
     *
     * @return the API version, such as {@code 1.1.0}
     */
    String apiVersion();

    /**
     * Finds the base region that covers a column of a world.
     *
     * @param world the world id
     * @param x block x coordinate
     * @param z block z coordinate
     * @return the base region, if one covers the column
     */
    Optional<Region> baseRegion(UUID world, int x, int z);

    /**
     * Finds a region by id.
     *
     * @param id the region id; the id of a merged region returns the surviving region
     * @return the region, if it exists
     */
    Optional<Region> region(UUID id);

    /**
     * Lists the base regions of a world.
     *
     * @param world the world id
     * @return the base regions, possibly empty
     */
    Collection<Region> baseRegions(UUID world);

    /**
     * Lists the overlays that cover a block, the first one first. Overlays are kept in this order: higher
     * priority first, then smaller volume, then earlier creation, then smaller id.
     *
     * <p>An overlay is listed only while its owner is active: {@code worldcore} and {@code worldcore:admin}
     * always are, and a plugin namespace only while an enabled plugin holds it. Lookups in inactive or
     * unknown worlds are empty. Overlay names need not be unique.
     *
     * @param world the world id
     * @param x the block x coordinate
     * @param y the block y coordinate
     * @param z the block z coordinate
     * @return an unmodifiable list of the overlays, possibly empty
     */
    List<Region> overlays(UUID world, int x, int y, int z);

    /**
     * Returns the first overlay of type {@link #SETTLEMENT} that covers a block, in the order of
     * {@link #overlays}.
     *
     * @param world the world id
     * @param x the block x coordinate
     * @param y the block y coordinate
     * @param z the block z coordinate
     * @return the settlement, if one covers the block
     */
    Optional<Region> settlement(UUID world, int x, int y, int z);

    /**
     * Lists every settlement of every world, sorted by name, then by id. Only settlements whose owner is
     * active are listed.
     *
     * @return an unmodifiable collection of the settlements
     */
    Collection<Region> settlements();

    /**
     * Reads a property of a world or a region.
     *
     * @param target a world id or a region id
     * @param key the typed property name
     * @param <T> the value type
     * @return the stamped value, if one is set
     */
    <T> Optional<Stamped<T>> property(UUID target, PropertyKey<T> key);

    /**
     * Lists the tags of a region. The id of a merged region means the surviving region.
     *
     * @param region the region id
     * @return an unmodifiable copy of the tags, possibly empty
     */
    Set<Key> tags(UUID region);

    /**
     * Lists the conditions of a region, sorted by key text. The id of a merged region means the surviving
     * region.
     *
     * @param region the region id
     * @return an unmodifiable copy of the conditions, possibly empty
     */
    List<Condition> conditions(UUID region);

    /**
     * Computes a value from the query registered for a key, at a block position.
     *
     * <p>The result is empty, without calling the provider, if the chunk is not loaded or no provider is
     * registered. A provider that throws, or returns NaN or infinity, also gives empty; the failure is
     * logged once per key.
     *
     * @param key the key the query was registered under; may belong to any namespace
     * @param world the world id
     * @param x block x coordinate
     * @param y block y coordinate
     * @param z block z coordinate
     * @return the computed value, if there is one
     */
    OptionalDouble query(Key key, UUID world, int x, int y, int z);

    /**
     * Reads the history of a world or region, newest first.
     *
     * <p>The events include everything recorded before this call. For a region they include the history of
     * the regions merged into it. The future completes on a storage thread, not the main thread, and fails
     * if recent events cannot be saved.
     *
     * @param target a world id or a region id
     * @param limit the most events to return, from 1 to 1000
     * @return a future of the events, each with its idempotency key as the plugin gave it
     * @throws IllegalArgumentException if the limit is outside 1 to 1000
     */
    CompletableFuture<List<HistoryEvent>> history(UUID target, int limit);

    /**
     * Claims the namespace for a plugin. The namespace is the plugin name in lower case.
     *
     * <p>The same plugin claiming again gets a working namespace. A namespace whose holder is disabled
     * can be claimed by another plugin; after that the old {@link Namespace} object throws
     * {@link IllegalStateException} from its write methods. The name {@code worldcore} is reserved.
     *
     * @param plugin the claiming plugin
     * @return the namespace for writing properties
     * @throws IllegalStateException if a different enabled plugin already holds the namespace, or the
     *     name is {@code worldcore}
     * @throws IllegalArgumentException if the plugin name in lower case is not a valid key part
     */
    Namespace claim(Plugin plugin);

    /**
     * Returns the shared action bar. Use it in place of {@code Player#sendActionBar}, so that plugins do
     * not overwrite each other.
     *
     * @return the action bar service
     */
    ActionBar actionBar();

    /** Returns the shared sidebar. Use it in place of a scoreboard of your own. */
    Sidebar sidebar();

    /**
     * Tells players something in chat, as a title or with a sound. Use it for everything except command
     * replies, which {@link Commands} sends. WorldCore decides who sees it: news is hidden from players who
     * used {@code /worldcore notices off} or lack the permission {@code worldcore.notices}, unless it is
     * about them, and answers are always shown.
     *
     * @param notice what to tell, and whom it concerns
     */
    void publish(Notice notice);

    /**
     * Says who is behind damage, a kill or an explosion.
     *
     * @return the shared answer to "which player did this"
     */
    Attackers attackers();

    /**
     * Lists everything that covers a block: its overlays, in the order of {@link #overlays}, then its base
     * region. Use it to find the first one with a tag.
     *
     * @return an unmodifiable list, possibly empty
     */
    default List<Region> regionsAt(UUID world, int x, int y, int z) {
        List<Region> regions = new ArrayList<>(overlays(world, x, y, z));
        baseRegion(world, x, z).ifPresent(regions::add);
        return Collections.unmodifiableList(regions);
    }

    /**
     * Names a place for players: "settlement in region", or only the one that exists.
     *
     * @return the name, or empty if neither covers the block
     */
    default Optional<String> placeName(UUID world, int x, int y, int z) {
        Optional<String> region = baseRegion(world, x, z).map(Region::name);
        Optional<String> settlement = settlement(world, x, y, z).map(Region::name);
        return settlement.isEmpty() ? region
                : Optional.of(settlement.get() + region.map(name -> " in " + name).orElse(""));
    }

    /**
     * Returns the name a player last joined with, also while they are offline.
     *
     * @return the name, or empty if they have not joined since WorldCore was installed
     */
    Optional<String> playerName(UUID player);

    /**
     * Finds a player by name, ignoring case. Never asks Mojang, which would block the server.
     *
     * @return the id of whoever last joined with the name, or empty if this server knows nobody with it
     */
    Optional<UUID> playerId(String name);

    /**
     * Adds a plugin's database to every {@link #backup} for as long as the plugin is enabled. Adding it again
     * replaces the earlier part.
     *
     * @param plugin the plugin, which also names the file
     * @param part saves and copies the plugin's data
     */
    void includeInBackup(Plugin plugin, BackupPart part);

    /**
     * Saves everything, then copies the databases of WorldCore and of every plugin that was
     * {@linkplain #includeInBackup included} to one new folder in WorldCore's {@code backups} folder. The
     * work is done off the main thread, and the future may complete there.
     *
     * @return a future of the folder; if any part fails it completes exceptionally and leaves no folder
     */
    CompletableFuture<Path> backup();
}
