package dev.example.worldcore.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;

/**
 * Reads config values and checks their range. A value of the wrong type is read as if it were absent,
 * because {@link ConfigFile} already reports it.
 *
 * <p>After an error the fallback is returned, so one mistake is reported once and reading goes on.
 * When done, throw a {@link ConfigException} if there are {@link #errors}.
 */
public final class ConfigReader {

    private final List<String> errors = new ArrayList<>();

    /** @return every problem found so far, each naming its setting */
    public List<String> errors() {
        return List.copyOf(errors);
    }

    /** Adds a problem that this class does not check for, such as "must be a known world". */
    public void error(String path, String problem) {
        errors.add(path + " " + problem);
    }

    /** @return the full path of a setting, such as "limits.daily" */
    public static String path(ConfigurationSection parent, String key) {
        String base = parent.getCurrentPath();
        return base == null || base.isEmpty() ? key : base + "." + key;
    }

    /** @return the raw value, or null if absent */
    private Object value(ConfigurationSection parent, String key) {
        return parent.isSet(key) ? parent.get(key) : null;
    }

    /** @return null if absent */
    public ConfigurationSection section(ConfigurationSection parent, String key) {
        return value(parent, key) instanceof ConfigurationSection section ? section : null;
    }

    /** As {@link #section}, but one that must be there. */
    public ConfigurationSection requiredSection(ConfigurationSection parent, String key) {
        if (!parent.isSet(key)) {
            error(path(parent, key), "is missing");
        }
        return section(parent, key);
    }

    public boolean bool(ConfigurationSection parent, String key, boolean fallback) {
        return value(parent, key) instanceof Boolean value ? value : fallback;
    }

    public double number(ConfigurationSection parent, String key, double fallback) {
        return number(parent, key, fallback, -Double.MAX_VALUE, Double.MAX_VALUE, "must be a number");
    }

    public double atLeastZero(ConfigurationSection parent, String key, double fallback) {
        return number(parent, key, fallback, 0, Double.MAX_VALUE, "must be a number, 0 or higher");
    }

    public double aboveZero(ConfigurationSection parent, String key, double fallback) {
        return number(parent, key, fallback, Double.MIN_VALUE, Double.MAX_VALUE, "must be a number greater than 0");
    }

    public double between(ConfigurationSection parent, String key, double fallback, double min, double max) {
        return number(parent, key, fallback, min, max, "must be a number between " + min + " and " + max);
    }

    /** A number between 0 and 1. */
    public double chance(ConfigurationSection parent, String key, double fallback) {
        return between(parent, key, fallback, 0, 1);
    }

    private double number(ConfigurationSection parent, String key, double fallback, double min, double max,
            String problem) {
        if (!(value(parent, key) instanceof Number number) || !Double.isFinite(number.doubleValue())) {
            return fallback;
        }
        if (number.doubleValue() >= min && number.doubleValue() <= max) {
            return number.doubleValue();
        }
        error(path(parent, key), problem);
        return fallback;
    }

    public int integer(ConfigurationSection parent, String key, int fallback, int min) {
        return integer(parent, key, fallback, min, Integer.MAX_VALUE, "must be a whole number, " + min + " or higher");
    }

    public int integer(ConfigurationSection parent, String key, int fallback, int min, int max) {
        return integer(parent, key, fallback, min, max, "must be a whole number between " + min + " and " + max);
    }

    private int integer(ConfigurationSection parent, String key, int fallback, int min, int max, String problem) {
        double value = number(parent, key, fallback, min, max, problem);
        if (value != Math.rint(value)) {
            error(path(parent, key), problem);
            return fallback;
        }
        return (int) value;
    }

    /** @return null if absent */
    public List<?> list(ConfigurationSection parent, String key) {
        return value(parent, key) instanceof List<?> list ? list : null;
    }

    /**
     * Finds a material by name, such as {@code BREAD}, {@code bread} or {@code minecraft:bread}.
     *
     * @param path the setting the name is in, for the error
     * @return null after an error if there is no such material
     */
    public Material material(String path, String name) {
        Material material = Material.matchMaterial(name.trim());
        if (material == null) {
            error(path, "has an unknown material: " + name);
        }
        return material;
    }

    /**
     * Finds an entity type by name, such as {@code PILLAGER}, {@code pillager} or {@code minecraft:pillager}.
     *
     * @param path the setting the name is in, for the error
     * @return null after an error if there is no such entity type
     */
    public EntityType entityType(String path, String name) {
        String constant = name.trim().toUpperCase(Locale.ROOT);
        if (constant.startsWith("MINECRAFT:")) {
            constant = constant.substring("MINECRAFT:".length());
        }
        try {
            return EntityType.valueOf(constant);
        } catch (IllegalArgumentException e) {
            error(path, "has an unknown entity type: " + name);
            return null;
        }
    }
}
