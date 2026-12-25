package dev.example.worldcore.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.RecordComponent;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PendingChangesTest {

    private final UUID id = UUID.randomUUID();

    /** A kind of change added to {@link Batch} fails here until it is added to the test, and so to putBack. */
    @Test
    void everyKindOfChangeSurvivesAFailedSave() throws ReflectiveOperationException {
        PropertyId property = new PropertyId(id, "tides", "height");
        ConditionId condition = new ConditionId(id, "tides", "flooded");
        Batch failed = new Batch(
                Map.of(id, new WorldRow(id, "world", 1L, 512, true)),
                Map.of(id, Optional.empty()),
                Map.of(property, Optional.of(new PropertyRow(property, "STRING", "high", 1L))),
                Map.of(condition, Optional.of(new ConditionRow(condition, "yes", 1L))),
                Map.of(new TagRow(id, "tides:coast"), true),
                List.of(history("first")),
                List.of(new IgnoredVillageRow(id, 1, 2)),
                List.of(new PlayerRow(id, "Alex", 1L)),
                Map.of(new PlacedBlockRow(id, 1, 2, 3), true));
        for (RecordComponent kind : Batch.class.getRecordComponents()) {
            Object changes = kind.getAccessor().invoke(failed);
            assertFalse(changes instanceof Map<?, ?> map ? map.isEmpty() : ((Collection<?>) changes).isEmpty(),
                    kind.getName());
        }

        PendingChanges pending = new PendingChanges();
        pending.putBack(failed);

        assertEquals(failed, pending.toBatch());
        assertEquals(failed.size(), pending.size());
        assertEquals(failed.size(), pending.describe().size());
    }

    @Test
    void newerChangesWinAndOlderHistoryComesFirst() {
        PendingChanges older = new PendingChanges();
        older.players.put(id, new PlayerRow(id, "Old", 1L));
        older.history.add(history("first"));
        PendingChanges pending = new PendingChanges();
        pending.players.put(id, new PlayerRow(id, "New", 2L));
        pending.history.add(history("second"));
        pending.history.add(history("first"));

        pending.putBack(older.toBatch());

        assertEquals("New", pending.players.get(id).name());
        assertEquals(List.of(history("first"), history("second")), pending.history);
    }

    private HistoryRow history(String key) {
        return new HistoryRow(id, "tides:flood", 1L, "", key);
    }
}
