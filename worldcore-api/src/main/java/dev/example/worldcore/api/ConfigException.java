package dev.example.worldcore.api;

import java.util.List;

/** A configuration that cannot be used. */
public final class ConfigException extends Exception {

    private final List<String> errors;

    /** @param errors every problem found, each naming the setting that caused it */
    public ConfigException(List<String> errors) {
        super(String.join("; ", errors));
        this.errors = List.copyOf(errors);
    }

    public List<String> errors() {
        return errors;
    }
}
