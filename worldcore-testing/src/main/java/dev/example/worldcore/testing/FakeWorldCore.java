package dev.example.worldcore.testing;

import dev.example.worldcore.api.ApiVersion;
import dev.example.worldcore.api.BackupPart;
import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.Condition;
import dev.example.worldcore.api.Economy;
import dev.example.worldcore.api.EntryFragment;
import dev.example.worldcore.api.HistoryEvent;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.LocationQuery;
import dev.example.worldcore.api.Namespace;
import dev.example.worldcore.api.Notice;
import dev.example.worldcore.api.PropertyKey;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.SettlementSpec;
import dev.example.worldcore.api.SettlementType;
import dev.example.worldcore.api.Stamped;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.api.event.SettlementChangeEvent;
import org.bukkit.block.Block;
import org.bukkit.plugin.Plugin;

import java.math.BigInteger;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * An in-memory {@link WorldCore} for tests. It follows the same claim, ownership, property, condition,
 * tag, history, query and overlay rules as the real service, but stores regions as they are put, with no
 * cells, no merging and no saving.
 */
public final class FakeWorldCore implements WorldCore {

    private static final String RESERVED = "worldcore";
    private static final String PROBE_NAME = "probe";
    private static final int CHUNK_SIZE = 16;
    private static final int MAX_HISTORY_LIMIT = 1000;
    private static final Logger LOGGER = Logger.getLogger(FakeWorldCore.class.getName());
    private static final Comparator<Region> BY_NAME = Comparator.comparing(Region::name)
            .thenComparing(region -> region.id().toString());
    /** The overlay order: priority, then volume, then creation time, then id. */
    private static final Comparator<Region> OVERLAY_ORDER = Comparator.<Region>comparingInt(Region::priority)
            .reversed()
            .thenComparing(FakeWorldCore::volume)
            .thenComparingLong(Region::createdAt)
            .thenComparing(Region::id);
    private static final Key SETTLEMENT_CREATED = new Key("worldcore", "settlement_created");

    private boolean backupsFail;
    private int backups;
    private final LongSupplier clock;
    private final RecordingActionBar actionBar = new RecordingActionBar();
    private final RecordingSidebar sidebar = new RecordingSidebar();
    private final List<Notice> published = new ArrayList<>();
    private final FakeAttackers attackers = new FakeAttackers();
    private final FakeContainers containers = new FakeContainers();
    private final FakePlacedBlocks placedBlocks = new FakePlacedBlocks();
    private Economy economy;
    private final Map<String, BackupPart> backupParts = new TreeMap<>();
    private final Map<UUID, String> playerNames = new LinkedHashMap<>();
    private final Map<UUID, Region> regions = new LinkedHashMap<>();
    private final Map<UUID, Map<Key, Stored>> properties = new HashMap<>();
    private final Map<UUID, Map<Key, Condition>> conditions = new HashMap<>();
    private final Map<UUID, Set<Key>> tags = new HashMap<>();
    private final List<StoredEvent> history = new ArrayList<>();
    private final Set<String> recordedKeys = new HashSet<>();
    private final Map<Key, ProvidedQuery> queries = new HashMap<>();
    private final Map<Key, EntryFragment> fragments = new HashMap<>();
    private final Set<Key> failedQueries = new HashSet<>();
    private final Map<String, Plugin> holders = new HashMap<>();
    private final Set<UUID> knownWorlds = new HashSet<>();
    private final Set<UUID> inactiveWorlds = new HashSet<>();
    private final List<SettlementChangeEvent> settlementChanges = new ArrayList<>();
    private final List<Consumer<SettlementChangeEvent>> settlementListeners = new ArrayList<>();
    private final Set<String> loggedListenerFailures = new HashSet<>();
    private boolean chunksLoaded = true;

    /** Creates a fake that stamps writes with the system time. */
    public FakeWorldCore() {
        this(System::currentTimeMillis);
    }

    /**
     * Creates a fake that stamps writes with a clock.
     *
     * @param clock current time in epoch milliseconds
     */
    public FakeWorldCore(LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Adds a region. A region with the same id replaces the earlier one and keeps its place. A region with
     * {@link Region#overlay()} true is an overlay. Its world becomes known, and active unless it was set
     * inactive.
     *
     * @param region the region
     */
    public void putRegion(Region region) {
        Objects.requireNonNull(region, "region");
        regions.put(region.id(), region);
        knownWorlds.add(region.world());
    }

    /**
     * Sets the structure a settlement stands around, as WorldCore does for the settlements it makes.
     *
     * @param settlement the settlement id
     * @param structure the structure key, such as {@code minecraft:village_plains}
     */
    public void putStructure(UUID settlement, String structure) {
        Objects.requireNonNull(settlement, "settlement");
        put(settlement, WorldCore.STRUCTURE, structure);
    }

    /**
     * Sets what a settlement of a plugin is, as {@link Namespace#saveSettlement} does. Use it with
     * {@link #putRegion}.
     *
     * @param settlement the settlement id
     * @param type the type
     */
    public void putSettlementType(UUID settlement, SettlementType type) {
        Objects.requireNonNull(settlement, "settlement");
        put(settlement, WorldCore.SETTLEMENT_TYPE, type.name());
    }

    /**
     * Sets whose land a settlement is, as {@link Namespace#saveSettlement} does. Use it with {@link #putRegion}.
     *
     * @param settlement the settlement id
     * @param player the player's id
     */
    public void putLandowner(UUID settlement, UUID player) {
        Objects.requireNonNull(settlement, "settlement");
        put(settlement, WorldCore.LANDOWNER, player.toString());
    }

    private void describe(UUID settlement, SettlementSpec spec) {
        put(settlement, WorldCore.SETTLEMENT_TYPE, spec.type().name());
        if (spec.landowner() == null) {
            clear(settlement, WorldCore.LANDOWNER);
        } else {
            put(settlement, WorldCore.LANDOWNER, spec.landowner().toString());
        }
    }

    private void clear(UUID target, PropertyKey<?> key) {
        Map<Key, Stored> own = properties.get(target);
        if (own == null) {
            return;
        }
        own.remove(key.key());
        if (own.isEmpty()) {
            properties.remove(target);
        }
    }

    private <T> void put(UUID target, PropertyKey<T> key, T value) {
        T checked = key.requireValid(value);
        Stored current = stored(target, key.key());
        if (current == null || !Objects.equals(current.value(), checked)) {
            properties.computeIfAbsent(target, id -> new HashMap<>())
                    .put(key.key(), new Stored(checked, clock.getAsLong()));
        }
    }

    /**
     * Sets whether a world is active. Lookups in an inactive or unknown world are empty, as they are when a
     * world is not loaded. A world is known once a region has been put in it.
     *
     * @param world the world id
     * @param active true to make the world active
     */
    public void setWorldActive(UUID world, boolean active) {
        Objects.requireNonNull(world, "world");
        if (active) {
            inactiveWorlds.remove(world);
        } else {
            inactiveWorlds.add(world);
        }
    }

    /**
     * Copies the settlement changes fired so far, in order.
     *
     * @return an unmodifiable copy
     */
    public List<SettlementChangeEvent> settlementChanges() {
        return List.copyOf(settlementChanges);
    }

    /**
     * Adds a listener that is called after each settlement change, once the change is visible to lookups.
     * A listener that throws is logged, and the change stands.
     *
     * @param listener the listener
     */
    public void onSettlementChange(Consumer<SettlementChangeEvent> listener) {
        settlementListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Adds or removes a tag on a region.
     *
     * @param region the region id
     * @param tag the tag
     * @param present true to add the tag, false to remove it
     */
    public void setTag(UUID region, Key tag, boolean present) {
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(tag, "tag");
        if (present) {
            tags.computeIfAbsent(region, id -> new HashSet<>()).add(tag);
        } else {
            Set<Key> own = tags.get(region);
            if (own != null) {
                own.remove(tag);
                if (own.isEmpty()) {
                    tags.remove(region);
                }
            }
        }
    }

    /**
     * Sets whether every chunk counts as loaded for location queries. Defaults to true.
     *
     * @param loaded true if chunks are loaded
     */
    public void setChunksLoaded(boolean loaded) {
        chunksLoaded = loaded;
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
     * Drops the queries and fragments of the namespace that a plugin holds, as a disabled plugin's
     * providers are dropped. Does nothing if the plugin does not hold a namespace.
     *
     * @param plugin the plugin that was disabled
     */
    public void pluginDisabled(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        String name = plugin.getName().toLowerCase(Locale.ROOT);
        if (holders.get(name) != plugin) {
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
        for (Region region : regions.values()) {
            if (!region.overlay() && region.world().equals(world) && covers(region.bounds(), x, z)) {
                return Optional.of(region);
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<Region> region(UUID id) {
        return Optional.ofNullable(regions.get(id));
    }

    @Override
    public Collection<Region> baseRegions(UUID world) {
        List<Region> found = new ArrayList<>();
        for (Region region : regions.values()) {
            if (!region.overlay() && region.world().equals(world)) {
                found.add(region);
            }
        }
        found.sort(BY_NAME);
        return Collections.unmodifiableList(found);
    }

    @Override
    public List<Region> overlays(UUID world, int x, int y, int z) {
        Objects.requireNonNull(world, "world");
        if (!activeWorld(world)) {
            return List.of();
        }
        List<Region> found = new ArrayList<>();
        for (Region region : regions.values()) {
            if (region.overlay() && region.world().equals(world) && region.bounds().contains(x, y, z)
                    && ownerActive(region.owner())) {
                found.add(region);
            }
        }
        found.sort(OVERLAY_ORDER);
        return Collections.unmodifiableList(found);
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
        for (Region region : regions.values()) {
            if (region.overlay() && WorldCore.SETTLEMENT.equals(region.type()) && ownerActive(region.owner())) {
                found.add(region);
            }
        }
        found.sort(Comparator.comparing(Region::name).thenComparing(Region::id));
        return Collections.unmodifiableList(found);
    }

    @Override
    public <T> Optional<Stamped<T>> property(UUID target, PropertyKey<T> key) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(key, "key");
        Stored stored = stored(target, key.key());
        if (stored == null || !key.type().isInstance(stored.value())) {
            return Optional.empty();
        }
        return Optional.of(new Stamped<>(key.type().cast(stored.value()), stored.writtenAt()));
    }

    @Override
    public Set<Key> tags(UUID region) {
        Objects.requireNonNull(region, "region");
        Set<Key> own = tags.get(region);
        if (own == null) {
            return Set.of();
        }
        Set<Key> sorted = new TreeSet<>(Comparator.comparing(Key::toString));
        sorted.addAll(own);
        return Collections.unmodifiableSet(sorted);
    }

    @Override
    public Collection<Region> regionsWithTag(Key tag) {
        Objects.requireNonNull(tag, "tag");
        return regions.values().stream()
                .filter(region -> tags.getOrDefault(region.id(), Set.of()).contains(tag))
                .filter(region -> activeWorld(region.world()))
                .filter(region -> !region.overlay() || ownerActive(region.owner()))
                .toList();
    }

    @Override
    public List<Condition> conditions(UUID region) {
        Objects.requireNonNull(region, "region");
        Map<Key, Condition> own = conditions.get(region);
        if (own == null) {
            return List.of();
        }
        List<Condition> sorted = new ArrayList<>(own.values());
        sorted.sort(Comparator.comparing(condition -> condition.key().toString()));
        return Collections.unmodifiableList(sorted);
    }

    /** Returns the recording action bar, so a test can check what was shown. */
    /** The parts that plugins added to backups, by plugin name. The fake does not run them. */
    public Map<String, BackupPart> backupParts() {
        return Collections.unmodifiableMap(backupParts);
    }

    @Override
    public void includeInBackup(Plugin plugin, BackupPart part) {
        backupParts.put(plugin.getName(), Objects.requireNonNull(part, "part"));
    }

    /** Makes a player known by a name, as if they had joined with it. */
    public void putPlayer(UUID id, String name) {
        playerNames.put(id, name);
    }

    @Override
    public Optional<String> playerName(UUID player) {
        return Optional.ofNullable(playerNames.get(player));
    }

    @Override
    public Optional<UUID> playerId(String name) {
        return playerNames.entrySet().stream().filter(entry -> entry.getValue().equalsIgnoreCase(name))
                .map(Map.Entry::getKey).findFirst();
    }

    @Override
    public CompletableFuture<Path> backup() {
        if (backupsFail) {
            return CompletableFuture.failedFuture(new IllegalStateException("backup refused"));
        }
        backups++;
        return CompletableFuture.completedFuture(Path.of("backups", String.valueOf(backups)));
    }

    /**
     * Makes later backups fail, or work again.
     *
     * @param fail true to make them fail
     */
    public void setBackupsFail(boolean fail) {
        this.backupsFail = fail;
    }

    /**
     * Counts the backups that worked. The fake writes no files.
     *
     * @return the number of backups
     */
    public int backups() {
        return backups;
    }

    @Override
    public RecordingActionBar actionBar() {
        return actionBar;
    }

    @Override
    public RecordingSidebar sidebar() {
        return sidebar;
    }

    /** Only records the notice; who sees it is for the real WorldCore to decide. */
    @Override
    public void publish(Notice notice) {
        published.add(notice);
    }

    /** Every notice published so far, oldest first. */
    public List<Notice> published() {
        return List.copyOf(published);
    }

    /** Knows shooters, pet owners, and what {@link FakeAttackers#blame} was told. */
    @Override
    public FakeAttackers attackers() {
        return attackers;
    }

    @Override
    public FakeContainers containers() {
        return containers;
    }

    @Override
    public FakePlacedBlocks placedBlocks() {
        return placedBlocks;
    }

    /** Sets the server's economy. There is none at first, and none again after null. */
    public void setEconomy(Economy economy) {
        this.economy = economy;
    }

    @Override
    public Optional<Economy> economy(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        return Optional.ofNullable(economy);
    }

    @Override
    public OptionalDouble query(Key key, UUID world, int x, int y, int z) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(world, "world");
        ProvidedQuery provided = queries.get(key);
        if (provided == null || !chunksLoaded) {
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
        List<StoredEvent> found = new ArrayList<>();
        for (StoredEvent stored : history) {
            if (stored.event().target().equals(target)) {
                found.add(stored);
            }
        }
        found.sort(Comparator.comparingLong((StoredEvent stored) -> stored.event().at()).reversed()
                .thenComparing(Comparator.comparingLong(StoredEvent::sequence).reversed()));
        List<HistoryEvent> events = new ArrayList<>();
        for (StoredEvent stored : found.subList(0, Math.min(limit, found.size()))) {
            events.add(stored.event());
        }
        return CompletableFuture.completedFuture(List.copyOf(events));
    }

    @Override
    public Namespace claim(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        String name = plugin.getName().toLowerCase(Locale.ROOT);
        try {
            new Key(name, PROBE_NAME);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Plugin name is not a valid namespace: " + plugin.getName(), e);
        }
        if (RESERVED.equals(name)) {
            throw new IllegalStateException("The namespace " + RESERVED + " is reserved.");
        }
        Plugin holder = holders.get(name);
        if (holder != null && holder != plugin && holder.isEnabled()) {
            throw new IllegalStateException("The namespace " + name + " is held by the enabled plugin "
                    + holder.getName() + ".");
        }
        holders.put(name, plugin);
        return new ClaimedNamespace(name, plugin);
    }

    private boolean activeWorld(UUID world) {
        return knownWorlds.contains(world) && !inactiveWorlds.contains(world);
    }

    /** WorldCore's own owners are always active; any other owner only while an enabled plugin holds it. */
    private boolean ownerActive(String owner) {
        if (Region.OWNER_WORLDCORE.equals(owner) || Region.OWNER_ADMIN.equals(owner)) {
            return true;
        }
        Plugin holder = holders.get(owner);
        return holder != null && holder.isEnabled();
    }

    /** The volume of a box in blocks, exact for every box. */
    private static BigInteger volume(Region region) {
        Box box = region.bounds();
        return BigInteger.valueOf((long) box.maxX() - box.minX() + 1)
                .multiply(BigInteger.valueOf((long) box.maxY() - box.minY() + 1))
                .multiply(BigInteger.valueOf((long) box.maxZ() - box.minZ() + 1));
    }

    /** Returns a settlement by id, or throws if the id is unknown or is not a settlement. */
    private Region knownSettlement(UUID id) {
        Region found = regions.get(id);
        if (found == null || !found.overlay() || !WorldCore.SETTLEMENT.equals(found.type())) {
            throw new IllegalArgumentException("No settlement has the id " + id);
        }
        return found;
    }

    /**
     * Creates or updates an overlay without checking who owns it, as the service's administrator method does.
     * A settlement change fires the listeners. A null id creates an overlay with a random id and the clock's
     * time as its creation time.
     *
     * @param idOrNull the overlay id to update, or null to create one
     * @param world the world id
     * @param name the display name
     * @param type the overlay type
     * @param box the area
     * @param owner the owner
     * @param priority the priority
     * @return the overlay after the save
     * @throws IllegalArgumentException if the name or box is invalid, the id is unknown or is a base region, or
     *     the type differs from the stored one
     */
    public Region saveOverlay(UUID idOrNull, UUID world, String name, Key type, Box box, String owner,
                              int priority) {
        return saveOverlay(idOrNull, world, name, type, box, owner, priority, id -> { });
    }

    private Region saveOverlay(UUID idOrNull, UUID world, String name, Key type, Box box, String owner,
                               int priority, Consumer<UUID> setProperties) {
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
        boolean settlement = WorldCore.SETTLEMENT.equals(type);
        if (idOrNull == null) {
            UUID id = UUID.randomUUID();
            long now = clock.getAsLong();
            Region created = new Region(id, world, true, name, type, owner, box, priority, now);
            regions.put(id, created);
            knownWorlds.add(world);
            setProperties.accept(id); // before the event, so listeners can read them
            if (settlement) {
                String key = "settlement_created:" + id;
                recordedKeys.add(key);
                history.add(new StoredEvent(new HistoryEvent(id, SETTLEMENT_CREATED, now, name, key),
                        history.size()));
                fireSettlementChange(new SettlementChangeEvent(null, created));
            }
            return created;
        }
        Region old = regions.get(idOrNull);
        if (old == null || !old.overlay()) {
            throw new IllegalArgumentException(old == null
                    ? "No overlay has the id " + idOrNull
                    : "The region " + idOrNull + " is a base region, not an overlay");
        }
        if (!old.type().equals(type)) {
            throw new IllegalArgumentException("The overlay " + idOrNull + " has the type " + old.type()
                    + ", not " + type);
        }
        Region changed = new Region(old.id(), world, true, name, type, owner, box, priority, old.createdAt());
        setProperties.accept(old.id());
        if (changed.equals(old)) {
            return old;
        }
        regions.put(old.id(), changed);
        knownWorlds.add(world);
        if (settlement) {
            fireSettlementChange(new SettlementChangeEvent(old, changed));
        }
        return changed;
    }

    /** Removes an overlay with its properties, conditions and tags, and fires the event for a settlement. */
    private void removeOverlay(Region old) {
        regions.remove(old.id());
        properties.remove(old.id());
        conditions.remove(old.id());
        tags.remove(old.id());
        if (WorldCore.SETTLEMENT.equals(old.type())) {
            fireSettlementChange(new SettlementChangeEvent(old, null));
        }
    }

    /** Records a change, then calls the listeners. A listener that throws is logged once per exception class. */
    private void fireSettlementChange(SettlementChangeEvent event) {
        settlementChanges.add(event);
        for (Consumer<SettlementChangeEvent> listener : List.copyOf(settlementListeners)) {
            try {
                listener.accept(event);
            } catch (RuntimeException e) {
                if (loggedListenerFailures.add(e.getClass().getName())) {
                    LOGGER.log(Level.WARNING, "A settlement change listener failed", e);
                }
            }
        }
    }

    private Stored stored(UUID target, Key key) {
        Map<Key, Stored> own = properties.get(target);
        return own == null ? null : own.get(key);
    }

    private void logFailedQuery(Key key, String reason, Throwable cause) {
        if (failedQueries.add(key)) {
            LOGGER.log(Level.WARNING, "Location query " + key + " failed, so it gives no value: " + reason, cause);
        }
    }

    private static boolean covers(Box bounds, int x, int z) {
        return x >= bounds.minX() && x <= bounds.maxX() && z >= bounds.minZ() && z <= bounds.maxZ();
    }

    /** A stored value and the time it was last changed. */
    private record Stored(Object value, long writtenAt) {
    }

    /** A recorded event and its recording order. */
    private record StoredEvent(HistoryEvent event, long sequence) {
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
            put(target, key, value);
        }

        @Override
        public void clearProperty(UUID target, PropertyKey<?> key) {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(key, "key");
            requireHeld();
            requireOwnKey(key.key());
            clear(target, key);
        }

        @Override
        public void replaceConditions(Key key, Map<UUID, String> valueByRegion) {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(valueByRegion, "valueByRegion");
            requireHeld();
            requireOwnKey(key);
            for (Map.Entry<UUID, String> entry : valueByRegion.entrySet()) {
                Objects.requireNonNull(entry.getKey(), "region");
                Objects.requireNonNull(entry.getValue(), "value");
                if (entry.getValue().length() > Condition.MAX_VALUE_LENGTH) {
                    throw new IllegalArgumentException("Condition value must be at most "
                            + Condition.MAX_VALUE_LENGTH + " characters: " + entry.getValue().length());
                }
            }
            long now = clock.getAsLong();
            for (UUID region : new ArrayList<>(conditions.keySet())) {
                Map<Key, Condition> own = conditions.get(region);
                if (own.containsKey(key) && !valueByRegion.containsKey(region)) {
                    own.remove(key);
                    if (own.isEmpty()) {
                        conditions.remove(region);
                    }
                }
            }
            for (Map.Entry<UUID, String> entry : valueByRegion.entrySet()) {
                Map<Key, Condition> own = conditions.get(entry.getKey());
                Condition current = own == null ? null : own.get(key);
                if (current != null && current.value().equals(entry.getValue())) {
                    continue;
                }
                conditions.computeIfAbsent(entry.getKey(), id -> new HashMap<>())
                        .put(key, new Condition(key, entry.getKey(), entry.getValue(), now));
            }
        }

        @Override
        public Region saveSettlement(SettlementSpec spec) {
            Objects.requireNonNull(spec, "spec");
            requireHeld();
            if (spec.id() == null) {
                return saveOverlay(null, spec.world(), spec.name(), WorldCore.SETTLEMENT, spec.box(), name, 0,
                        id -> describe(id, spec));
            }
            Region existing = knownSettlement(spec.id());
            if (!existing.owner().equals(name)) {
                throw new IllegalStateException("The settlement " + spec.id() + " is owned by " + existing.owner());
            }
            return saveOverlay(existing.id(), spec.world(), spec.name(), WorldCore.SETTLEMENT, spec.box(),
                    existing.owner(), existing.priority(),
                    id -> describe(id, spec));
        }

        @Override
        public void removeSettlement(UUID id) {
            Objects.requireNonNull(id, "id");
            requireHeld();
            Region found = regions.get(id);
            if (found == null) {
                return;
            }
            if (!found.overlay() || !WorldCore.SETTLEMENT.equals(found.type())) {
                throw new IllegalArgumentException("The region " + id + " is not a settlement");
            }
            if (!found.owner().equals(name)) {
                throw new IllegalStateException("The settlement " + id + " is owned by " + found.owner());
            }
            removeOverlay(found);
        }

        @Override
        public void record(HistoryEvent event) {
            Objects.requireNonNull(event, "event");
            requireHeld();
            requireOwnKey(event.type());
            String stored = name + ":" + event.idempotencyKey();
            if (!recordedKeys.add(stored)) {
                return;
            }
            history.add(new StoredEvent(event, history.size()));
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
            return CompletableFuture.completedFuture(null);
        }

        private void requireHeld() {
            if (holders.get(name) != owner) {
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
