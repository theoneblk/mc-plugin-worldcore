package dev.example.worldcore.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.util.HashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.StorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class H2StorageTest {

    @TempDir
    Path dir;

    private final UUID world = UUID.randomUUID();
    private final UUID regionA = UUID.randomUUID();
    private final UUID regionB = UUID.randomUUID();
    private final WorldRow worldRow = new WorldRow(world, "overworld", -42L, 512, true);
    private final RegionRow withCell = new RegionRow(regionA, world, 0, -3,
            "Alpha \"North\"", "worldcore:forest", "owner", 1_000L, null);
    private final RegionRow withoutCell = new RegionRow(regionB, world, null, null,
            "Gr\u00fcn \u6f22\u5b57", "worldcore:plains", "owner2", 2_000L, null,
            new Box(-20, -64, 5, 30, 319, 40), 3);
    private final PropertyId stringId = new PropertyId(world, "ecosystem", "note");
    private final PropertyRow stringRow = new PropertyRow(stringId, "STRING",
            "He said \"hi\"; it's \u00fcn\u00efcode \u6f22\u5b57", 3_000L);
    private final PropertyId doubleId = new PropertyId(regionA, "ecosystem", "level");
    private final PropertyRow doubleRow = new PropertyRow(doubleId, "DOUBLE", "1.5", 4_000L);
    private final ConditionId zoneId = new ConditionId(regionA, "alpha", "zone");
    private final ConditionRow zoneRow = new ConditionRow(zoneId, "high \"risk\"; \u6f22", 5_000L);
    private final TagRow forestTag = new TagRow(regionA, "alpha:forest");
    private final HistoryRow raid = new HistoryRow(world, "alpha:raid", 6_000L, "raid \u00fc \"x\"", "alpha:k1");

    private static String url(Path path) {
        return "jdbc:h2:file:" + path.toAbsolutePath().toString().replace('\\', '/')
                + ";DB_CLOSE_ON_EXIT=FALSE";
    }

    private static Batch batch(Map<UUID, WorldRow> worlds, Map<UUID, RegionRow> regions,
                               Map<PropertyId, Optional<PropertyRow>> properties) {
        Map<UUID, Optional<RegionRow>> saved = new HashMap<>();
        regions.forEach((id, row) -> saved.put(id, Optional.of(row)));
        return new Batch(worlds, saved, properties, Map.of(), Map.of(), List.of());
    }

    private static Batch history(HistoryRow... rows) {
        return new Batch(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), List.of(rows));
    }

    @Test
    void conditionsTagsAndHistoryRoundTripThroughReopen() throws Exception {
        Path path = dir.resolve("worldcore");
        try (H2Storage storage = new H2Storage(path)) {
            storage.write(new Batch(Map.of(), Map.of(), Map.of(), Map.of(zoneId, Optional.of(zoneRow)),
                    Map.of(forestTag, true), List.of(raid)));
        }
        try (H2Storage storage = new H2Storage(path)) {
            Snapshot snapshot = storage.loadAll();
            assertEquals(List.of(zoneRow), snapshot.conditions());
            assertEquals(List.of(forestTag), snapshot.tags());
            assertEquals(List.of(raid), storage.history(List.of(world), 10));
        }
    }

    @Test
    void deletedConditionAndRemovedTagAreGoneAfterReopen() throws Exception {
        Path path = dir.resolve("worldcore");
        try (H2Storage storage = new H2Storage(path)) {
            storage.write(new Batch(Map.of(), Map.of(), Map.of(), Map.of(zoneId, Optional.of(zoneRow)),
                    Map.of(forestTag, true), List.of()));
            storage.write(new Batch(Map.of(), Map.of(), Map.of(), Map.of(zoneId, Optional.empty()),
                    Map.of(forestTag, false), List.of()));
        }
        try (H2Storage storage = new H2Storage(path)) {
            Snapshot snapshot = storage.loadAll();
            assertTrue(snapshot.conditions().isEmpty());
            assertTrue(snapshot.tags().isEmpty());
        }
    }

    @Test
    void aRepeatedHistoryKeyInOneBatchKeepsTheFirstRow() throws Exception {
        HistoryRow repeat = new HistoryRow(world, "alpha:raid", 7_000L, "second", "alpha:k1");
        try (H2Storage storage = new H2Storage(dir.resolve("worldcore"))) {
            storage.write(history(raid, repeat));
            assertEquals(List.of(raid), storage.history(List.of(world), 10));
        }
    }

    @Test
    void aRepeatedHistoryKeyInALaterBatchIsSkippedWithoutFailingTheBatch() throws Exception {
        HistoryRow again = new HistoryRow(world, "alpha:raid", 9_000L, "changed", "alpha:k1");
        HistoryRow other = new HistoryRow(world, "alpha:raid", 9_500L, "other", "alpha:k2");
        try (H2Storage storage = new H2Storage(dir.resolve("worldcore"))) {
            storage.write(history(raid));
            storage.write(new Batch(Map.of(world, worldRow), Map.of(), Map.of(), Map.of(), Map.of(),
                    List.of(again, other)));
            assertEquals(List.of(other, raid), storage.history(List.of(world), 10));
            assertEquals(List.of(worldRow), storage.loadAll().worlds());
        }
    }

    @Test
    void historyWithEqualTimesIsNewestRecordedFirst() throws Exception {
        try (H2Storage storage = new H2Storage(dir.resolve("worldcore"))) {
            storage.write(history(
                    new HistoryRow(world, "alpha:raid", 7_000L, "one", "k1"),
                    new HistoryRow(world, "alpha:raid", 7_000L, "two", "k2"),
                    new HistoryRow(world, "alpha:raid", 7_000L, "three", "k3")));
            List<String> details = storage.history(List.of(world), 10).stream()
                    .map(HistoryRow::detail).toList();
            assertEquals(List.of("three", "two", "one"), details);
        }
    }

    @Test
    void historyReadFiltersByTargetsAndLimit() throws Exception {
        HistoryRow onRegion = new HistoryRow(regionA, "alpha:raid", 8_000L, "region", "alpha:k4");
        try (H2Storage storage = new H2Storage(dir.resolve("worldcore"))) {
            storage.write(history(raid, onRegion));
            assertEquals(List.of(onRegion), storage.history(List.of(regionA), 10));
            assertEquals(List.of(onRegion), storage.history(List.of(regionA, UUID.randomUUID()), 1));
            assertEquals(List.of(onRegion, raid), storage.history(List.of(world, regionA), 10));
            assertTrue(storage.history(List.of(), 10).isEmpty());
        }
    }


    @Test
    void writesRowsThatSurviveReopenIncludingNullCellsQuotesAndNonAscii() throws Exception {
        Path path = dir.resolve("nested").resolve("worldcore");
        try (H2Storage storage = new H2Storage(path)) {
            storage.write(batch(
                    Map.of(world, worldRow),
                    Map.of(regionA, withCell, regionB, withoutCell),
                    Map.of(stringId, Optional.of(stringRow), doubleId, Optional.of(doubleRow))));
        }
        try (H2Storage storage = new H2Storage(path)) {
            Snapshot snapshot = storage.loadAll();
            assertEquals(1, snapshot.worlds().size());
            assertEquals(worldRow, snapshot.worlds().get(0));
            assertEquals(Set.of(withCell, withoutCell), new HashSet<>(snapshot.regions()));
            assertEquals(Set.of(stringRow, doubleRow), new HashSet<>(snapshot.properties()));
        }
    }

    @Test
    void overlayRowsRoundTripAndADeletedRegionStaysDeletedAfterReopen() throws Exception {
        Path path = dir.resolve("worldcore");
        try (H2Storage storage = new H2Storage(path)) {
            storage.write(new Batch(Map.of(world, worldRow), Map.of(regionB, Optional.of(withoutCell)), Map.of(),
                    Map.of(), Map.of(), List.of()));
        }
        try (H2Storage storage = new H2Storage(path)) {
            Snapshot snapshot = storage.loadAll();
            assertEquals(List.of(withoutCell), snapshot.regions());
            assertEquals(new Box(-20, -64, 5, 30, 319, 40), snapshot.regions().get(0).box());
            assertEquals(3, snapshot.regions().get(0).priority());
            assertEquals(null, snapshot.regions().get(0).cellX());
            storage.write(new Batch(Map.of(), Map.of(regionB, Optional.empty()), Map.of(), Map.of(), Map.of(),
                    List.of()));
        }
        try (H2Storage storage = new H2Storage(path)) {
            assertTrue(storage.loadAll().regions().isEmpty());
        }
    }

    @Test
    void aRowWithNeitherCellsNorABoxFailsToLoadAndNamesTheRow() throws Exception {
        Path path = dir.resolve("worldcore");
        UUID broken = UUID.randomUUID();
        try (H2Storage storage = new H2Storage(path)) {
            storage.loadAll();
        }
        insertRegion(path, broken, null, null, null, null, null, null, null, null, null);
        try (H2Storage storage = new H2Storage(path)) {
            StorageException refused = assertThrows(StorageException.class, storage::loadAll);
            assertTrue(refused.getMessage().contains(broken.toString()), refused.getMessage());
        }
    }

    @Test
    void aRowWithAnIncompleteBoxFailsToLoadAndNamesTheRow() throws Exception {
        Path path = dir.resolve("worldcore");
        UUID broken = UUID.randomUUID();
        try (H2Storage storage = new H2Storage(path)) {
            storage.loadAll();
        }
        insertRegion(path, broken, null, null, 0, null, null, null, null, null, null);
        try (H2Storage storage = new H2Storage(path)) {
            StorageException refused = assertThrows(StorageException.class, storage::loadAll);
            assertTrue(refused.getMessage().contains(broken.toString()), refused.getMessage());
        }
    }


    /** Inserts one region row with raw SQL, so a test can store a row that the plugin would never write. */
    private void insertRegion(Path path, UUID id, Integer cellX, Integer cellZ, Integer minX, Integer minY,
                              Integer minZ, Integer maxX, Integer maxY, Integer maxZ, Integer priority)
            throws Exception {
        try (Connection raw = new org.h2.Driver().connect(url(path), new Properties());
             PreparedStatement ps = raw.prepareStatement("INSERT INTO region (id, world, cell_x, cell_z, name, type, "
                     + "owner, created_at, merged_into, min_x, min_y, min_z, max_x, max_y, max_z, priority) "
                     + "VALUES (?, ?, ?, ?, 'Broken', 'worldcore:forest', 'worldcore', 1, NULL, ?, ?, ?, ?, ?, ?, ?)")) {
            ps.setObject(1, id);
            ps.setObject(2, world);
            ps.setObject(3, cellX, Types.INTEGER);
            ps.setObject(4, cellZ, Types.INTEGER);
            ps.setObject(5, minX, Types.INTEGER);
            ps.setObject(6, minY, Types.INTEGER);
            ps.setObject(7, minZ, Types.INTEGER);
            ps.setObject(8, maxX, Types.INTEGER);
            ps.setObject(9, maxY, Types.INTEGER);
            ps.setObject(10, maxZ, Types.INTEGER);
            ps.setInt(11, priority == null ? 0 : priority);
            ps.executeUpdate();
        }
    }

    @Test
    void deleteRemovesPropertyAndUpsertReplacesRow() throws Exception {
        Path path = dir.resolve("worldcore");
        try (H2Storage storage = new H2Storage(path)) {
            storage.write(batch(Map.of(world, worldRow), Map.of(),
                    Map.of(stringId, Optional.of(stringRow), doubleId, Optional.of(doubleRow))));
            WorldRow renamed = new WorldRow(world, "renamed", 7L, 256, false);
            storage.write(batch(Map.of(world, renamed), Map.of(),
                    Map.of(stringId, Optional.empty())));
        }
        try (H2Storage storage = new H2Storage(path)) {
            Snapshot snapshot = storage.loadAll();
            assertEquals(new WorldRow(world, "renamed", 7L, 256, false), snapshot.worlds().get(0));
            assertEquals(1, snapshot.properties().size());
            assertEquals(doubleRow, snapshot.properties().get(0));
        }
    }

    @Test
    void duplicateCellRollsBackWholeBatch() throws Exception {
        Path path = dir.resolve("worldcore");
        RegionRow sameCell = new RegionRow(UUID.randomUUID(), world, 0, -3,
                "Clash", "worldcore:desert", "owner", 5_000L, null);
        RegionRow otherCell = new RegionRow(UUID.randomUUID(), world, 9, 9,
                "Fine", "worldcore:desert", "owner", 6_000L, null);
        try (H2Storage storage = new H2Storage(path)) {
            storage.write(batch(Map.of(world, worldRow), Map.of(regionA, withCell), Map.of()));
            assertThrows(StorageException.class, () -> storage.write(batch(
                    Map.of(UUID.randomUUID(), new WorldRow(UUID.randomUUID(), "extra", 1L, 512, true)),
                    Map.of(sameCell.id(), sameCell, otherCell.id(), otherCell),
                    Map.of(stringId, Optional.of(stringRow)))));
            // The connection must still be usable, with auto-commit restored.
            storage.write(batch(Map.of(), Map.of(), Map.of(doubleId, Optional.of(doubleRow))));
        }
        try (H2Storage storage = new H2Storage(path)) {
            Snapshot snapshot = storage.loadAll();
            assertEquals(1, snapshot.worlds().size());
            assertEquals(List.of(withCell), snapshot.regions());
            assertEquals(List.of(doubleRow), snapshot.properties());
        }
    }

    @Test
    void refusesADatabaseWithOtherTables() throws Exception {
        Path path = dir.resolve("future");
        try (H2Storage storage = new H2Storage(path)) {
            assertTrue(storage.loadAll().worlds().isEmpty());
        }
        try (Connection raw = new org.h2.Driver().connect(url(path), new Properties());
             Statement st = raw.createStatement()) {
            st.execute("UPDATE database_layout SET statements = 'other'");
        }
        StorageException refused = assertThrows(StorageException.class, () -> new H2Storage(path));
        assertTrue(refused.getMessage().contains("another version"), refused.getMessage());
        // The refused open must not leave the file locked.
        try (Connection raw = new org.h2.Driver().connect(url(path), new Properties())) {
            assertFalse(raw.isClosed());
        }
    }

    @Test
    void aBackupHoldsEveryChangePutBeforeItAndCanBeRestored() throws Exception {
        java.util.UUID id = java.util.UUID.randomUUID();
        WorldRow world = new WorldRow(id, "world", 7L, 512, true);
        WriteBehind writer = new WriteBehind(new H2Storage(dir.resolve("live").resolve("worldcore")),
                java.util.logging.Logger.getLogger("test"), System::currentTimeMillis);
        Path backup = dir.resolve("copy.zip");
        PlayerRow alex = new PlayerRow(java.util.UUID.randomUUID(), "Alex", 5L);
        try {
            writer.put(world);
            writer.put(alex);
            writer.backUpTo(backup).get(10, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            writer.close(java.time.Duration.ofSeconds(5));
        }
        Path restored = Files.createDirectory(dir.resolve("restored"));
        try (var zip = new java.util.zip.ZipInputStream(Files.newInputStream(backup))) {
            assertEquals("worldcore.mv.db", zip.getNextEntry().getName());
            Files.copy(zip, restored.resolve("worldcore.mv.db"));
        }
        try (H2Storage storage = new H2Storage(restored.resolve("worldcore"))) {
            assertEquals(List.of(world), storage.loadAll().worlds());
            assertEquals(List.of(alex), storage.loadAll().players());
        }
    }

    @Test
    void aBackupThatCannotBeWrittenFailsAndTheDatabaseStillWorks() throws Exception {
        Path blocked = Files.writeString(dir.resolve("file"), "not a folder").resolve("copy.zip");
        try (H2Storage storage = new H2Storage(dir.resolve("worldcore"))) {
            assertThrows(StorageException.class, () -> storage.backUpTo(blocked));
            assertTrue(storage.loadAll().worlds().isEmpty());
        }
    }

    @Test
    void deleteHistoryRemovesOnlyTheExactNamespace() throws Exception {
        Path path = dir.resolve("worldcore");
        HistoryRow plain = new HistoryRow(world, "ab:one", 1_000L, "keep", "ab:k1");
        HistoryRow wildcardLookalike = new HistoryRow(world, "a_:one", 2_000L, "keep", "a_:k1");
        HistoryRow prefixOnly = new HistoryRow(world, "a:one", 3_000L, "gone", "a:k1");
        HistoryRow second = new HistoryRow(world, "a:two", 4_000L, "gone", "a:k2");
        HistoryRow noColon = new HistoryRow(world, "abc", 5_000L, "keep", "abc:k1");
        try (H2Storage storage = new H2Storage(path)) {
            storage.write(history(plain, wildcardLookalike, prefixOnly, second, noColon));
            assertEquals(2, storage.deleteHistory("a"));
            assertEquals(0, storage.deleteHistory("a"));
            assertEquals(1, storage.deleteHistory("a_"));
            assertEquals(List.of(noColon, plain), storage.history(List.of(world), 10));
        }
    }

    @Test
    void deleteHistoryCountsRowsOfAnUnderscoreNamespaceOnly() throws Exception {
        Path path = dir.resolve("worldcore");
        HistoryRow underscore = new HistoryRow(world, "a_b:one", 1_000L, "gone", "a_b:k1");
        HistoryRow plain = new HistoryRow(world, "aXb:one", 2_000L, "keep", "aXb:k1");
        try (H2Storage storage = new H2Storage(path)) {
            storage.write(history(underscore, plain));
            assertEquals(0, storage.deleteHistory("a%"));
            assertEquals(1, storage.deleteHistory("a_b"));
            assertEquals(List.of(plain), storage.history(List.of(world), 10));
        }
    }

    @Test
    void historyNamespacesAreReadAfterARestartAndDropAfterAPurge() throws Exception {
        Path path = dir.resolve("worldcore");
        try (H2Storage storage = new H2Storage(path)) {
            storage.write(history(new HistoryRow(world, "alpha:raid", 1_000L, "x", "alpha:k1"),
                    new HistoryRow(world, "beta_c:zone", 2_000L, "y", "beta_c:k1"),
                    new HistoryRow(world, "worldcore:region_created", 3_000L, "z", "worldcore:k1")));
        }
        try (H2Storage storage = new H2Storage(path)) {
            assertEquals(Set.of("alpha", "beta_c", "worldcore"), storage.loadAll().historyNamespaces());
            assertEquals(1, storage.deleteHistory("alpha"));
        }
        try (H2Storage storage = new H2Storage(path)) {
            assertEquals(Set.of("beta_c", "worldcore"), storage.loadAll().historyNamespaces());
        }
    }
}
