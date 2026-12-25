package dev.example.worldcore.service;

import dev.example.worldcore.api.actionbar.ActionBar;
import dev.example.worldcore.api.ApiVersion;
import dev.example.worldcore.api.Attackers;
import dev.example.worldcore.api.BackupPart;
import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Condition;
import dev.example.worldcore.api.Containers;
import dev.example.worldcore.api.Economy;
import dev.example.worldcore.api.EntryFragment;
import dev.example.worldcore.api.HistoryEvent;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.LocationQuery;
import dev.example.worldcore.api.Namespace;
import dev.example.worldcore.api.PropertyKey;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.SettlementSpec;
import dev.example.worldcore.api.Stamped;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.api.event.SettlementChangeEvent;
import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.api.Notice;
import dev.example.worldcore.api.sidebar.Sidebar;
import dev.example.worldcore.geo.Chunks;
import dev.example.worldcore.geo.Cell;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.geo.RegionNames;
import dev.example.worldcore.geo.Touching;
import dev.example.worldcore.storage.HistoryRow;
import dev.example.worldcore.storage.IgnoredVillageRow;
import dev.example.worldcore.storage.RegionRow;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WorldRow;
import dev.example.worldcore.storage.WriteBehind;
import org.bukkit.block.Block;
import org.bukkit.plugin.Plugin;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The WorldCore data store: worlds, base regions, properties, conditions, tags, history, queries and
 * entry fragments, kept in memory and saved through a {@link WriteBehind} queue. Main thread only, except
 * that the future of {@link #history} completes on the storage thread.
 */
public final class WorldCoreService implements WorldCore {

    private static final String OWNER = "worldcore";
    /** The namespace WorldCore uses for its own data. It is never orphaned and never purged. */
    public static final String RESERVED_NAMESPACE = NamespaceRegistry.RESERVED;

    /** The longest allowed region name, the size of the stored column. */
    public static final int MAX_NAME_LENGTH = 255;

    /** The history type of a merge. */
    public static final String REGION_MERGED = "worldcore:region_merged";
    private static final String REGION_CREATED = "worldcore:region_created";
    private static final String SETTLEMENT_CREATED = "worldcore:settlement_created";
    private static final int CHUNK_SIZE = 16;
    private static final int MAX_HISTORY_LIMIT = 1000;

    private final RegionStore regions;
    private final PropertyStore properties;
    private final ConditionStore conditions;
    private final TagStore tags;
    private final Map<Key, ProvidedQuery> queries = new HashMap<>();
    private final Map<Key, EntryFragment> fragments = new HashMap<>();
    /** The exception classes of failed settlement change listeners that have been logged. */
    private final Set<String> loggedListenerFailures = new HashSet<>();
    /** Keys whose query has already failed and been logged. */
    private final Set<Key> failedQueries = new HashSet<>();
    private final NamespaceRegistry namespaces = new NamespaceRegistry();
    /** Namespaces that have history rows. Read on the main thread; a purge removes from it on the writer thread. */
    private final Set<String> historyNamespaces = ConcurrentHashMap.newKeySet();
    private final WriteBehind writer;
    private final LongSupplier clock;
    private final LoadedChunks loadedChunks;
    private final Logger logger;
    private final ActionBar actionBar;
    private final Sidebar sidebar;
    private final Attackers attackers;
    private final Containers containers;
    private final PlacedBlockStore placedBlocks;
    private final Consumer<SettlementChangeEvent> settlementChanges;
    private final PlayerNames playerNames;
    private final Backups backups;
    /** Asked for names that nobody has joined with yet. Replaced by {@link #setNameFallback}. */
    private Function<String, UUID> nameFallback = name -> null;
    /** The owner check of overlay lookups, made once so that a lookup does not allocate it. */
    private final Predicate<Region> activeOwner = region -> ownerActive(region.owner());
    /** The history types that are kept, by age. Replaced by {@link #setRetention} when the config is read. */
    private HistoryRetention retention = HistoryRetention.KEEP_ALL;

    /** Structures that discovery must not settle, by the chunk of their box centre. */
    private final Set<IgnoredVillageRow> ignoredVillages = new HashSet<>();

    /**
     * Creates the service from the stored rows.
     *
     * @param snapshot everything stored, as loaded at startup
     * @param writer receives every change for saving
     * @param clock current time in epoch milliseconds
     * @param loadedChunks tells whether a chunk is loaded, before a location query runs
     * @param logger receives reports of failing queries
     * @param actionBar the shared action bar
     * @param sidebar the shared sidebar
     * @param attackers says who is behind damage
     * @param containers says whom containers belong to
     * @param settlementChanges receives every settlement change, after the change is visible to lookups
     * @throws IllegalArgumentException if a stored row is invalid
     */
    public WorldCoreService(Snapshot snapshot, WriteBehind writer, LongSupplier clock,
                            LoadedChunks loadedChunks, Logger logger, ActionBar actionBar, Sidebar sidebar,
                            Attackers attackers, Containers containers,
                            Consumer<SettlementChangeEvent> settlementChanges) {
        Objects.requireNonNull(snapshot, "snapshot");
        this.writer = Objects.requireNonNull(writer, "writer");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.loadedChunks = Objects.requireNonNull(loadedChunks, "loadedChunks");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.actionBar = Objects.requireNonNull(actionBar, "actionBar");
        this.sidebar = Objects.requireNonNull(sidebar, "sidebar");
        this.attackers = Objects.requireNonNull(attackers, "attackers");
        this.containers = Objects.requireNonNull(containers, "containers");
        this.settlementChanges = Objects.requireNonNull(settlementChanges, "settlementChanges");
        this.regions = new RegionStore(snapshot);
        this.properties = new PropertyStore(snapshot, writer, clock);
        this.conditions = new ConditionStore(snapshot, writer, clock);
        this.tags = new TagStore(snapshot, writer);
        this.playerNames = new PlayerNames(snapshot.players(), writer);
        this.backups = new Backups(writer);
        this.placedBlocks = new PlacedBlockStore(snapshot.placedBlocks(), writer);
        this.historyNamespaces.addAll(snapshot.historyNamespaces());
        this.ignoredVillages.addAll(snapshot.ignoredVillages());
    }

    /**
     * Registers a world as present on the server. A new world gets this seed and the default cell
     * size. A known world keeps its stored seed and cell size, takes the new name and becomes active.
     *
     * @param id the world id
     * @param name the world name
     * @param seed the world seed, used only for a new world
     */
    public void registerWorld(UUID id, String name, long seed) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        WorldRow existing = regions.world(id);
        WorldRow row = existing == null
                ? new WorldRow(id, name, seed, Partition.DEFAULT_CELL_SIZE, true)
                : new WorldRow(id, name, existing.seed(), existing.cellSize(), true);
        if (row.equals(existing)) {
            return;
        }
        regions.saveWorld(row);
        writer.put(row);
    }

    /**
     * Marks every world not in the set as inactive. Only rows that change are queued.
     *
     * @param present the ids of the worlds currently on the server
     */
    public void deactivateWorldsExcept(Set<UUID> present) {
        Objects.requireNonNull(present, "present");
        for (WorldRow row : regions.worldRows()) {
            if (row.active() && !present.contains(row.id())) {
                WorldRow inactive = new WorldRow(row.id(), row.name(), row.seed(), row.cellSize(), false);
                regions.saveWorld(inactive);
                writer.put(inactive);
            }
        }
    }

    /**
     * Returns the partition of a world, if the world is active.
     *
     * @param world the world id
     * @return the partition, empty unless the world is active
     */
    public Optional<Partition> partition(UUID world) {
        return Optional.ofNullable(activePartition(world));
    }

    /**
     * Tells whether a record exists at a cell, merged or not.
     *
     * @param world the world id
     * @param cell the cell
     * @return true if a record exists
     */
    public boolean hasRegion(UUID world, Cell cell) {
        return regions.hasCell(world, cell);
    }

    /**
     * Returns the base region of a cell, creating it once if it does not exist yet. A new region gets
     * a random id, the owner {@code worldcore}, the type of the group and a generated name.
     *
     * @param world the world id; must be active
     * @param cell the cell
     * @param group the biome group of the cell
     * @return the region, or the surviving region if the cell already has a record
     * @throws IllegalStateException if the world is inactive or unknown, or the cell's record does not
     *     resolve to a surviving region
     */
    public Region materialise(UUID world, Cell cell, BiomeGroup group) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(group, "group");
        Partition partition = activePartition(world);
        if (partition == null) {
            throw new IllegalStateException("World is not active: " + world);
        }
        if (regions.hasCell(world, cell)) {
            return regions.atCell(world, cell).orElseThrow(() -> new IllegalStateException(
                    "The region at " + cell + " has no surviving region"));
        }
        String name = RegionNames.nameFor(partition.seed(), cell, group,
                candidate -> regions.nameTaken(world, candidate));
        RegionRow row = new RegionRow(UUID.randomUUID(), world, cell.x(), cell.z(), name,
                group.type().toString(), OWNER, clock.getAsLong(), null);
        Region region = regions.add(row);
        writer.put(row);
        queueHistory(new HistoryRow(region.id(), REGION_CREATED, row.createdAt(), name,
                "worldcore:region_created:" + region.id()));
        return region;
    }

    /**
     * Copies the properties of a world or region, sorted by key text.
     *
     * @param target the world or region id
     * @return an unmodifiable copy of key to stamped value
     */
    public Map<Key, Stamped<?>> properties(UUID target) {
        return properties.of(survivingTarget(target));
    }

    /**
     * Sets or removes a tag on a region. Nothing is queued unless the tag changes.
     *
     * @param region the region id; a merged region means its survivor
     * @param tag the tag
     * @param present true to add the tag, false to remove it
     */
    public boolean setTag(UUID region, Key tag, boolean present) {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(tag, "tag");
        UUID target = survivingTarget(region);
        boolean changed = tags.of(target).contains(tag) != present;
        tags.set(target, tag, present);
        return changed;
    }

    /**
     * Saves every change made so far. The future completes on the writer thread once the changes are stored,
     * and fails if saving failed.
     *
     * @return a future that completes when the changes are saved
     */
    public CompletableFuture<Void> save() {
        return writer.flush();
    }

    /**
     * Renames a base region. Base names are unique per world, ignoring case.
     *
     * @param id the region or merged record id
     * @param name the new name, not blank and at most 255 characters
     * @return the renamed region
     * @throws IllegalArgumentException if the id is not a base region, the name is not allowed, or it is taken
     */
    public Region renameBase(UUID id, String name) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Region base = requireBase(id);
        if (name.isBlank() || name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("A region name must be 1 to " + MAX_NAME_LENGTH + " characters.");
        }
        RegionRow row = regions.record(base.id());
        if (!row.name().equalsIgnoreCase(name) && regions.nameTaken(base.world(), name)) {
            throw new IllegalArgumentException("Another region in this world is already named " + name + ".");
        }
        RegionRow changed = row.withName(name);
        writer.put(changed);
        regions.replaceRecord(changed);
        return regions.byId(base.id()).orElseThrow();
    }

    /**
     * Changes the type of a base region.
     *
     * @param id the region or merged record id
     * @param type the new type
     * @return the changed region
     * @throws IllegalArgumentException if the id is not a base region
     */
    public Region retypeBase(UUID id, Key type) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Region base = requireBase(id);
        RegionRow changed = regions.record(base.id()).withType(type.toString());
        writer.put(changed);
        regions.replaceRecord(changed);
        return regions.byId(base.id()).orElseThrow();
    }

    /**
     * Merges base region {@code second} into {@code first}, which survives. The two must be in the same world
     * and touch. The properties and conditions of {@code second} are deleted, its tags are added to the survivor,
     * and its history stays under its own id, which resolves to the survivor. This cannot be undone.
     *
     * @param first the region that survives
     * @param second the region that is merged into the survivor
     * @return the surviving region
     * @throws IllegalArgumentException if a region is not a base region, they are the same region or already
     *     merged, they are in different worlds, or they do not touch
     */
    public Region mergeBase(UUID first, UUID second) {
        checkMerge(first, second);
        Region survivor = requireBase(first);
        Region merged = requireBase(second);
        UUID survivorId = survivor.id();
        UUID mergedId = merged.id();
        for (Key tag : tags.of(mergedId)) {
            tags.set(survivorId, tag, true);
        }
        properties.removeTarget(mergedId);
        conditions.removeRegion(mergedId);
        tags.removeRegion(mergedId);
        RegionRow changed = regions.record(mergedId).mergedInto(survivorId);
        writer.put(changed);
        regions.replaceRecord(changed);
        queueHistory(new HistoryRow(survivorId, REGION_MERGED, clock.getAsLong(), merged.name(),
                REGION_MERGED + ":" + mergedId));
        return regions.byId(survivorId).orElseThrow();
    }

    /**
     * Checks that {@link #mergeBase} would work, and changes nothing.
     *
     * @param first the region that would survive
     * @param second the region that would be merged into it
     * @throws IllegalArgumentException with the reason, if the merge is refused
     */
    public void checkMerge(UUID first, UUID second) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        Region survivor = requireBase(first);
        Region merged = requireBase(second);
        if (survivor.id().equals(merged.id())) {
            throw new IllegalArgumentException("Those are the same region, or they are already merged.");
        }
        if (!survivor.world().equals(merged.world())) {
            throw new IllegalArgumentException("The two regions are in different worlds.");
        }
        Partition partition = activePartition(survivor.world());
        if (partition == null) {
            throw new IllegalArgumentException("The world of these regions is not active.");
        }
        UUID survivorId = survivor.id();
        UUID mergedId = merged.id();
        boolean touching = Touching.touch(partition, survivor.bounds(), merged.bounds(),
                cell -> survivorId.equals(regionIdAt(survivor.world(), cell)),
                cell -> mergedId.equals(regionIdAt(merged.world(), cell)));
        if (!touching) {
            throw new IllegalArgumentException("The two regions do not touch, so they cannot be merged.");
        }
    }

    /** Returns the surviving base region id at a cell, or null. */
    private UUID regionIdAt(UUID world, Cell cell) {
        return regions.atCell(world, cell).filter(region -> !region.overlay()).map(Region::id).orElse(null);
    }

    /** Returns the base region of an id, which may be a merged record, or throws if it is not one. */
    private Region requireBase(UUID id) {
        Optional<Region> base = regions.byId(id);
        if (base.isPresent()) {
            return base.get();
        }
        Optional<Region> overlay = regions.overlay(id);
        if (overlay.isPresent()) {
            throw new IllegalArgumentException(overlay.get().name() + " is an overlay, not a base region.");
        }
        throw new IllegalArgumentException("No base region has that id.");
    }

    /**
     * Sets how long each history type is kept. Rows queued after this call follow it.
     *
     * @param settings the retention settings
     */
    public void setRetention(HistoryRetention settings) {
        retention = Objects.requireNonNull(settings, "settings");
    }

    /**
     * Deletes the history rows that are older than their listed type's retention, on the writer thread. Types
     * that are not listed are never touched.
     *
     * @param now the current time in epoch milliseconds
     * @return a future that completes after every listed type has been pruned
     */
    public CompletableFuture<Void> pruneHistory(long now) {
        List<CompletableFuture<Integer>> pruned = new ArrayList<>();
        for (String type : retention.days().keySet()) {
            pruned.add(writer.deleteHistoryBefore(type, retention.cutoff(type, now)));
        }
        return CompletableFuture.allOf(pruned.toArray(CompletableFuture[]::new));
    }

    /** Queues a history row, unless the retention settings say its type is not kept. */
    private void queueHistory(HistoryRow row) {
        if (retention.keeps(row.type())) {
            writer.put(row);
        }
    }

    /**
     * Copies the entry fragments, sorted by key text.
     *
     * @return an unmodifiable copy of key to fragment
     */
    public Map<Key, EntryFragment> fragments() {
        Map<Key, EntryFragment> sorted = new TreeMap<>(Comparator.comparing(Key::toString));
        sorted.putAll(fragments);
        return Collections.unmodifiableMap(sorted);
    }

    /**
     * Drops the queries and fragments of the namespace that a plugin holds. Does nothing if the plugin
     * does not hold a namespace.
     *
     * @param plugin the plugin that was disabled
     */
    public void pluginDisabled(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        String name = plugin.getName().toLowerCase(Locale.ROOT);
        if (!namespaces.isHeldBy(name, plugin)) {
            return;
        }
        queries.values().removeIf(provided -> provided.namespace().equals(name));
        fragments.keySet().removeIf(key -> key.namespace().equals(name));
        placedBlocks.namespaceReleased(name);
    }

    @Override
    public String apiVersion() {
        return ApiVersion.CURRENT;
    }

    @Override
    public Optional<Region> baseRegion(UUID world, int x, int z) {
        Partition partition = activePartition(world);
        if (partition == null) {
            return Optional.empty();
        }
        return regions.atCell(world, partition.cellAt(x, z));
    }

    @Override
    public Optional<Region> region(UUID id) {
        return regions.byId(id).or(() -> regions.overlay(id));
    }

    @Override
    public Collection<Region> baseRegions(UUID world) {
        if (activePartition(world) == null) {
            return List.of();
        }
        return regions.baseRegions(world);
    }

    @Override
    public List<Region> overlays(UUID world, int x, int y, int z) {
        Objects.requireNonNull(world, "world");
        if (activePartition(world) == null) {
            return List.of();
        }
        return regions.overlaysAt(world, x, y, z, activeOwner);
    }

    @Override
    public Optional<Region> settlement(UUID world, int x, int y, int z) {
        for (Region overlay : overlays(world, x, y, z)) {
            if (WorldCore.SETTLEMENT.equals(overlay.type())) {
                return Optional.of(overlay);
            }
        }
        return Optional.empty();
    }

    @Override
    public Collection<Region> settlements() {
        List<Region> found = new ArrayList<>();
        for (Region overlay : regions.allOverlays()) {
            if (WorldCore.SETTLEMENT.equals(overlay.type()) && activeOwner.test(overlay)) {
                found.add(overlay);
            }
        }
        found.sort(Comparator.comparing(Region::name).thenComparing(Region::id));
        return Collections.unmodifiableList(found);
    }

    /**
     * Lists every overlay of a world in overlay order, whatever its owner. Used by the commands to find
     * overlays by name.
     *
     * @param world the world id
     * @return an unmodifiable list, possibly empty
     */
    public List<Region> overlaysOf(UUID world) {
        Objects.requireNonNull(world, "world");
        return regions.overlaysOf(world);
    }

    /**
     * Creates or updates an overlay, without checking who owns it. Settlements obey the same rules as
     * {@link WorldCore#SETTLEMENT} overlays do: a settlement change fires a {@link SettlementChangeEvent}, and
     * creating one records {@code worldcore:settlement_created} on it. Used by the administrator commands.
     *
     * <p>A null id creates an overlay with a random id and a creation time now. A known id updates the world,
     * name, owner, priority and box, and keeps its id, creation time and type. The type given must match the
     * stored type. Saving identical values changes nothing and fires no event.
     *
     * @param idOrNull the overlay id to update, or null to create one
     * @param world the world id
     * @param name the display name; not blank, at most 255 characters
     * @param type the overlay type
     * @param box the area; it may span at most 256 chunk columns in x and in z
     * @param owner the owner, not blank
     * @param priority the priority; higher wins
     * @return the overlay after the save
     * @throws IllegalArgumentException if the name or box is invalid, the id is unknown or is a base region, or
     *     the type differs from the stored one
     */
    public Region saveOverlay(UUID idOrNull, UUID world, String name, Key type, Box box, String owner,
                              int priority) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(box, "box");
        Objects.requireNonNull(owner, "owner");
        if (owner.isBlank()) {
            throw new IllegalArgumentException("Overlay owner must not be blank");
        }
        // Builds a spec only to apply the name and box limits that settlements obey.
        new SettlementSpec(null, world, name, box);
        if (idOrNull == null) {
            return createOverlay(world, name, type, box, owner, priority, id -> { });
        }
        Region old = regions.overlay(idOrNull).orElseThrow(() -> regions.byId(idOrNull).isPresent()
                ? new IllegalArgumentException("The region " + idOrNull + " is a base region, not an overlay")
                : new IllegalArgumentException("No overlay has the id " + idOrNull));
        if (!old.type().equals(type)) {
            throw new IllegalArgumentException("The overlay " + idOrNull + " has the type " + old.type()
                    + ", not " + type);
        }
        Region changed = new Region(old.id(), world, true, name, type, owner, box, priority, old.createdAt());
        if (changed.equals(old)) {
            return old;
        }
        writer.put(overlayRow(changed));
        regions.replaceOverlay(changed);
        if (WorldCore.SETTLEMENT.equals(type)) {
            publishSettlementChange(new SettlementChangeEvent(old, changed));
        }
        return changed;
    }

    /**
     * Creates WorldCore's own settlement around a generated structure.
     *
     * @param structure the structure key, stored as {@link WorldCore#STRUCTURE}
     * @throws IllegalArgumentException if the name or box is invalid
     */
    public Region settleStructure(UUID world, String name, String structure, Box box, int priority) {
        Objects.requireNonNull(structure, "structure");
        new SettlementSpec(null, world, name, box);
        return createOverlay(world, name, WorldCore.SETTLEMENT, box, Region.OWNER_WORLDCORE, priority,
                id -> recordStructure(id, structure));
    }

    /** Stores the structure of a settlement that was made before structures were recorded. */
    public void recordStructure(UUID settlement, String structure) {
        properties.set(settlement, WorldCore.STRUCTURE, structure);
    }

    private void describe(UUID settlement, SettlementSpec spec) {
        properties.set(settlement, WorldCore.SETTLEMENT_TYPE, spec.type().name());
        if (spec.landowner() == null) {
            properties.clear(settlement, WorldCore.LANDOWNER.key());
        } else {
            properties.set(settlement, WorldCore.LANDOWNER, spec.landowner().toString());
        }
    }

    private Region createOverlay(UUID world, String name, Key type, Box box, String owner, int priority,
                                 Consumer<UUID> setProperties) {
        UUID id = UUID.randomUUID();
        long now = clock.getAsLong();
        boolean settlement = WorldCore.SETTLEMENT.equals(type);
        Region created = new Region(id, world, true, name, type, owner, box, priority, now);
        writer.put(overlayRow(created));
        if (settlement) {
            queueHistory(new HistoryRow(id, SETTLEMENT_CREATED, now, name, "worldcore:settlement_created:" + id));
        }
        regions.addOverlay(created);
        setProperties.accept(id); // before the event, so listeners can read them
        if (settlement) {
            publishSettlementChange(new SettlementChangeEvent(null, created));
        }
        return created;
    }

    /**
     * Removes an overlay, without checking who owns it. Its properties, conditions and tags are removed; its
     * history is kept. A removed settlement fires a {@link SettlementChangeEvent}.
     *
     * @param id the overlay id
     * @return true if an overlay was removed; false if no overlay has the id
     * @throws IllegalArgumentException if the id is a base region, which is not an overlay
     */
    public boolean removeOverlay(UUID id) {
        Objects.requireNonNull(id, "id");
        Optional<Region> old = regions.overlay(id);
        if (old.isEmpty()) {
            if (regions.byId(id).isPresent()) {
                throw new IllegalArgumentException("The region " + id + " is a base region, not an overlay");
            }
            return false;
        }
        if (isWorldSettlement(old.get())) {
            ignoreStructureAt(old.get().world(), old.get().bounds());
        }
        dropOverlay(old.get());
        return true;
    }

    /**
     * Tells whether discovery must skip the structure whose box centre lies in a chunk.
     *
     * @param world the world id
     * @param chunkX the chunk column of the centre
     * @param chunkZ the chunk row of the centre
     * @return true if the structure is ignored
     */
    public boolean isStructureIgnored(UUID world, int chunkX, int chunkZ) {
        Objects.requireNonNull(world, "world");
        return ignoredVillages.contains(new IgnoredVillageRow(world, chunkX, chunkZ));
    }

    /**
     * Tells whether a world is active in WorldCore.
     *
     * @param world the world id
     * @return true if the world is known and active
     */
    public boolean isWorldActive(UUID world) {
        Objects.requireNonNull(world, "world");
        WorldRow row = regions.world(world);
        return row != null && row.active();
    }

    /** Whether an overlay is a settlement that WorldCore itself created. */
    private static boolean isWorldSettlement(Region overlay) {
        return WorldCore.SETTLEMENT.equals(overlay.type()) && Region.OWNER_WORLDCORE.equals(overlay.owner());
    }

    /**
     * Ignores the structure whose box centre lies in a chunk, so discovery does not settle it again. Saved in the
     * background. Ignoring a structure twice does nothing.
     *
     * @param world the world id
     * @param chunkX the chunk column of the centre
     * @param chunkZ the chunk row of the centre
     */
    public void ignoreStructure(UUID world, int chunkX, int chunkZ) {
        Objects.requireNonNull(world, "world");
        IgnoredVillageRow row = new IgnoredVillageRow(world, chunkX, chunkZ);
        if (ignoredVillages.add(row)) {
            writer.put(row);
        }
    }

    /** Ignores the structure whose box centre is the centre of a settlement box. */
    private void ignoreStructureAt(UUID world, Box box) {
        ignoreStructure(world, Chunks.centreChunk(box.minX(), box.maxX()), Chunks.centreChunk(box.minZ(), box.maxZ()));
    }

    @Override
    public <T> Optional<Stamped<T>> property(UUID target, PropertyKey<T> key) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(key, "key");
        return properties.get(survivingTarget(target), key);
    }

    @Override
    public Set<Key> tags(UUID region) {
        Objects.requireNonNull(region, "region");
        return tags.of(survivingTarget(region));
    }

    /** As the default, without building the list of regions, because plugins ask this for single blocks. */
    @Override
    public boolean hasTag(UUID world, int x, int y, int z, Key tag) {
        Objects.requireNonNull(tag, "tag");
        for (Region overlay : overlays(world, x, y, z)) {
            if (tags.has(overlay.id(), tag)) {
                return true;
            }
        }
        Optional<Region> base = baseRegion(world, x, z);
        return base.isPresent() && tags.has(base.get().id(), tag);
    }

    @Override
    public Collection<Region> regionsWithTag(Key tag) {
        Objects.requireNonNull(tag, "tag");
        return tags.regionsWith(tag).stream().map(this::region).flatMap(Optional::stream).distinct()
                .filter(region -> activePartition(region.world()) != null)
                .filter(region -> !region.overlay() || activeOwner.test(region))
                .toList();
    }

    @Override
    public List<Condition> conditions(UUID region) {
        Objects.requireNonNull(region, "region");
        return conditions.of(survivingTarget(region));
    }

    @Override
    public CompletableFuture<Path> backup() {
        return backups.start();
    }

    @Override
    public void includeInBackup(Plugin plugin, BackupPart part) {
        backups.include(plugin, part);
    }

    @Override
    public Optional<String> playerName(UUID player) {
        return playerNames.name(Objects.requireNonNull(player, "player"));
    }

    @Override
    public Optional<UUID> playerId(String name) {
        Objects.requireNonNull(name, "name");
        return playerNames.id(name).or(() -> Optional.ofNullable(nameFallback.apply(name)));
    }

    /** Remembers the name a player joined with. */
    public void playerSeen(UUID player, String name) {
        playerNames.seen(player, name, clock.getAsLong());
    }

    /** @param lookup finds players who joined before WorldCore was installed; null for unknown names */
    public void setNameFallback(Function<String, UUID> lookup) {
        nameFallback = Objects.requireNonNull(lookup, "lookup");
    }

    @Override
    public ActionBar actionBar() {
        return actionBar;
    }

    @Override
    public Sidebar sidebar() {
        return sidebar;
    }

    @Override
    public void publish(Notice notice) {
        Notices.publish(notice);
    }

    @Override
    public Attackers attackers() {
        return attackers;
    }

    @Override
    public Containers containers() {
        return containers;
    }

    @Override
    public PlacedBlockStore placedBlocks() {
        return placedBlocks;
    }

    @Override
    public Optional<Economy> economy(Plugin plugin) {
        return VaultEconomy.find(plugin.getServer().getServicesManager(), plugin.getName());
    }

    @Override
    public OptionalDouble query(Key key, UUID world, int x, int y, int z) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(world, "world");
        ProvidedQuery provided = queries.get(key);
        if (provided == null
                || !loadedChunks.isLoaded(world, Math.floorDiv(x, CHUNK_SIZE), Math.floorDiv(z, CHUNK_SIZE))) {
            return OptionalDouble.empty();
        }
        OptionalDouble value;
        try {
            value = provided.query().at(world, x, y, z);
        } catch (RuntimeException e) {
            logFailedQuery(key, "it threw an exception", e);
            return OptionalDouble.empty();
        }
        if (value == null) {
            logFailedQuery(key, "it returned null", null);
            return OptionalDouble.empty();
        }
        if (value.isPresent() && !Double.isFinite(value.getAsDouble())) {
            logFailedQuery(key, "it returned " + value.getAsDouble(), null);
            return OptionalDouble.empty();
        }
        return value;
    }

    @Override
    public CompletableFuture<List<HistoryEvent>> history(UUID target, int limit) {
        Objects.requireNonNull(target, "target");
        if (limit < 1 || limit > MAX_HISTORY_LIMIT) {
            throw new IllegalArgumentException("limit must be from 1 to " + MAX_HISTORY_LIMIT + ": " + limit);
        }
        UUID survivor = survivingTarget(target);
        Set<UUID> targets = regions.idsResolvingTo(survivor);
        targets.add(survivor);
        return writer.readHistory(targets, limit).thenApply(WorldCoreService::toEvents);
    }

    @Override
    public Namespace claim(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        return new ClaimedNamespace(namespaces.claim(plugin), plugin);
    }

    /**
     * A namespace that WorldCore lists: one a plugin holds, or one that stored data uses.
     *
     * @param name the namespace name
     * @param active true if an enabled plugin holds it; false if it is orphaned
     */
    public record NamespaceStatus(String name, boolean active) {

        public NamespaceStatus {
            Objects.requireNonNull(name, "name");
        }
    }

    /**
     * How much stored data a namespace has, besides its history.
     *
     * @param properties the number of properties
     * @param conditions the number of conditions
     * @param overlays the number of overlays it owns
     */
    public record NamespaceUsage(int properties, int conditions, int overlays) {
    }

    /**
     * An active world and its number of base regions.
     *
     * @param name the world name
     * @param regions the number of base regions
     */
    public record WorldStatus(String name, int regions) {

        public WorldStatus {
            Objects.requireNonNull(name, "name");
        }
    }

    /**
     * Lists every namespace WorldCore knows, sorted by name. A namespace is listed if a plugin holds it,
     * or if stored properties, conditions, overlays or history use it. The {@code worldcore} namespace is
     * always listed and always active. Tags do not count.
     *
     * @return the namespaces, sorted by name
     */
    public List<NamespaceStatus> namespaces() {
        Set<String> names = new TreeSet<>(namespaces.names());
        names.addAll(properties.namespaces());
        names.addAll(conditions.namespaces());
        names.addAll(historyNamespaces);
        for (String owner : regions.overlayOwners()) {
            if (!owner.contains(":")) {
                names.add(owner);
            }
        }
        names.add(RESERVED_NAMESPACE);
        List<NamespaceStatus> listed = new ArrayList<>(names.size());
        for (String name : names) {
            boolean active = RESERVED_NAMESPACE.equals(name)
                    || namespaces.holder(name).map(Plugin::isEnabled).orElse(false);
            listed.add(new NamespaceStatus(name, active));
        }
        return List.copyOf(listed);
    }

    /**
     * Counts the stored properties, conditions and overlays of a namespace.
     *
     * @param namespace the namespace name
     * @return the counts; zero for a namespace that is not listed
     */
    public NamespaceUsage namespaceUsage(String namespace) {
        Objects.requireNonNull(namespace, "namespace");
        int overlayCount = 0;
        for (Region overlay : regions.allOverlays()) {
            if (overlay.owner().equals(namespace)) {
                overlayCount++;
            }
        }
        return new NamespaceUsage(properties.countNamespace(namespace), conditions.countNamespace(namespace),
                overlayCount);
    }

    /**
     * Purges an orphaned namespace: removes its properties, conditions and overlays from memory, releases it,
     * and deletes its history. The removals are queued first, so they are saved before the history is
     * deleted. Each removed settlement fires a {@link SettlementChangeEvent}. The future completes only once
     * all of it is saved.
     *
     * @param namespace the orphaned namespace to purge
     * @return a future of the number of history rows deleted
     * @throws IllegalStateException if the namespace is unknown, is {@code worldcore}, or is held by an
     *     enabled plugin
     */
    public CompletableFuture<Integer> purgeNamespace(String namespace) {
        Objects.requireNonNull(namespace, "namespace");
        NamespaceStatus status = namespaces().stream()
                .filter(listed -> listed.name().equals(namespace))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No namespace named " + namespace + " is known"));
        if (NamespaceRegistry.RESERVED.equals(namespace)) {
            throw new IllegalStateException("The namespace " + namespace + " cannot be purged");
        }
        if (status.active()) {
            throw new IllegalStateException("The namespace " + namespace + " is held by an enabled plugin");
        }
        properties.removeNamespace(namespace);
        conditions.removeNamespace(namespace);
        List<Region> owned = regions.allOverlays().stream()
                .filter(overlay -> overlay.owner().equals(namespace))
                .toList();
        for (Region overlay : owned) {
            dropOverlay(overlay);
        }
        namespaces.release(namespace);
        return writer.deleteHistory(namespace).thenApply(deleted -> {
            historyNamespaces.remove(namespace);
            return deleted;
        });
    }

    /**
     * Lists the active worlds with their base region counts, sorted by name.
     *
     * @return the active worlds
     */
    public List<WorldStatus> activeWorlds() {
        return regions.worldRows().stream()
                .filter(WorldRow::active)
                .map(row -> new WorldStatus(row.name(), regions.baseRegions(row.id()).size()))
                .sorted(Comparator.comparing(WorldStatus::name))
                .toList();
    }

    /**
     * Returns the message of the last failed save. The next successful save clears it.
     *
     * @return the message, if the last save failed
     */
    public Optional<String> saveError() {
        return writer.lastError();
    }

    /**
     * Counts the changes not yet saved.
     *
     * @return the number of pending changes, including the ones being saved
     */
    public int unsavedChanges() {
        return writer.depth();
    }

    private void logFailedQuery(Key key, String reason, Throwable cause) {
        if (failedQueries.add(key)) {
            logger.log(Level.WARNING, "Location query " + key + " failed, so it gives no value: " + reason, cause);
        }
    }

    /**
     * Calls the settlement change listener, after the change is complete. A listener that throws is logged once
     * per exception class; the change stands.
     */
    private void publishSettlementChange(SettlementChangeEvent event) {
        try {
            settlementChanges.accept(event);
        } catch (RuntimeException e) {
            if (loggedListenerFailures.add(e.getClass().getName())) {
                logger.log(Level.WARNING,
                        "A settlement change listener failed; later failures of this kind are not logged", e);
            }
        }
    }

    /** Returns a settlement by id, or throws if the id is unknown or is not a settlement. */
    private Region knownSettlement(UUID id) {
        Optional<Region> found = regions.overlay(id);
        if (found.isEmpty() || !WorldCore.SETTLEMENT.equals(found.get().type())) {
            throw new IllegalArgumentException("No settlement has the id " + id);
        }
        return found.get();
    }

    /**
     * Tells whether the overlays of an owner are listed: WorldCore's own owners always, and any other owner
     * only while an enabled plugin holds its namespace.
     */
    private boolean ownerActive(String owner) {
        if (Region.OWNER_WORLDCORE.equals(owner) || Region.OWNER_ADMIN.equals(owner)) {
            return true;
        }
        return namespaces.holder(owner).map(Plugin::isEnabled).orElse(false);
    }

    /** Removes an overlay and its properties, conditions and tags, then fires the event for a settlement. */
    private void dropOverlay(Region old) {
        writer.removeRegion(old.id());
        properties.removeTarget(old.id());
        conditions.removeRegion(old.id());
        tags.removeRegion(old.id());
        regions.removeOverlay(old.id());
        if (WorldCore.SETTLEMENT.equals(old.type())) {
            publishSettlementChange(new SettlementChangeEvent(old, null));
        }
    }

    private static RegionRow overlayRow(Region region) {
        return new RegionRow(region.id(), region.world(), null, null, region.name(), region.type().toString(),
                region.owner(), region.createdAt(), null, region.bounds(), region.priority());
    }

    private static List<HistoryEvent> toEvents(List<HistoryRow> rows) {
        List<HistoryEvent> events = new ArrayList<>(rows.size());
        for (HistoryRow row : rows) {
            String stored = row.idempotencyKey();
            String key = stored.substring(stored.indexOf(':') + 1);
            events.add(new HistoryEvent(row.target(), Key.parse(row.type()), row.happenedAt(), row.detail(), key));
        }
        return List.copyOf(events);
    }

    /** The id properties are stored under: a merged region's survivor, or the target itself. */
    private UUID survivingTarget(UUID target) {
        return regions.byId(target).map(Region::id).orElse(target);
    }

    private Partition activePartition(UUID world) {
        WorldRow row = world == null ? null : regions.world(world);
        return row != null && row.active() ? regions.partition(world) : null;
    }

    /** The write access of one plugin. Stops working once another plugin has taken the namespace. */
    private final class ClaimedNamespace implements Namespace {

        private final String name;
        private final Plugin owner;

        ClaimedNamespace(String name, Plugin owner) {
            this.name = name;
            this.owner = owner;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public <T> void setProperty(UUID target, PropertyKey<T> key, T value) {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(key, "key");
            requireHeld();
            requireOwnKey(key.key());
            properties.set(survivingTarget(target), key, key.requireValid(value));
        }

        @Override
        public void clearProperty(UUID target, PropertyKey<?> key) {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(key, "key");
            requireHeld();
            requireOwnKey(key.key());
            properties.clear(survivingTarget(target), key.key());
        }

        @Override
        public void replaceConditions(Key key, Map<UUID, String> valueByRegion) {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(valueByRegion, "valueByRegion");
            requireHeld();
            requireOwnKey(key);
            Map<UUID, String> resolved = new HashMap<>();
            for (Map.Entry<UUID, String> entry : valueByRegion.entrySet()) {
                Objects.requireNonNull(entry.getKey(), "region");
                Objects.requireNonNull(entry.getValue(), "value");
                if (entry.getValue().length() > Condition.MAX_VALUE_LENGTH) {
                    throw new IllegalArgumentException("Condition value must be at most "
                            + Condition.MAX_VALUE_LENGTH + " characters: " + entry.getValue().length());
                }
                String previous = resolved.putIfAbsent(survivingTarget(entry.getKey()), entry.getValue());
                if (previous != null && !previous.equals(entry.getValue())) {
                    throw new IllegalArgumentException("Two regions merged into one have different values for "
                            + key);
                }
            }
            conditions.replace(key, resolved);
        }

        @Override
        public Region saveSettlement(SettlementSpec spec) {
            Objects.requireNonNull(spec, "spec");
            requireHeld();
            if (spec.id() == null) {
                return createOverlay(spec.world(), spec.name(), WorldCore.SETTLEMENT, spec.box(), name, 0,
                        id -> describe(id, spec));
            }
            Region existing = knownSettlement(spec.id());
            if (!existing.owner().equals(name)) {
                throw new IllegalStateException("The settlement " + spec.id() + " is owned by " + existing.owner());
            }
            describe(existing.id(), spec);
            return saveOverlay(existing.id(), spec.world(), spec.name(), WorldCore.SETTLEMENT, spec.box(),
                    existing.owner(), existing.priority());
        }

        @Override
        public void removeSettlement(UUID id) {
            Objects.requireNonNull(id, "id");
            requireHeld();
            Optional<Region> found = regions.overlay(id);
            if (found.isEmpty()) {
                if (regions.byId(id).isPresent()) {
                    throw new IllegalArgumentException("The region " + id + " is not a settlement");
                }
                return;
            }
            Region existing = found.get();
            if (!WorldCore.SETTLEMENT.equals(existing.type())) {
                throw new IllegalArgumentException("The region " + id + " is not a settlement");
            }
            if (!existing.owner().equals(name)) {
                throw new IllegalStateException("The settlement " + id + " is owned by " + existing.owner());
            }
            dropOverlay(existing);
        }

        @Override
        public void record(HistoryEvent event) {
            Objects.requireNonNull(event, "event");
            requireHeld();
            requireOwnKey(event.type());
            queueHistory(new HistoryRow(survivingTarget(event.target()), event.type().toString(), event.at(),
                    event.detail(), name + ":" + event.idempotencyKey()));
            historyNamespaces.add(name);
        }

        @Override
        public void registerQuery(Key key, LocationQuery query) {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(query, "query");
            requireHeld();
            if (!key.equals(TEMPERATURE)) {
                requireOwnKey(key);
            }
            ProvidedQuery existing = queries.get(key);
            if (existing != null && !existing.namespace().equals(name)) {
                throw new IllegalStateException("The query " + key + " is already provided by "
                        + existing.namespace());
            }
            queries.put(key, new ProvidedQuery(name, query));
        }

        @Override
        public void registerFragment(Key key, EntryFragment fragment) {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(fragment, "fragment");
            requireHeld();
            requireOwnKey(key);
            fragments.put(key, fragment);
        }

        @Override
        public void rememberPlaced(Predicate<Block> blocks) {
            Objects.requireNonNull(blocks, "blocks");
            requireHeld();
            placedBlocks.remember(name, blocks);
        }

        @Override
        public CompletableFuture<Void> flush() {
            return writer.flush();
        }

        private void requireHeld() {
            if (!namespaces.isHeldBy(name, owner)) {
                throw new IllegalStateException("The namespace " + name + " was taken by another plugin");
            }
        }

        private void requireOwnKey(Key key) {
            if (!key.namespace().equals(name)) {
                throw new IllegalArgumentException("Key " + key + " is not in the namespace " + name);
            }
        }
    }

    /** A query and the namespace that registered it, which for a shared key is not the key's own. */
    private record ProvidedQuery(String namespace, LocationQuery query) {
    }
}
