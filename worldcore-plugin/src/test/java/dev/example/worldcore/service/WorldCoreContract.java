package dev.example.worldcore.service;

import dev.example.worldcore.api.ApiVersion;
import dev.example.worldcore.api.Condition;
import dev.example.worldcore.api.EntryFragment;
import dev.example.worldcore.api.HistoryEvent;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Namespace;
import dev.example.worldcore.api.PropertyKey;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.Stamped;
import dev.example.worldcore.api.WorldCore;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.SettlementSpec;
import dev.example.worldcore.api.SettlementType;
import dev.example.worldcore.api.event.SettlementChangeEvent;
import java.util.ArrayList;
import java.util.function.Consumer;
import java.util.Comparator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Behaviour every {@link WorldCore} must show. Subclasses supply the implementation and a way to
 * place a base region at a column.
 */
abstract class WorldCoreContract {

    private static final Key NOTE_KEY = new Key("alpha", "note");
    private static final Key LEVEL_KEY = new Key("alpha", "level");
    private static final PropertyKey<String> TEXT = new PropertyKey<>(NOTE_KEY, String.class);
    private static final PropertyKey<Double> LEVEL = new PropertyKey<>(LEVEL_KEY, Double.class);
    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final Key ZONE = new Key("alpha", "zone");
    private static final Key OTHER = new Key("alpha", "other");
    private static final Key DANGER = new Key("alpha", "danger");
    private static final Key RAID = new Key("alpha", "raid");
    private static final Key FOREST = new Key("alpha", "forest");
    private static final Key BETA_TAG = new Key("alpha", "b_tag");
    private static final Key ALPHA_TAG = new Key("alpha", "a_tag");

    private final UUID world = UUID.randomUUID();
    private long now = 1_000L;
    private final LongSupplier clock = () -> now;

    /**
     * Creates a fresh implementation.
     *
     * @param clock current time in epoch milliseconds, for property times
     * @return the implementation
     */
    abstract WorldCore create(LongSupplier clock);

    /**
     * Places a base region that covers a column of a world. The world must be known to the
     * implementation afterwards.
     *
     * @param world the world id
     * @param x block x coordinate
     * @param z block z coordinate
     * @return the placed region
     */
    abstract Region placeRegion(UUID world, int x, int z);

    /** Sets or removes a tag on a region, through the implementation's own method. */
    abstract void setTag(UUID region, Key tag, boolean present);

    /** Makes every chunk loaded or unloaded for location queries. */
    abstract void setChunksLoaded(boolean loaded);

    /** Drops the providers of the plugin's namespace, as the plugin listener does on disable. */
    abstract void pluginDisabled(Plugin plugin);

    /** The entry fragments registered so far, by key. */
    abstract Map<Key, EntryFragment> fragments();

    /** Creates an overlay through the implementation's administrator method, with its rules applied. */
    abstract Region placeOverlay(UUID world, Key type, String name, Box box, String owner, int priority);

    /** Makes a world active or inactive. An inactive world has no lookups. */
    abstract void setWorldActive(UUID world, boolean active);

    /** The settlement changes fired so far, in order. */
    abstract List<SettlementChangeEvent> settlementChanges();

    /** Adds a listener for settlement changes. */
    abstract void onSettlementChange(Consumer<SettlementChangeEvent> listener);

    /** Makes a region or block box for a settlement, from y -64 to 319. */
    static Box box(int minX, int minZ, int maxX, int maxZ) {
        return new Box(minX, -64, minZ, maxX, 319, maxZ);
    }

    /** Creates a settlement spec in the test world, for the given name and box. */
    SettlementSpec spec(UUID id, String name, Box box) {
        return new SettlementSpec(id, world, name, box);
    }

    static Plugin plugin(String name, boolean enabled) {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn(name);
        when(plugin.isEnabled()).thenReturn(enabled);
        return plugin;
    }

    @Test
    void reportsTheCurrentApiVersion() {
        assertEquals(ApiVersion.CURRENT, create(clock).apiVersion());
    }

    @Test
    void baseRegionFindsThePlacedRegionAndMissesOtherColumns() {
        WorldCore core = create(clock);
        Region placed = placeRegion(world, 10, 20);
        assertEquals(Optional.of(placed), core.baseRegion(world, 10, 20));
        assertTrue(core.baseRegion(world, 10_000_000, 10_000_000).isEmpty());
        assertTrue(core.baseRegion(UUID.randomUUID(), 10, 20).isEmpty());
    }

    @Test
    void regionFindsByIdAndMissesUnknownIds() {
        WorldCore core = create(clock);
        Region placed = placeRegion(world, 5, 5);
        assertEquals(Optional.of(placed), core.region(placed.id()));
        assertTrue(core.region(UUID.randomUUID()).isEmpty());
    }

    @Test
    void baseRegionsListsThePlacedRegionsSortedByNameAndCannotBeChanged() {
        WorldCore core = create(clock);
        Region first = placeRegion(world, 0, 0);
        Region second = placeRegion(world, 100_000, 0);
        Collection<Region> all = core.baseRegions(world);
        assertEquals(2, all.size());
        assertTrue(all.contains(first));
        assertTrue(all.contains(second));
        List<String> names = all.stream().map(Region::name).toList();
        assertEquals(names.stream().sorted().toList(), names);
        assertThrows(UnsupportedOperationException.class, () -> all.add(first));
        assertTrue(core.baseRegions(UUID.randomUUID()).isEmpty());
    }

    @Test
    void propertiesStoreStringsAndDoublesOnWorldsAndRegions() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        Region region = placeRegion(world, 0, 0);
        UUID anyTarget = UUID.randomUUID();
        ns.setProperty(world, TEXT, "forest");
        ns.setProperty(region.id(), LEVEL, 2.5);
        ns.setProperty(anyTarget, LEVEL, -0.25);
        assertEquals(Optional.of(new Stamped<>("forest", 1_000L)), core.property(world, TEXT));
        assertEquals(Optional.of(new Stamped<>(2.5, 1_000L)), core.property(region.id(), LEVEL));
        assertEquals(Optional.of(new Stamped<>(-0.25, 1_000L)), core.property(anyTarget, LEVEL));
    }

    @Test
    void setPropertyRejectsAKeyFromAnotherNamespace() {
        Namespace ns = create(clock).claim(plugin("Alpha", true));
        PropertyKey<String> other = new PropertyKey<>(new Key("beta", "note"), String.class);
        assertThrows(IllegalArgumentException.class, () -> ns.setProperty(world, other, "x"));
        assertThrows(IllegalArgumentException.class, () -> ns.clearProperty(world, other));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void setPropertyRejectsAWrongTypeThroughRawTypes() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        PropertyKey raw = TEXT;
        assertThrows(IllegalArgumentException.class, () -> ns.setProperty(world, raw, (Object) 1.0));
        assertTrue(core.property(world, TEXT).isEmpty());
    }

    @Test
    void setPropertyRejectsNull() {
        Namespace ns = create(clock).claim(plugin("Alpha", true));
        assertThrows(NullPointerException.class, () -> ns.setProperty(world, TEXT, null));
    }

    @Test
    void setPropertyAcceptsA4096CharacterStringAndRejects4097() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        ns.setProperty(world, TEXT, "a".repeat(4096));
        assertEquals(4096, core.property(world, TEXT).orElseThrow().value().length());
        assertThrows(IllegalArgumentException.class, () -> ns.setProperty(world, TEXT, "a".repeat(4097)));
    }

    @Test
    void setPropertyRejectsNaNAndInfinity() {
        Namespace ns = create(clock).claim(plugin("Alpha", true));
        assertThrows(IllegalArgumentException.class, () -> ns.setProperty(world, LEVEL, Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> ns.setProperty(world, LEVEL, Double.POSITIVE_INFINITY));
    }

    @Test
    void propertyIsEmptyWhenAbsentOrStoredWithAnotherType() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        assertTrue(core.property(world, TEXT).isEmpty());
        ns.setProperty(world, TEXT, "forest");
        PropertyKey<Double> asNumber = new PropertyKey<>(NOTE_KEY, Double.class);
        assertTrue(core.property(world, asNumber).isEmpty());
    }

    @Test
    void anEqualValueKeepsItsWrittenTime() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        now = 1_000L;
        ns.setProperty(world, LEVEL, 2.5);
        now = 9_000L;
        ns.setProperty(world, LEVEL, 2.5);
        assertEquals(Optional.of(new Stamped<>(2.5, 1_000L)), core.property(world, LEVEL));
    }

    @Test
    void aChangedValueUpdatesItsWrittenTime() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        now = 1_000L;
        ns.setProperty(world, LEVEL, 2.5);
        now = 3_000L;
        ns.setProperty(world, LEVEL, 3.5);
        assertEquals(Optional.of(new Stamped<>(3.5, 3_000L)), core.property(world, LEVEL));
    }

    @Test
    void clearRemovesTheValue() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        ns.setProperty(world, TEXT, "forest");
        ns.clearProperty(world, TEXT);
        assertTrue(core.property(world, TEXT).isEmpty());
    }

    @Test
    void clearingAnAbsentKeyIsHarmless() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        ns.clearProperty(world, TEXT);
        ns.clearProperty(world, TEXT);
        assertTrue(core.property(world, TEXT).isEmpty());
    }

    @Test
    void theSamePluginClaimingAgainGetsAWorkingNamespace() {
        WorldCore core = create(clock);
        Plugin alpha = plugin("Alpha", true);
        Namespace first = core.claim(alpha);
        Namespace second = core.claim(alpha);
        assertEquals("alpha", second.name());
        second.setProperty(world, TEXT, "one");
        first.setProperty(world, TEXT, "two");
        assertEquals(Optional.of(new Stamped<>("two", now)), core.property(world, TEXT));
    }

    @Test
    void theReservedNameIsRefused() {
        WorldCore core = create(clock);
        assertThrows(IllegalStateException.class, () -> core.claim(plugin("WorldCore", true)));
    }

    @Test
    void aNameThatIsNotAValidKeyPartIsRefused() {
        WorldCore core = create(clock);
        assertThrows(IllegalArgumentException.class, () -> core.claim(plugin("Bad-Name", true)));
        assertThrows(IllegalArgumentException.class, () -> core.claim(plugin("has space", true)));
    }

    @Test
    void anEnabledHolderBlocksAnotherPlugin() {
        WorldCore core = create(clock);
        core.claim(plugin("Alpha", true));
        assertThrows(IllegalStateException.class, () -> core.claim(plugin("Alpha", true)));
    }

    @Test
    void aDisabledHolderCanBeReplacedAndTheOldNamespaceStops() {
        WorldCore core = create(clock);
        Plugin old = plugin("Alpha", true);
        Namespace stale = core.claim(old);
        stale.setProperty(world, TEXT, "before");
        when(old.isEnabled()).thenReturn(false);

        Namespace fresh = core.claim(plugin("Alpha", true));
        assertThrows(IllegalStateException.class, () -> stale.setProperty(world, TEXT, "after"));
        assertThrows(IllegalStateException.class, () -> stale.clearProperty(world, TEXT));
        fresh.setProperty(world, TEXT, "after");
        assertEquals(Optional.of(new Stamped<>("after", now)), core.property(world, TEXT));
    }

    @Test
    void flushCompletes() throws Exception {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        ns.setProperty(world, TEXT, "forest");
        ns.flush().get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    @Test
    void backupCompletesWithAFolder() throws Exception {
        WorldCore core = create(clock);
        assertEquals("backups", core.backup().get(WAIT.toSeconds(), TimeUnit.SECONDS).getParent()
                .getFileName().toString());
    }

    @Test
    void aPlaceIsNamedByItsSettlementAndRegion() throws Exception {
        WorldCore core = create(clock);
        Region base = placeRegion(world, 5, 5);
        assertEquals(List.of(base), core.regionsAt(world, 5, 70, 5));
        assertEquals(WorldCore.WILDERNESS, core.placeName(world, 5, 70, 5).orElseThrow());
        Region town = core.claim(plugin("Alpha", true)).saveSettlement(new SettlementSpec(
                null, world, "Oakhollow", new Box(0, 0, 0, 9, 99, 9)));
        assertEquals(List.of(town, base), core.regionsAt(world, 5, 70, 5));
        assertEquals("Oakhollow", core.placeName(world, 5, 70, 5).orElseThrow());
    }

    @Test
    void conditionsAndHistoryAndQueriesRefuseAKeyFromAnotherNamespace() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        Key foreign = new Key("beta", "zone");
        UUID region = placeRegion(world, 0, 0).id();
        assertThrows(IllegalArgumentException.class, () -> ns.replaceConditions(foreign, Map.of(region, "x")));
        assertThrows(IllegalArgumentException.class,
                () -> ns.record(new HistoryEvent(world, foreign, now, "detail", "key")));
        assertThrows(IllegalArgumentException.class, () -> ns.registerQuery(foreign, (w, x, y, z) -> OptionalDouble.of(1)));
        assertThrows(IllegalArgumentException.class, () -> ns.registerFragment(foreign, (player, r) -> null));
    }

    @Test
    void aStaleNamespaceRefusesEveryNewWrite() {
        WorldCore core = create(clock);
        Plugin old = plugin("Alpha", true);
        Namespace stale = core.claim(old);
        when(old.isEnabled()).thenReturn(false);
        core.claim(plugin("Alpha", true));
        UUID region = placeRegion(world, 0, 0).id();
        assertThrows(IllegalStateException.class, () -> stale.replaceConditions(ZONE, Map.of(region, "x")));
        assertThrows(IllegalStateException.class,
                () -> stale.record(new HistoryEvent(world, RAID, now, "detail", "key")));
        assertThrows(IllegalStateException.class, () -> stale.registerQuery(DANGER, (w, x, y, z) -> OptionalDouble.of(1)));
        assertThrows(IllegalStateException.class, () -> stale.registerFragment(DANGER, (player, r) -> null));
    }

    @Test
    void replaceConditionsMakesTheMapTheCompleteSetOfThatKey() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        UUID a = placeRegion(world, 0, 0).id();
        UUID b = placeRegion(world, 100_000, 0).id();
        UUID c = placeRegion(world, 0, 100_000).id();
        now = 1_000L;
        ns.replaceConditions(ZONE, Map.of(a, "high", b, "low"));
        ns.replaceConditions(OTHER, Map.of(a, "kept"));
        assertEquals(List.of(new Condition(OTHER, a, "kept", 1_000L), new Condition(ZONE, a, "high", 1_000L)),
                core.conditions(a));
        now = 2_000L;
        ns.replaceConditions(ZONE, Map.of(a, "high", c, "low"));
        assertEquals(List.of(new Condition(OTHER, a, "kept", 1_000L), new Condition(ZONE, a, "high", 1_000L)),
                core.conditions(a));
        assertTrue(core.conditions(b).isEmpty());
        assertEquals(List.of(new Condition(ZONE, c, "low", 2_000L)), core.conditions(c));
        now = 3_000L;
        ns.replaceConditions(ZONE, Map.of(a, "extreme"));
        assertEquals(List.of(new Condition(OTHER, a, "kept", 1_000L), new Condition(ZONE, a, "extreme", 3_000L)),
                core.conditions(a));
        assertTrue(core.conditions(c).isEmpty());
        ns.replaceConditions(ZONE, Map.of());
        assertEquals(List.of(new Condition(OTHER, a, "kept", 1_000L)), core.conditions(a));
        assertTrue(core.conditions(c).isEmpty());
    }

    @Test
    void replaceConditionsValidatesEverythingBeforeChangingAnything() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        UUID a = placeRegion(world, 0, 0).id();
        UUID b = placeRegion(world, 100_000, 0).id();
        now = 1_000L;
        ns.replaceConditions(ZONE, Map.of(a, "high"));
        String tooLong = "x".repeat(Condition.MAX_VALUE_LENGTH + 1);
        assertThrows(IllegalArgumentException.class,
                () -> ns.replaceConditions(ZONE, Map.of(a, "changed", b, tooLong)));
        assertEquals(List.of(new Condition(ZONE, a, "high", 1_000L)), core.conditions(a));
        assertTrue(core.conditions(b).isEmpty());
        ns.replaceConditions(ZONE, Map.of(a, "x".repeat(Condition.MAX_VALUE_LENGTH)));
        assertEquals(Condition.MAX_VALUE_LENGTH, core.conditions(a).get(0).value().length());
    }

    @Test
    void conditionsAreSortedByKeyTextAndCannotBeChanged() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        UUID a = placeRegion(world, 0, 0).id();
        ns.replaceConditions(ZONE, Map.of(a, "z"));
        ns.replaceConditions(DANGER, Map.of(a, "d"));
        List<Condition> found = core.conditions(a);
        assertEquals(List.of(DANGER, ZONE), found.stream().map(Condition::key).toList());
        assertThrows(UnsupportedOperationException.class, () -> found.add(found.get(0)));
    }

    @Test
    void regionsAreFoundByTagWhileTheirWorldAndOwnerAreActive() {
        WorldCore core = create(clock);
        UUID base = placeRegion(world, 0, 0).id();
        UUID arena = placeOverlay(world, FOREST, "Arena", new Box(0, 0, 0, 9, 9, 9), Region.OWNER_ADMIN, 0).id();
        UUID orphan = placeOverlay(world, FOREST, "Old", new Box(0, 0, 0, 9, 9, 9), "gone", 0).id();
        for (UUID region : List.of(base, arena, orphan)) {
            setTag(region, ALPHA_TAG, true);
        }
        setTag(base, BETA_TAG, true);

        assertEquals(Set.of(base, arena), ids(core.regionsWithTag(ALPHA_TAG)));
        assertEquals(Set.of(base), ids(core.regionsWithTag(BETA_TAG)));
        setTag(base, BETA_TAG, false);
        assertEquals(Set.of(), ids(core.regionsWithTag(BETA_TAG)));
        setWorldActive(world, false);
        assertEquals(Set.of(), ids(core.regionsWithTag(ALPHA_TAG)));
    }

    private static Set<UUID> ids(Collection<Region> regions) {
        return regions.stream().map(Region::id).collect(java.util.stream.Collectors.toSet());
    }

    @Test
    void aBlockHasTheTagsOfItsBaseRegionAndActiveOverlays() {
        WorldCore core = create(clock);
        UUID base = placeRegion(world, 5, 5).id();
        UUID arena = placeOverlay(world, FOREST, "Arena", new Box(0, 0, 0, 9, 9, 9), Region.OWNER_ADMIN, 0).id();
        UUID orphan = placeOverlay(world, FOREST, "Old", new Box(0, 0, 0, 9, 9, 9), "gone", 0).id();

        setTag(orphan, ALPHA_TAG, true);
        assertFalse(core.hasTag(world, 5, 5, 5, ALPHA_TAG));
        setTag(arena, ALPHA_TAG, true);
        assertTrue(core.hasTag(world, 5, 5, 5, ALPHA_TAG));
        assertFalse(core.hasTag(world, 5, 50, 5, ALPHA_TAG));
        setTag(base, BETA_TAG, true);
        assertTrue(core.hasTag(world, 5, 50, 5, BETA_TAG));
        setWorldActive(world, false);
        assertFalse(core.hasTag(world, 5, 5, 5, ALPHA_TAG));
    }

    @Test
    void tagsAreAddedRemovedSortedAndCannotBeChanged() {
        WorldCore core = create(clock);
        UUID a = placeRegion(world, 0, 0).id();
        assertTrue(core.tags(a).isEmpty());
        setTag(a, BETA_TAG, true);
        setTag(a, ALPHA_TAG, true);
        setTag(a, ALPHA_TAG, true);
        assertEquals(List.of(ALPHA_TAG, BETA_TAG), List.copyOf(core.tags(a)));
        Set<Key> found = core.tags(a);
        assertThrows(UnsupportedOperationException.class, () -> found.add(FOREST));
        setTag(a, BETA_TAG, false);
        assertEquals(Set.of(ALPHA_TAG), core.tags(a));
        assertEquals(Set.of(ALPHA_TAG, BETA_TAG), found, "a set that was handed out does not change");
        setTag(a, ALPHA_TAG, false);
        assertTrue(core.tags(a).isEmpty());
        assertTrue(core.tags(UUID.randomUUID()).isEmpty());
    }

    @Test
    void historyIsNewestFirstAndLimitedAndKeepsKeysWithoutPrefix() throws Exception {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        UUID a = world;
        ns.record(new HistoryEvent(a, RAID, 100L, "first", "k1"));
        ns.record(new HistoryEvent(a, RAID, 300L, "third", "k3"));
        ns.record(new HistoryEvent(a, RAID, 200L, "second", "k2"));
        HistoryEvent first = new HistoryEvent(a, RAID, 100L, "first", "k1");
        HistoryEvent second = new HistoryEvent(a, RAID, 200L, "second", "k2");
        HistoryEvent third = new HistoryEvent(a, RAID, 300L, "third", "k3");
        assertEquals(List.of(third, second, first), read(core, a, 10));
        assertEquals(List.of(third, second), read(core, a, 2));
        assertThrows(IllegalArgumentException.class, () -> core.history(a, 0));
        assertThrows(IllegalArgumentException.class, () -> core.history(a, 1001));
        assertEquals(3, read(core, a, 1000).size());
        assertTrue(read(core, UUID.randomUUID(), 10).isEmpty());
    }

    @Test
    void historyOrdersEqualTimesNewestRecordedFirst() throws Exception {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        UUID a = world;
        ns.record(new HistoryEvent(a, RAID, 500L, "one", "one"));
        ns.record(new HistoryEvent(a, RAID, 500L, "two", "two"));
        assertEquals(List.of("two", "one"), read(core, a, 10).stream().map(HistoryEvent::detail).toList());
    }

    @Test
    void historyIncludesEventsRecordedBeforeTheCallWithoutWaiting() throws Exception {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        UUID a = world;
        ns.record(new HistoryEvent(a, RAID, 1L, "just now", "just-now"));
        assertEquals(List.of("just now"), core.history(a, 5).thenApply(
                events -> events.stream().map(HistoryEvent::detail).toList()).get(WAIT.toSeconds(), TimeUnit.SECONDS));
    }

    @Test
    void aRepeatedIdempotencyKeyIsIgnoredPerNamespace() throws Exception {
        WorldCore core = create(clock);
        Namespace alpha = core.claim(plugin("Alpha", true));
        Namespace beta = core.claim(plugin("Beta", true));
        UUID a = world;
        alpha.record(new HistoryEvent(a, RAID, 1L, "original", "same"));
        alpha.record(new HistoryEvent(a, RAID, 2L, "repeat", "same"));
        beta.record(new HistoryEvent(a, new Key("beta", "visit"), 3L, "other plugin", "same"));
        List<HistoryEvent> events = read(core, a, 10);
        assertEquals(List.of("other plugin", "original"), events.stream().map(HistoryEvent::detail).toList());
        assertEquals(List.of("same", "same"), events.stream().map(HistoryEvent::idempotencyKey).toList());
    }

    @Test
    void aQueryIsEmptyWithoutAProviderOrALoadedChunkAndDoesNotRunWhenUnloaded() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        int[] calls = {0};
        assertTrue(core.query(DANGER, world, 5, 64, 5).isEmpty());
        ns.registerQuery(DANGER, (w, x, y, z) -> {
            calls[0]++;
            return OptionalDouble.of(3.5);
        });
        assertEquals(OptionalDouble.of(3.5), core.query(DANGER, world, 5, 64, 5));
        setChunksLoaded(false);
        assertTrue(core.query(DANGER, world, 5, 64, 5).isEmpty());
        assertEquals(1, calls[0]);
        setChunksLoaded(true);
        assertTrue(core.query(new Key("alpha", "missing"), world, 5, 64, 5).isEmpty());
    }

    @Test
    void aQueryWithANonFiniteOrThrowingResultGivesEmpty() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        Key nan = new Key("alpha", "nan");
        Key infinite = new Key("alpha", "infinite");
        Key broken = new Key("alpha", "broken");
        ns.registerQuery(nan, (w, x, y, z) -> OptionalDouble.of(Double.NaN));
        ns.registerQuery(infinite, (w, x, y, z) -> OptionalDouble.of(Double.POSITIVE_INFINITY));
        ns.registerQuery(broken, (w, x, y, z) -> {
            throw new IllegalStateException("boom");
        });
        assertTrue(core.query(nan, world, 1, 1, 1).isEmpty());
        assertTrue(core.query(infinite, world, 1, 1, 1).isEmpty());
        assertTrue(core.query(broken, world, 1, 1, 1).isEmpty());
        assertTrue(core.query(broken, world, 1, 1, 1).isEmpty());
    }

    @Test
    void registeringAgainReplacesTheQuery() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        ns.registerQuery(DANGER, (w, x, y, z) -> OptionalDouble.of(1));
        ns.registerQuery(DANGER, (w, x, y, z) -> OptionalDouble.of(2));
        assertEquals(OptionalDouble.of(2), core.query(DANGER, world, 0, 0, 0));
    }

    @Test
    void oneActivePluginAtATimeProvidesTheSharedTemperature() {
        WorldCore core = create(clock);
        Plugin alpha = plugin("Alpha", true);
        Namespace first = core.claim(alpha);
        Namespace second = core.claim(plugin("Beta", true));
        assertTrue(core.query(WorldCore.TEMPERATURE, world, 0, 0, 0).isEmpty());
        first.registerQuery(WorldCore.TEMPERATURE, (w, x, y, z) -> OptionalDouble.of(1));
        first.registerQuery(WorldCore.TEMPERATURE, (w, x, y, z) -> OptionalDouble.of(2));
        assertThrows(IllegalStateException.class,
                () -> second.registerQuery(WorldCore.TEMPERATURE, (w, x, y, z) -> OptionalDouble.of(3)));
        assertEquals(OptionalDouble.of(2), core.query(WorldCore.TEMPERATURE, world, 0, 0, 0));
        pluginDisabled(alpha);
        assertTrue(core.query(WorldCore.TEMPERATURE, world, 0, 0, 0).isEmpty());
        second.registerQuery(WorldCore.TEMPERATURE, (w, x, y, z) -> OptionalDouble.of(3));
        assertEquals(OptionalDouble.of(3), core.query(WorldCore.TEMPERATURE, world, 0, 0, 0));
    }

    @Test
    void aSharedKeyIsOnlyForQueriesAndOtherWorldCoreKeysAreRefused() {
        Namespace ns = create(clock).claim(plugin("Alpha", true));
        assertThrows(IllegalArgumentException.class,
                () -> ns.registerQuery(WorldCore.SETTLEMENT, (w, x, y, z) -> OptionalDouble.of(1)));
        assertThrows(IllegalArgumentException.class,
                () -> ns.registerFragment(WorldCore.TEMPERATURE, (player, r) -> null));
    }

    @Test
    void pluginDisabledDropsItsQueriesAndFragmentsButNotOthers() {
        WorldCore core = create(clock);
        Plugin alpha = plugin("Alpha", true);
        Namespace ns = core.claim(alpha);
        EntryFragment fragment = (player, r) -> null;
        ns.registerQuery(DANGER, (w, x, y, z) -> OptionalDouble.of(1));
        ns.registerFragment(FOREST, fragment);
        pluginDisabled(plugin("Beta", true));
        assertEquals(OptionalDouble.of(1), core.query(DANGER, world, 0, 0, 0));
        assertSame(fragment, fragments().get(FOREST));
        pluginDisabled(alpha);
        assertTrue(core.query(DANGER, world, 0, 0, 0).isEmpty());
        assertTrue(fragments().isEmpty());
    }

    @Test
    void fragmentsAreSortedByKeyTextAndCannotBeChanged() {
        WorldCore core = create(clock);
        Namespace ns = core.claim(plugin("Alpha", true));
        EntryFragment fragment = (player, r) -> null;
        ns.registerFragment(FOREST, fragment);
        ns.registerFragment(DANGER, fragment);
        assertEquals(List.of(DANGER, FOREST), List.copyOf(fragments().keySet()));
        Map<Key, EntryFragment> found = fragments();
        assertThrows(UnsupportedOperationException.class, () -> found.clear());
    }

    @Test
    void saveSettlementCreatesAnOwnedSettlementWithPriorityZeroAndAHistoryEvent() throws Exception {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Namespace ns = core.claim(plugin("Alpha", true));

        Region town = ns.saveSettlement(spec(null, "Oak Town", box(0, 0, 99, 99)));

        assertNotNull(town.id());
        assertTrue(town.overlay());
        assertEquals(WorldCore.SETTLEMENT, town.type());
        assertEquals("alpha", town.owner());
        assertEquals(0, town.priority());
        assertEquals(now, town.createdAt());
        assertEquals(Optional.of(town), core.region(town.id()));
        assertEquals(Optional.of(town), core.settlement(world, 50, 0, 50));
        assertEquals(List.of(town), core.overlays(world, 50, 0, 50));
        assertEquals(List.of(town), List.copyOf(core.settlements()));
        List<HistoryEvent> history = read(core, town.id(), 10);
        assertEquals(1, history.size());
        assertEquals(new Key("worldcore", "settlement_created"), history.get(0).type());
        assertEquals("Oak Town", history.get(0).detail());
        assertEquals("settlement_created:" + town.id(), history.get(0).idempotencyKey());
        assertEquals(1, settlementChanges().size());
        assertTrue(settlementChanges().get(0).getBefore().isEmpty());
        assertEquals(Optional.of(town), settlementChanges().get(0).getAfter());
    }

    @Test
    void saveSettlementUpdatesNameWorldAndBoxAndKeepsIdCreatedAtAndType() throws Exception {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        UUID other = UUID.randomUUID();
        placeRegion(other, 0, 0);
        Namespace ns = core.claim(plugin("Alpha", true));
        Region first = ns.saveSettlement(spec(null, "Oak Town", box(0, 0, 99, 99)));
        now = 2_000L;

        Region second = ns.saveSettlement(new SettlementSpec(first.id(), other, "Birch Town", box(10, 10, 60, 60)));

        assertEquals(first.id(), second.id());
        assertEquals(other, second.world());
        assertEquals("Birch Town", second.name());
        assertEquals(box(10, 10, 60, 60), second.bounds());
        assertEquals(first.createdAt(), second.createdAt());
        assertEquals(WorldCore.SETTLEMENT, second.type());
        assertEquals(0, second.priority());
        assertEquals(Optional.of(second), core.region(first.id()));
        assertTrue(core.settlement(world, 5, 0, 5).isEmpty());
        assertEquals(Optional.of(second), core.settlement(other, 20, 0, 20));
        assertEquals(2, settlementChanges().size());
        assertEquals(Optional.of(first), settlementChanges().get(1).getBefore());
        assertEquals(Optional.of(second), settlementChanges().get(1).getAfter());
    }

    @Test
    void aSettlementHasTheTypeItsPluginGaveIt() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Namespace ns = core.claim(plugin("Alpha", true));
        List<SettlementType> seen = new ArrayList<>();
        onSettlementChange(event -> event.getAfter().ifPresent(after -> seen.add(core.settlementType(after))));

        Region claim = ns.saveSettlement(new SettlementSpec(null, world, "Claim", box(0, 0, 9, 9),
                SettlementType.PLAYER_CLAIM, null));
        Region town = ns.saveSettlement(spec(null, "Town", box(20, 20, 29, 29)));
        assertEquals(List.of(SettlementType.PLAYER_CLAIM, SettlementType.CUSTOM), seen, "listeners can read it");
        assertEquals(SettlementType.PLAYER_CLAIM, core.settlementType(claim));

        ns.saveSettlement(new SettlementSpec(town.id(), world, "Town", box(20, 20, 29, 29), SettlementType.VILLAGE,
                null));
        assertEquals(SettlementType.VILLAGE, core.settlementType(town));
        assertEquals(2, settlementChanges().size());
    }

    @Test
    void aSettlementHasTheLandownerItsPluginGaveIt() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Namespace ns = core.claim(plugin("Alpha", true));
        UUID steve = UUID.randomUUID();
        List<Optional<UUID>> seen = new ArrayList<>();
        onSettlementChange(event -> event.getAfter().ifPresent(after -> seen.add(core.landowner(after))));

        Region claim = ns.saveSettlement(new SettlementSpec(null, world, "Claim", box(0, 0, 9, 9),
                SettlementType.PLAYER_CLAIM, steve));
        assertEquals(List.of(Optional.of(steve)), seen, "listeners can read it");

        ns.saveSettlement(new SettlementSpec(claim.id(), world, "Claim", box(0, 0, 9, 9),
                SettlementType.PLAYER_CLAIM, null));
        assertEquals(Optional.empty(), core.landowner(claim));
    }

    @Test
    void onlySettlementsHaveATypeAndWorldCoresOwnAreVillagesUntilAStructureIsKnown() {
        WorldCore core = create(clock);
        Region base = placeRegion(world, 0, 0);
        Region old = placeOverlay(world, WorldCore.SETTLEMENT, "Ashford", box(0, 0, 9, 9), Region.OWNER_WORLDCORE, 0);

        assertThrows(IllegalArgumentException.class, () -> core.settlementType(base));
        assertEquals(SettlementType.VILLAGE, core.settlementType(old));
    }

    @Test
    void savingIdenticalValuesChangesNothingAndFiresNoEvent() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Namespace ns = core.claim(plugin("Alpha", true));
        Region town = ns.saveSettlement(spec(null, "Oak Town", box(0, 0, 99, 99)));
        int fired = settlementChanges().size();

        Region again = ns.saveSettlement(spec(town.id(), "Oak Town", box(0, 0, 99, 99)));

        assertEquals(town, again);
        assertEquals(fired, settlementChanges().size());
    }

    @Test
    void saveSettlementRefusesUnknownIdsBaseRegionsAndOtherOwnersSettlements() {
        WorldCore core = create(clock);
        Region base = placeRegion(world, 0, 0);
        Namespace alpha = core.claim(plugin("Alpha", true));
        Namespace beta = core.claim(plugin("Beta", true));
        Region betaTown = beta.saveSettlement(spec(null, "Beta Town", box(0, 0, 9, 9)));

        assertThrows(IllegalArgumentException.class,
                () -> alpha.saveSettlement(spec(UUID.randomUUID(), "Ghost", box(0, 0, 9, 9))));
        assertThrows(IllegalArgumentException.class,
                () -> alpha.saveSettlement(spec(base.id(), "Base", box(0, 0, 9, 9))));
        assertThrows(IllegalStateException.class,
                () -> alpha.saveSettlement(spec(betaTown.id(), "Stolen", box(0, 0, 9, 9))));
        assertEquals(Optional.of(betaTown), core.region(betaTown.id()));
        assertEquals("Beta Town", core.region(betaTown.id()).orElseThrow().name());
    }

    @Test
    void removeSettlementRemovesItsDataButKeepsHistoryAndFiresAnEventWithoutAfter() throws Exception {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Namespace ns = core.claim(plugin("Alpha", true));
        Region town = ns.saveSettlement(spec(null, "Oak Town", box(0, 0, 99, 99)));
        ns.setProperty(town.id(), TEXT, "village");
        ns.replaceConditions(ZONE, Map.of(town.id(), "x"));
        setTag(town.id(), ALPHA_TAG, true);

        ns.removeSettlement(town.id());

        assertTrue(core.region(town.id()).isEmpty());
        assertTrue(core.settlement(world, 50, 0, 50).isEmpty());
        assertTrue(core.settlements().isEmpty());
        assertTrue(core.property(town.id(), TEXT).isEmpty());
        assertTrue(core.conditions(town.id()).isEmpty());
        assertTrue(core.tags(town.id()).isEmpty());
        assertEquals(1, read(core, town.id(), 10).size());
        SettlementChangeEvent removed = settlementChanges().get(settlementChanges().size() - 1);
        assertEquals(Optional.of(town), removed.getBefore());
        assertTrue(removed.getAfter().isEmpty());
    }

    @Test
    void removeSettlementIgnoresUnknownIdsAndRefusesOthersSettlementsAndBaseRegions() {
        WorldCore core = create(clock);
        Region base = placeRegion(world, 0, 0);
        Namespace alpha = core.claim(plugin("Alpha", true));
        Namespace beta = core.claim(plugin("Beta", true));
        Region betaTown = beta.saveSettlement(spec(null, "Beta Town", box(0, 0, 9, 9)));
        int fired = settlementChanges().size();

        alpha.removeSettlement(UUID.randomUUID());
        assertThrows(IllegalStateException.class, () -> alpha.removeSettlement(betaTown.id()));
        assertThrows(IllegalArgumentException.class, () -> alpha.removeSettlement(base.id()));

        assertEquals(Optional.of(betaTown), core.region(betaTown.id()));
        assertEquals(fired, settlementChanges().size());
    }

    @Test
    void settlementsOfADisabledOwnerAreHiddenFromLookupsButFoundById() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Plugin alphaPlugin = plugin("Alpha", true);
        Namespace ns = core.claim(alphaPlugin);
        Region town = ns.saveSettlement(spec(null, "Oak Town", box(0, 0, 99, 99)));

        when(alphaPlugin.isEnabled()).thenReturn(false);

        assertTrue(core.overlays(world, 50, 0, 50).isEmpty());
        assertTrue(core.settlement(world, 50, 0, 50).isEmpty());
        assertTrue(core.settlements().isEmpty());
        assertEquals(Optional.of(town), core.region(town.id()));

        when(alphaPlugin.isEnabled()).thenReturn(true);

        assertEquals(Optional.of(town), core.settlement(world, 50, 0, 50));
        assertEquals(List.of(town), List.copyOf(core.settlements()));
    }

    @Test
    void aSettlementOfANamespaceTakenOverByAnotherPluginIsOwnedByTheNewHolder() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Plugin old = plugin("Alpha", true);
        Namespace stale = core.claim(old);
        Region town = stale.saveSettlement(spec(null, "Oak Town", box(0, 0, 99, 99)));
        when(old.isEnabled()).thenReturn(false);
        Namespace fresh = core.claim(plugin("Alpha", true));

        assertThrows(IllegalStateException.class, () -> stale.removeSettlement(town.id()));
        assertEquals(Optional.of(town), core.settlement(world, 50, 0, 50));
        fresh.removeSettlement(town.id());
        assertTrue(core.settlement(world, 50, 0, 50).isEmpty());
    }

    @Test
    void administratorOverlaysAreAlwaysActiveAndOnlyAnAdministratorCanRemoveThem() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Region fort = placeOverlay(world, WorldCore.SETTLEMENT, "Fort", box(0, 0, 99, 99), Region.OWNER_ADMIN, 0);
        Namespace alpha = core.claim(plugin("Alpha", true));

        assertEquals(Optional.of(fort), core.settlement(world, 50, 0, 50));
        assertEquals(List.of(fort), List.copyOf(core.settlements()));
        assertThrows(IllegalStateException.class, () -> alpha.removeSettlement(fort.id()));
        assertThrows(IllegalStateException.class,
                () -> alpha.saveSettlement(spec(fort.id(), "Taken", box(0, 0, 9, 9))));
    }

    @Test
    void overlaysAreOrderedByPriorityThenVolumeThenCreationThenId() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Key zone = new Key("alpha", "zone");
        Region big = placeOverlay(world, zone, "Big", new Box(-50, -64, -50, 50, 319, 50), Region.OWNER_WORLDCORE, 0);
        now = 1_001L;
        Region small = placeOverlay(world, zone, "Small", new Box(0, -64, 0, 5, 319, 5), Region.OWNER_WORLDCORE, 0);
        now = 1_002L;
        Region high = placeOverlay(world, zone, "High", new Box(-1, -64, -1, 1, 319, 1), Region.OWNER_WORLDCORE, 5);
        now = 1_003L;
        Region tie = placeOverlay(world, zone, "Tie", new Box(0, -64, 0, 5, 319, 5), Region.OWNER_WORLDCORE, 0);

        assertEquals(List.of(high, small, tie, big), core.overlays(world, 0, 0, 0));
        assertEquals(List.of(big), core.overlays(world, 40, 0, 40));
    }

    @Test
    void negativeCoordinatesAndVerticalBoundsAreInclusive() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Region pit = placeOverlay(world, new Key("alpha", "zone"), "Pit", new Box(-17, -64, -17, -1, 319, -1),
                Region.OWNER_WORLDCORE, 0);

        assertEquals(List.of(pit), core.overlays(world, -1, 0, -1));
        assertEquals(List.of(pit), core.overlays(world, -17, -64, -17));
        assertEquals(List.of(pit), core.overlays(world, -17, 319, -17));
        assertTrue(core.overlays(world, 0, 0, 0).isEmpty());
        assertTrue(core.overlays(world, -18, 0, -1).isEmpty());
        assertTrue(core.overlays(world, -1, -65, -1).isEmpty());
        assertTrue(core.overlays(world, -1, 320, -1).isEmpty());
        assertTrue(core.overlays(UUID.randomUUID(), -1, 0, -1).isEmpty());
        assertTrue(core.settlement(UUID.randomUUID(), -1, 0, -1).isEmpty());
    }

    @Test
    void settlementNamesNeedNotBeUniqueAndSettlementsAreSortedByNameThenId() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Namespace ns = core.claim(plugin("Alpha", true));
        Region mill1 = ns.saveSettlement(spec(null, "Mill", box(0, 0, 9, 9)));
        Region mill2 = ns.saveSettlement(spec(null, "Mill", box(100, 0, 109, 9)));
        Region alder = ns.saveSettlement(spec(null, "Alder", box(200, 0, 209, 9)));

        List<Region> mills = Stream.of(mill1, mill2).sorted(Comparator.comparing(Region::id)).toList();
        List<Region> expected = new ArrayList<>();
        expected.add(alder);
        expected.addAll(mills);
        assertEquals(expected, List.copyOf(core.settlements()));
        assertThrows(UnsupportedOperationException.class, () -> core.settlements().clear());
        assertThrows(UnsupportedOperationException.class, () -> core.overlays(world, 5, 0, 5).clear());
    }

    @Test
    void lookupsInAnInactiveWorldAreEmptyAndReturnWhenItIsActiveAgain() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Namespace ns = core.claim(plugin("Alpha", true));
        Region town = ns.saveSettlement(spec(null, "Oak Town", box(0, 0, 99, 99)));

        setWorldActive(world, false);
        assertTrue(core.overlays(world, 50, 0, 50).isEmpty());
        assertTrue(core.settlement(world, 50, 0, 50).isEmpty());
        assertEquals(Optional.of(town), core.region(town.id()));

        setWorldActive(world, true);
        assertEquals(Optional.of(town), core.settlement(world, 50, 0, 50));
    }

    @Test
    void chunkLimitsAllowExactly256ChunkColumnsAndRefuseMoreInEitherAxis() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Namespace ns = core.claim(plugin("Alpha", true));
        Box xFits = new Box(-16, -64, 0, 4079, 319, 15);
        Box zFits = new Box(0, -64, -16, 15, 319, 4079);

        assertDoesNotThrow(() -> spec(null, "Wide", xFits));
        assertDoesNotThrow(() -> spec(null, "Tall", zFits));
        assertThrows(IllegalArgumentException.class, () -> spec(null, "Too Wide", new Box(-16, -64, 0, 4080, 319, 15)));
        assertThrows(IllegalArgumentException.class, () -> spec(null, "Too Tall", new Box(0, -64, -16, 15, 319, 4080)));
        assertEquals(xFits, ns.saveSettlement(spec(null, "Wide", xFits)).bounds());
    }

    @Test
    void tagsPropertiesConditionsAndHistoryAcceptOverlayIds() throws Exception {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Namespace ns = core.claim(plugin("Alpha", true));
        Region town = ns.saveSettlement(spec(null, "Oak Town", box(0, 0, 99, 99)));

        setTag(town.id(), BETA_TAG, true);
        ns.setProperty(town.id(), LEVEL, 2.0);
        ns.replaceConditions(ZONE, Map.of(town.id(), "raided"));
        ns.record(new HistoryEvent(town.id(), RAID, now, "raid", "raid:1"));

        assertEquals(Set.of(BETA_TAG), core.tags(town.id()));
        assertEquals(Optional.of(new Stamped<>(2.0, now)), core.property(town.id(), LEVEL));
        assertEquals(List.of(new Condition(ZONE, town.id(), "raided", now)), core.conditions(town.id()));
        assertEquals(List.of("raid", "Oak Town"), read(core, town.id(), 10).stream().map(HistoryEvent::detail).toList());
    }

    @Test
    void aSettlementChangeIsVisibleToListenersAndAFailingListenerDoesNotUndoIt() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Namespace ns = core.claim(plugin("Alpha", true));
        List<Optional<Region>> seenWhenCreated = new ArrayList<>();
        onSettlementChange(event -> {
            if (event.getAfter().isPresent()) {
                seenWhenCreated.add(core.settlement(world, 50, 0, 50));
            }
        });
        onSettlementChange(event -> {
            throw new IllegalStateException("listener failure");
        });

        Region town = ns.saveSettlement(spec(null, "Oak Town", box(0, 0, 99, 99)));

        assertEquals(List.of(Optional.of(town)), seenWhenCreated);
        assertEquals(Optional.of(town), core.settlement(world, 50, 0, 50));
    }

    @Test
    void aStaleNamespaceRefusesSettlementWrites() {
        WorldCore core = create(clock);
        placeRegion(world, 0, 0);
        Plugin old = plugin("Alpha", true);
        Namespace stale = core.claim(old);
        Region town = stale.saveSettlement(spec(null, "Oak Town", box(0, 0, 99, 99)));
        when(old.isEnabled()).thenReturn(false);
        core.claim(plugin("Alpha", true));

        assertThrows(IllegalStateException.class, () -> stale.saveSettlement(spec(null, "Late", box(0, 0, 9, 9))));
        assertThrows(IllegalStateException.class, () -> stale.removeSettlement(town.id()));
    }

    private static List<HistoryEvent> read(WorldCore core, UUID target, int limit) throws Exception {
        return core.history(target, limit).get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }
}
