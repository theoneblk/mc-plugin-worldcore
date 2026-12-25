package dev.example.worldcore.service;

import dev.example.worldcore.api.Key;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Logger;

/**
 * How long each history type is kept, from the {@code history-retention-days} config. A type that is not listed
 * is kept forever. A type with 0 days is not stored at all.
 */
public final class HistoryRetention {

    /** Keeps every type forever. */
    public static final HistoryRetention KEEP_ALL = new HistoryRetention(Map.of());

    /** The milliseconds in a day. */
    public static final long DAY_MILLIS = 86_400_000L;

    private final Map<String, Integer> days;

    /**
     * Creates the retention settings.
     *
     * @param days the days each listed type is kept, by exact type, from 0 up
     */
    public HistoryRetention(Map<String, Integer> days) {
        this.days = Map.copyOf(Objects.requireNonNull(days, "days"));
    }

    /**
     * Reads the settings from the config section. A type that is malformed, or a value that is not a whole number
     * of 0 or more, is ignored with a warning.
     *
     * @param values the section's entries, by type
     * @param logger receives one warning for each ignored entry
     * @return the settings
     */
    public static HistoryRetention fromValues(Map<String, Object> values, Logger logger) {
        Map<String, Integer> days = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            String type = entry.getKey();
            try {
                Key.parse(type);
            } catch (IllegalArgumentException e) {
                logger.warning("history-retention-days ignores " + type + ": the type is not namespace:name.");
                continue;
            }
            Object value = entry.getValue();
            if (!(value instanceof Number number) || number.doubleValue() != Math.rint(number.doubleValue())
                    || number.doubleValue() < 0 || number.doubleValue() > Integer.MAX_VALUE) {
                logger.warning("history-retention-days ignores " + type + ": the days must be a whole number, 0 or"
                        + " more.");
                continue;
            }
            days.put(type, number.intValue());
        }
        return new HistoryRetention(days);
    }

    /**
     * Tells whether a history row of this type is stored at all.
     *
     * @param type the type, such as {@code ecosystem:resource_depleted}
     * @return false only for a listed type with 0 days
     */
    public boolean keeps(String type) {
        Integer listed = days.get(type);
        return listed == null || listed > 0;
    }

    /**
     * Returns the time before which a listed type's rows are deleted.
     *
     * @param type a listed type
     * @param now the current time in epoch milliseconds
     * @return the cutoff: rows strictly older than it are deleted; with 0 days every row up to now is
     */
    public long cutoff(String type, long now) {
        int listed = days.get(type);
        return listed == 0 ? now + 1 : now - listed * DAY_MILLIS;
    }

    /**
     * Returns the listed types and their days.
     *
     * @return an unmodifiable copy, by type
     */
    public Map<String, Integer> days() {
        return days;
    }
}
