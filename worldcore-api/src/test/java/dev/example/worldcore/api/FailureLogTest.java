package dev.example.worldcore.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;

class FailureLogTest {

    @Test
    void eachKindOfFailureIsLoggedOnce() {
        List<String> lines = new ArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord entry) {
                lines.add(entry.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        FailureLog failures = new FailureLog(logger);
        for (int i = 0; i < 3; i++) {
            failures.run("show a message", () -> {
                throw new IllegalStateException("broken");
            });
        }
        assertEquals("unknown", failures.get("read a region", () -> {
            throw new IllegalStateException("broken");
        }, "unknown"));
        assertEquals("Ashen Downs", failures.get("read a region", () -> "Ashen Downs", "unknown"));
        failures.run("save", () -> lines.add("ran"));
        assertEquals(List.of("WorldCore could not show a message. Further failures of this kind are not logged.",
                "WorldCore could not read a region. Further failures of this kind are not logged.", "ran"), lines);
    }
}
