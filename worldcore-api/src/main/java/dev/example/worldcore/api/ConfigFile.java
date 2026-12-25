package dev.example.worldcore.api;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

/**
 * Reads a plugin's {@code config.yml} and compares it with the one in its jar. Bukkit runs on the defaults if
 * the file is broken, and uses the default for a value of the wrong type, both without telling the plugin.
 * Here both are errors. Settings that the jar's file does not have are warnings.
 *
 * <p>Whether a value makes sense, such as a chance above 1, is up to the plugin; {@link ConfigReader}
 * helps with that.
 */
public final class ConfigFile {

    /** An example that accepts a value of any type. If it is a section, its settings are still checked. */
    public static final Object ANYTHING = new Object();

    private static final String FILE = "config.yml";
    private static final String VERSION = "config-version";

    /** Describes settings that the jar's file does not spell out, such as entries that admins name themselves. */
    @FunctionalInterface
    public interface Examples {

        /** The jar's file has everything there is. */
        Examples NONE = (path, bundled) -> null;

        /**
         * Asked before the jar's file is.
         *
         * @param path the full path of a setting in the admin's file
         * @param bundled the jar's file; also the example to return for any section
         * @return a value of the right type, {@link #ANYTHING}, or null to go by the jar's file
         */
        Object at(String path, Configuration bundled);
    }

    /** Turns the file into the plugin's settings. */
    @FunctionalInterface
    public interface Reader<T> {

        /**
         * @param config the admin's file, with the jar's file as its defaults
         * @param warnings receives problems that do not stop the file from being used
         * @throws ConfigException with every problem that does
         */
        T read(Configuration config, List<String> warnings) throws ConfigException;
    }

    /** @param warnings things the admin should know that do not stop the plugin */
    public record Loaded<T>(T settings, List<String> warnings) {
    }

    private final Configuration bundled;
    private final Examples examples;
    private final List<String> errors = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();

    private ConfigFile(Configuration bundled, Examples examples) {
        this.bundled = bundled;
        this.examples = examples;
    }

    /**
     * Reads the file, after creating it if there is none.
     *
     * @throws ConfigException if the file cannot be read, has values of the wrong type, or the reader
     *     refuses it; all problems are reported together
     */
    public static <T> Loaded<T> load(Plugin plugin, Examples examples, Reader<T> reader) throws ConfigException {
        plugin.saveDefaultConfig();
        try (InputStream inJar = plugin.getResource(FILE)) {
            return parse(new String(Files.readAllBytes(plugin.getDataFolder().toPath().resolve(FILE)),
                    StandardCharsets.UTF_8), new String(inJar.readAllBytes(), StandardCharsets.UTF_8), examples, reader);
        } catch (IOException e) {
            throw new ConfigException(List.of("could not be read: " + e));
        }
    }

    /**
     * Does the same with the text of both files.
     *
     * @param yaml the admin's file
     * @param bundledYaml the file in the jar
     */
    public static <T> Loaded<T> parse(String yaml, String bundledYaml, Examples examples, Reader<T> reader)
            throws ConfigException {
        YamlConfiguration config = yaml(yaml);
        YamlConfiguration bundled = yaml(bundledYaml);
        config.setDefaults(bundled);
        ConfigFile check = new ConfigFile(bundled, examples);
        check.version(config);
        check.section(config, "");
        T settings = null;
        try {
            settings = reader.read(config, check.warnings);
        } catch (ConfigException e) {
            check.errors.addAll(e.errors());
        } catch (RuntimeException e) {
            if (check.errors.isEmpty()) {
                throw e; // otherwise the wrong types already explain it
            }
        }
        if (!check.errors.isEmpty()) {
            throw new ConfigException(check.errors);
        }
        return new Loaded<>(settings, List.copyOf(check.warnings));
    }

    /** Reads a plugin's settings, usually with {@link ConfigFile#load}. */
    @FunctionalInterface
    public interface Loader<T> {

        Loaded<T> load() throws ConfigException;
    }

    /**
     * Loads the settings in {@code onEnable} and logs the warnings. If the file is broken, logs every problem
     * and disables the plugin.
     *
     * @return the settings, or null if the plugin is now disabled: return from {@code onEnable} at once
     */
    public static <T> T loadOrDisable(Plugin plugin, Loader<T> loader) {
        try {
            Loaded<T> loaded = loader.load();
            loaded.warnings().forEach(warning -> plugin.getLogger().warning(FILE + ": " + warning));
            return loaded.settings();
        } catch (ConfigException e) {
            e.errors().forEach(error -> plugin.getLogger().severe(FILE + ": " + error));
            plugin.getLogger().severe("Fix " + FILE + " and restart. " + plugin.getName() + " is disabled.");
            plugin.getServer().getPluginManager().disablePlugin(plugin);
            return null;
        }
    }

    private static YamlConfiguration yaml(String text) throws ConfigException {
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.loadFromString(text);
        } catch (InvalidConfigurationException e) {
            throw new ConfigException(List.of("not valid YAML: " + e.getMessage()));
        }
        return config;
    }

    /** A file without a version is from before there were any, which is 1. */
    private void version(Configuration config) {
        int expected = bundled.getInt(VERSION, 1);
        if (config.isSet(VERSION) ? config.getInt(VERSION) != expected : expected != 1) {
            warnings.add(VERSION + " is " + (config.isSet(VERSION) ? config.get(VERSION) : "missing")
                    + " but this plugin expects " + expected + "; see the upgrade notes in the README");
        }
    }

    private void section(ConfigurationSection section, String prefix) {
        for (String key : section.getKeys(false)) {
            String path = prefix + key;
            Object value = section.get(key);
            Object example = examples.at(path, bundled);
            if (example == null) {
                example = bundled.get(path);
            }
            if (example == null) {
                warnings.add(path + " is not a known setting and is ignored");
            } else {
                compare(path, value, example);
            }
        }
    }

    private void compare(String path, Object value, Object example) {
        // A number or true/false is fine where text is expected, such as in a message.
        boolean usableAsText = example instanceof String && (value instanceof Number || value instanceof Boolean);
        if (example != ANYTHING && !type(value).equals(type(example)) && !usableAsText) {
            errors.add(path + " must be " + type(example) + ", not " + type(value)
                    + (value instanceof ConfigurationSection ? "" : " (" + value + ")"));
        } else if (value instanceof Number number && !Double.isFinite(number.doubleValue())) {
            errors.add(path + " must be a finite number, not " + value);
        } else if (value instanceof ConfigurationSection child) {
            section(child, path + ".");
        }
    }

    private static String type(Object value) {
        return switch (value) {
            case ConfigurationSection ignored -> "a section";
            case Number ignored -> "a number";
            case Boolean ignored -> "true or false";
            case List<?> ignored -> "a list";
            case null, default -> "text";
        };
    }
}
