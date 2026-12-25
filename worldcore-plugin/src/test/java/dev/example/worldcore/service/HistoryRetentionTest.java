package dev.example.worldcore.service;

import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.HistoryRow;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testsupport.TestServices;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** History retention: which types are kept, the boundary of a cut-off, and the pruning on the writer thread. */
class HistoryRetentionTest {

    private static final long DAY = HistoryRetention.DAY_MILLIS;
    private static final long NOW = 1_000L * DAY;
    private static final Logger LOG = Logger.getLogger(HistoryRetentionTest.class.getName());

    @TempDir
    Path dir;

    @Test
    void invalidEntriesAreIgnoredWithOneWarningEach() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("alpha:raid", 10);
        values.put("alpha:off", 0);
        values.put("not-a-type", 5);
        values.put("beta:negative", -1);
        values.put("beta:text", "soon");
        values.put("beta:half", 1.5);
        Logger logger = Logger.getLogger("retention-test-" + UUID.randomUUID());
        CapturingHandler warnings = new CapturingHandler();
        logger.addHandler(warnings);
        logger.setUseParentHandlers(false);

        HistoryRetention settings = HistoryRetention.fromValues(values, logger);

        assertEquals(Map.of("alpha:raid", 10, "alpha:off", 0), settings.days());
        assertEquals(4, warnings.count());
    }

    @Test
    void anUnlistedTypeIsKeptAndZeroIsNotStored() {
        HistoryRetention settings = new HistoryRetention(Map.of("alpha:raid", 10, "alpha:off", 0));
        assertTrue(settings.keeps("gamma:anything"));
        assertTrue(settings.keeps("alpha:raid"));
        assertFalse(settings.keeps("alpha:off"));
    }

    @Test
    void pruningDeletesOnlyListedTypesOlderThanTheirDaysAndKeepsTheBoundary() throws Exception {
        UUID target = UUID.randomUUID();
        H2Storage storage = new H2Storage(dir.resolve("worldcore"));
        WriteBehind writer = new WriteBehind(storage, LOG, () -> NOW);
        WorldCoreService service = TestServices.service(storage.loadAll(), writer);
        service.setRetention(new HistoryRetention(Map.of("alpha:raid", 10, "alpha:off", 0)));

        writer.put(new HistoryRow(target, "alpha:raid", NOW - 10 * DAY - 1, "older than the cut", "k1"));
        writer.put(new HistoryRow(target, "alpha:raid", NOW - 10 * DAY, "exactly the cut", "k2"));
        writer.put(new HistoryRow(target, "alpha:raid", NOW - DAY, "recent", "k3"));
        writer.put(new HistoryRow(target, "alpha:off", NOW - DAY, "zero days", "k4"));
        writer.put(new HistoryRow(target, "alpha:off", NOW, "zero days, now", "k5"));
        writer.put(new HistoryRow(target, "gamma:keep", 1L, "unlisted and very old", "k6"));

        service.pruneHistory(NOW).get(10, TimeUnit.SECONDS);
        List<String> details = details(storage, target);

        assertEquals(List.of("recent", "exactly the cut", "unlisted and very old"), details);
        storage.close();
    }

    @Test
    void anotherPruneLaterDeletesWhatHasAgedOut() throws Exception {
        UUID target = UUID.randomUUID();
        H2Storage storage = new H2Storage(dir.resolve("worldcore"));
        WriteBehind writer = new WriteBehind(storage, LOG, () -> NOW);
        WorldCoreService service = TestServices.service(storage.loadAll(), writer);
        service.setRetention(new HistoryRetention(Map.of("alpha:raid", 10)));
        writer.put(new HistoryRow(target, "alpha:raid", NOW - 5 * DAY, "five days old", "k1"));
        service.pruneHistory(NOW).get(10, TimeUnit.SECONDS);
        assertEquals(List.of("five days old"), details(storage, target));

        service.pruneHistory(NOW + 6 * DAY).get(10, TimeUnit.SECONDS);
        assertEquals(List.of(), details(storage, target));
        storage.close();
    }

    @Test
    void theDatabaseNeverDeletesAnUnlistedType() throws Exception {
        UUID target = UUID.randomUUID();
        H2Storage storage = new H2Storage(dir.resolve("worldcore"));
        WriteBehind writer = new WriteBehind(storage, LOG, () -> NOW);
        writer.put(new HistoryRow(target, "delta:old", 1L, "ancient", "k1"));
        writer.flush().get(10, TimeUnit.SECONDS);
        WorldCoreService service = TestServices.service(storage.loadAll(), writer);
        service.setRetention(new HistoryRetention(Map.of()));
        service.pruneHistory(NOW).get(10, TimeUnit.SECONDS);
        assertEquals(List.of("ancient"), details(storage, target));
        storage.close();
    }

    /** Reads the history of a target, newest first. */
    private static List<String> details(H2Storage storage, UUID target) throws Exception {
        List<String> details = new ArrayList<>();
        for (HistoryRow row : storage.history(List.of(target), 50)) {
            details.add(row.detail());
        }
        return details;
    }

    /** Records every warning the logger sends. */
    private static final class CapturingHandler extends Handler {
        private int warnings;

        @Override
        public void publish(LogRecord record) {
            if (record.getLevel().equals(Level.WARNING)) {
                warnings++;
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        int count() {
            return warnings;
        }
    }
}
