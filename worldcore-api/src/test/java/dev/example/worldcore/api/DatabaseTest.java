package dev.example.worldcore.api;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseTest {

    private static final List<String> TABLES = List.of(
            "CREATE TABLE IF NOT EXISTS fruit (name VARCHAR(16) PRIMARY KEY)",
            "CREATE TABLE IF NOT EXISTS nut (name VARCHAR(16) PRIMARY KEY)");

    @TempDir
    Path dir;
    private Path file;

    @BeforeEach
    void setUp() {
        file = dir.resolve("new folder").resolve("data");
    }

    private static Database.Work add(String fruit) {
        return connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("INSERT INTO fruit VALUES ('" + fruit + "')");
            }
        };
    }

    private static int fruits(Database database) throws SQLException {
        try (Statement statement = database.connection().createStatement();
             ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM fruit")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    /** Runs statements on the file the way another program would. */
    private void raw(String... statements) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:h2:file:" + file.toAbsolutePath());
             Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }

    @Test
    void valuesAreStoredAndReadBackInOrder() throws Exception {
        try (Database database = Database.open(file, List.of("CREATE TABLE IF NOT EXISTS visit (id INT PRIMARY KEY, "
                + "place VARCHAR(20), data VARBINARY(10))"))) {
            database.batch("INSERT INTO visit VALUES (?, ?, ?)", List.of(1, 2, 3),
                    id -> new Object[] {id, id == 2 ? null : "place " + id, new byte[] {id.byteValue()}});
            database.batch("not even SQL", List.of(), item -> new Object[0]);
            assertEquals(1, database.update("DELETE FROM visit WHERE id = ?", 3));

            List<String> found = new ArrayList<>();
            database.query("SELECT id, place, data FROM visit WHERE id < ? ORDER BY id",
                    row -> found.add(row.getInt(1) + " " + row.getString(2) + " " + row.getBytes(3)[0]), 3);
            assertEquals(List.of("1 place 1 1", "2 null 2"), found);
        }
    }

    /** The README tells administrators to restore backups to this place. */
    @Test
    void aPluginsDatabaseHasAFixedPlace() {
        Plugin plugin = (Plugin) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Plugin.class},
                (proxy, method, args) -> method.getName().equals("getName") ? "MyPlugin" : dir.toFile());
        assertEquals(dir.resolve("data").resolve("myplugin"), Database.fileFor(plugin));
    }

    @Test
    void aNewFileGetsItsFolderAndTablesAndKeepsItsRows() throws Exception {
        try (Database database = Database.open(file, TABLES)) {
            database.inTransaction(add("apple"));
        }
        try (Database database = Database.open(file, TABLES)) {
            assertEquals(1, fruits(database));
        }
    }

    @Test
    void workThatFailsStoresNothingAndTheNextWorkIsStored() throws Exception {
        try (Database database = Database.open(file, TABLES)) {
            assertThrows(SQLException.class, () -> database.inTransaction(connection -> {
                add("apple").run(connection);
                add("apple").run(connection);
            }));
            assertThrows(IllegalStateException.class, () -> database.inTransaction(connection -> {
                add("pear").run(connection);
                throw new IllegalStateException("not SQL");
            }));
            assertEquals(0, fruits(database));
            assertTrue(database.connection().getAutoCommit());
            database.inTransaction(add("plum"));
            assertEquals(1, fruits(database));
        }
    }

    @Test
    void savedWorkSurvivesACrashAndTheDatabaseOpensAgain() throws Exception {
        try (Database database = Database.open(file, TABLES)) {
            database.inTransaction(add("apple"));
            raw("SHUTDOWN IMMEDIATELY"); // closes the file without writing anything more
            database.inTransaction(add("pear"));
            assertEquals(2, fruits(database));
        }
    }

    @Test
    void aFileWithOtherTablesIsRefusedAndLeftAlone() throws Exception {
        try (Database database = Database.open(file, TABLES)) {
            database.inTransaction(add("apple"));
        }
        StorageException refused = assertThrows(StorageException.class, () -> Database.open(file, TABLES.subList(0, 1)));
        assertTrue(refused.getMessage().contains("another version of this plugin"), refused.getMessage());
        try (Database database = Database.open(file, TABLES)) {
            assertEquals(1, fruits(database));
        }
    }

    @Test
    void aFileFromBeforeLayoutsWereStoredIsRefusedAndLeftAlone() throws Exception {
        try (Database database = Database.open(file, List.of())) {
            assertTrue(database.connection().isValid(0));
        }
        raw("DROP TABLE database_layout", "CREATE TABLE fruit (name VARCHAR(16))", "INSERT INTO fruit VALUES ('fig')");
        assertThrows(StorageException.class, () -> Database.open(file, TABLES));
        assertDoesNotThrow(() -> raw("DELETE FROM fruit WHERE name = 'fig'", "DROP TABLE fruit"));
    }

    @Test
    void anInterruptedFirstStartContinues() throws Exception {
        Database.open(file, TABLES).close();
        raw("DROP TABLE nut");
        try (Database database = Database.open(file, TABLES)) {
            assertEquals(0, fruits(database));
            assertDoesNotThrow(() -> database.connection().createStatement().execute("DELETE FROM nut"));
        }
    }

    @Test
    void aClosedDatabaseStaysClosed() throws Exception {
        Database database = Database.open(file, TABLES);
        database.close();
        database.close();
        assertThrows(SQLException.class, database::connection);
        assertThrows(SQLException.class, () -> database.inTransaction(add("apple")));
    }

    private static final List<String> ADD_COLOUR = List.of(
            "ALTER TABLE fruit ADD COLUMN colour VARCHAR(16) DEFAULT 'green' NOT NULL",
            "UPDATE fruit SET colour = 'red' WHERE name = 'apple'");
    private static final List<String> DROP_NUT = List.of("DROP TABLE nut");

    /** The names of the files in the folder of the database, without the database itself. */
    private List<String> otherFiles() throws IOException {
        try (Stream<Path> files = Files.list(file.getParent())) {
            return files.map(path -> path.getFileName().toString()).filter(name -> !name.equals("data.mv.db"))
                    .sorted().toList();
        }
    }

    private static String colour(Database database, String fruit) throws SQLException {
        try (Statement statement = database.connection().createStatement();
             ResultSet rows = statement.executeQuery("SELECT colour FROM fruit WHERE name = '" + fruit + "'")) {
            rows.next();
            return rows.getString(1);
        }
    }

    private void createWithAppleAndPear() throws Exception {
        try (Database database = Database.open(file, TABLES)) {
            database.inTransaction(add("apple"));
            database.inTransaction(add("pear"));
        }
    }

    @Test
    void anOldFileIsUpgradedOnceAndACopyOfItIsKept() throws Exception {
        createWithAppleAndPear();
        for (int start = 0; start < 2; start++) {
            try (Database database = Database.open(file, TABLES, List.of(ADD_COLOUR))) {
                assertEquals("red", colour(database, "apple"));
                assertEquals("green", colour(database, "pear"));
            }
        }
        List<String> kept = otherFiles();
        assertEquals(1, kept.size(), kept.toString());
        assertTrue(kept.getFirst().startsWith("data-before-upgrade-"), kept.toString());
        Path old = file.resolveSibling(kept.getFirst().replace(".mv.db", ""));
        try (Database database = Database.open(old, TABLES)) {
            assertEquals(2, fruits(database));
        }
    }

    @Test
    void onlyTheMissingUpgradesRunAndADroppedTableStaysAway() throws Exception {
        createWithAppleAndPear();
        Database.open(file, TABLES, List.of(ADD_COLOUR)).close();
        for (int start = 0; start < 2; start++) {
            try (Database database = Database.open(file, TABLES, List.of(ADD_COLOUR, DROP_NUT))) {
                assertEquals("red", colour(database, "apple"));
                assertThrows(SQLException.class,
                        () -> database.connection().createStatement().execute("DELETE FROM nut"));
            }
        }
    }

    @Test
    void aNewFileGetsEveryUpgradeAndNoCopy() throws Exception {
        try (Database database = Database.open(file, TABLES, List.of(ADD_COLOUR, DROP_NUT))) {
            database.inTransaction(connection -> connection.createStatement()
                    .execute("INSERT INTO fruit VALUES ('plum', 'blue')"));
            assertEquals("blue", colour(database, "plum"));
        }
        assertEquals(List.of(), otherFiles());
    }

    @Test
    void aFailedUpgradeLeavesTheFileAsItWas() throws Exception {
        createWithAppleAndPear();
        List<List<String>> broken = List.of(ADD_COLOUR, List.of("DROP TABLE nut", "DROP TABLE no_such_table"));
        StorageException failed = assertThrows(StorageException.class, () -> Database.open(file, TABLES, broken));
        assertTrue(failed.getMessage().contains("Could not upgrade"), failed.getMessage());
        assertEquals(List.of(), otherFiles());
        try (Database database = Database.open(file, TABLES)) { // the old version still works
            assertEquals(2, fruits(database));
            database.connection().createStatement().execute("DELETE FROM nut");
        }
        Database.open(file, TABLES, List.of(ADD_COLOUR)).close(); // and a corrected upgrade can follow
    }

    @Test
    void anInterruptedUpgradeStartsAgain() throws Exception {
        createWithAppleAndPear();
        Files.writeString(file.resolveSibling("data-upgrading.mv.db"), "half a copy");
        try (Database database = Database.open(file, TABLES, List.of(ADD_COLOUR))) {
            assertEquals("red", colour(database, "apple"));
        }
        assertEquals(1, otherFiles().size(), otherFiles().toString());
    }

    @Test
    void aFileFromANewerVersionOrWithAChangedUpgradeIsRefused() throws Exception {
        Database.open(file, TABLES, List.of(ADD_COLOUR)).close();
        assertThrows(StorageException.class, () -> Database.open(file, TABLES));
        assertThrows(StorageException.class, () -> Database.open(file, TABLES, List.of(DROP_NUT)));
        try (Database database = Database.open(file, TABLES, List.of(ADD_COLOUR))) {
            assertEquals(0, fruits(database));
        }
    }
}
