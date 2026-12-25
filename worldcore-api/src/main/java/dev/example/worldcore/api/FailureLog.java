package dev.example.worldcore.api;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Logs each kind of failure once, so that one that repeats every tick does not flood the console. For
 * calls to WorldCore that must not stop a plugin's own work.
 */
public final class FailureLog {

    private final Logger logger;
    private final Set<String> logged = ConcurrentHashMap.newKeySet();

    public FailureLog(Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** @param action what failed, such as "show a message"; one action is logged once */
    public void log(String action, RuntimeException failure) {
        if (logged.add(action)) {
            logger.log(Level.WARNING, "WorldCore could not " + action
                    + ". Further failures of this kind are not logged.", failure);
        }
    }

    /** Runs work, and logs a failure instead of throwing it. */
    public void run(String action, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log(action, e);
        }
    }

    /** Runs work and returns its result, or logs a failure and returns the fallback. */
    public <T> T get(String action, Supplier<T> work, T fallback) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            log(action, e);
            return fallback;
        }
    }
}
