package dev.example.worldcore.api;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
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
    void aNewFileGetsItsFolderAndTablesAndKeepsItsRows() throws SQLException {
        try (Database database = Database.open(file, TABLES)) {
            database.inTransaction(add("apple"));
        }
        try (Database database = Database.open(file, TABLES)) {
            assertEquals(1, fruits(database));
        }
    }

    @Test
    void workThatFailsStoresNothingAndTheNextWorkIsStored() throws SQLException {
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
    void savedWorkSurvivesACrashAndTheDatabaseOpensAgain() throws SQLException {
        try (Database database = Database.open(file, TABLES)) {
            database.inTransaction(add("apple"));
            raw("SHUTDOWN IMMEDIATELY"); // closes the file without writing anything more
            database.inTransaction(add("pear"));
            assertEquals(2, fruits(database));
        }
    }

    @Test
    void aFileWithOtherTablesIsRefusedAndLeftAlone() throws SQLException {
        try (Database database = Database.open(file, TABLES)) {
            database.inTransaction(add("apple"));
        }
        SQLException refused = assertThrows(SQLException.class, () -> Database.open(file, TABLES.subList(0, 1)));
        assertTrue(refused.getMessage().contains("another version of this plugin"), refused.getMessage());
        try (Database database = Database.open(file, TABLES)) {
            assertEquals(1, fruits(database));
        }
    }

    @Test
    void aFileFromBeforeLayoutsWereStoredIsRefusedAndLeftAlone() throws SQLException {
        try (Database database = Database.open(file, List.of())) {
            assertTrue(database.connection().isValid(0));
        }
        raw("DROP TABLE database_layout", "CREATE TABLE fruit (name VARCHAR(16))", "INSERT INTO fruit VALUES ('fig')");
        assertThrows(SQLException.class, () -> Database.open(file, TABLES));
        assertDoesNotThrow(() -> raw("DELETE FROM fruit WHERE name = 'fig'", "DROP TABLE fruit"));
    }

    @Test
    void anInterruptedFirstStartContinues() throws SQLException {
        Database.open(file, TABLES).close();
        raw("DROP TABLE nut");
        try (Database database = Database.open(file, TABLES)) {
            assertEquals(0, fruits(database));
            assertDoesNotThrow(() -> database.connection().createStatement().execute("DELETE FROM nut"));
        }
    }

    @Test
    void aClosedDatabaseStaysClosed() throws SQLException {
        Database database = Database.open(file, TABLES);
        database.close();
        database.close();
        assertThrows(SQLException.class, database::connection);
        assertThrows(SQLException.class, () -> database.inTransaction(add("apple")));
    }
}
