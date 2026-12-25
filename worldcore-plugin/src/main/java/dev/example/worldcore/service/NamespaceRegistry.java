package dev.example.worldcore.service;

import dev.example.worldcore.api.Key;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Tracks which plugin holds each namespace. Main thread only.
 *
 * <p>A namespace is held by the plugin that claimed it. Another plugin may take it only after the
 * holder has been disabled.
 */
final class NamespaceRegistry {

    /** The namespace WorldCore uses for its own data. */
    static final String RESERVED = "worldcore";

    private static final String PROBE_NAME = "probe";

    private final Map<String, Plugin> holders = new HashMap<>();

    /**
     * Claims the namespace of a plugin.
     *
     * @param plugin the claiming plugin
     * @return the namespace name, the plugin name in lower case
     * @throws IllegalStateException if the name is reserved, or an enabled other plugin holds it
     * @throws IllegalArgumentException if the lower-case name is not a valid key part
     */
    String claim(Plugin plugin) {
        String name = plugin.getName().toLowerCase(Locale.ROOT);
        try {
            new Key(name, PROBE_NAME);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Plugin name is not a valid namespace: " + plugin.getName(), e);
        }
        if (RESERVED.equals(name)) {
            throw new IllegalStateException("The namespace " + RESERVED + " is reserved.");
        }
        Plugin holder = holders.get(name);
        if (holder != null && holder != plugin && holder.isEnabled()) {
            throw new IllegalStateException("The namespace " + name + " is held by the enabled plugin "
                    + holder.getName() + ".");
        }
        holders.put(name, plugin);
        return name;
    }

    /**
     * Tells whether a plugin still holds a namespace.
     *
     * @param name the namespace name
     * @param plugin the plugin that claimed it
     * @return true if that plugin is still the holder
     */
    boolean isHeldBy(String name, Plugin plugin) {
        return holders.get(name) == plugin;
    }

    /**
     * Lists the namespaces that have a holder, held or not by an enabled plugin.
     *
     * @return the namespace names
     */
    Set<String> names() {
        return new TreeSet<>(holders.keySet());
    }

    /**
     * Returns the plugin that holds a namespace, if any.
     *
     * @param name the namespace name
     * @return the holder, if the namespace has one
     */
    Optional<Plugin> holder(String name) {
        return Optional.ofNullable(holders.get(name));
    }

    /**
     * Forgets the holder of a namespace, so that the namespace is no longer held by any plugin.
     *
     * @param name the namespace name
     */
    void release(String name) {
        holders.remove(name);
    }
}
