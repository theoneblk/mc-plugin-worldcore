package dev.example.worldcore.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * What every plugin's link to WorldCore has in common. Extend it, and add what only your plugin needs. Main
 * thread only.
 *
 * <p>Call {@link WorldCore#connect} in your own class, and pass the result here: only then is
 * {@link ApiVersion#CURRENT} the version that your plugin was built against.
 */
public abstract class PluginLink {

    protected final Plugin plugin;
    protected final WorldCore core;
    /** For calls that must not stop the plugin's own work. */
    protected final FailureLog failures;

    /**
     * @param plugin your plugin
     * @param core what {@link WorldCore#connect} returned
     */
    protected PluginLink(Plugin plugin, WorldCore core) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.core = Objects.requireNonNull(core, "core");
        this.failures = new FailureLog(plugin.getLogger());
    }

    /** Who is behind damage, a kill or an explosion. */
    public Attackers attackers() {
        return core.attackers();
    }

    /** The name a player last joined with, or their id if it is not known. */
    public String nameOf(UUID player) {
        return core.displayName(player);
    }

    /** Finds a player who has joined this server, ignoring case. */
    public Optional<UUID> playerId(String name) {
        return core.playerId(name);
    }

    /** Adds the plugin's database to WorldCore's backups. */
    public void includeInBackup(BackupPart part) {
        core.includeInBackup(plugin, part);
    }

    /** Tells players something; WorldCore decides who sees it. A failure is logged, not thrown. */
    public void publish(Notice notice) {
        failures.run("publish a notice", () -> core.publish(notice));
    }

    /**
     * Shows a short message on the shared action bar. A failure is logged, not thrown.
     *
     * @param message the kind of message; a newer one replaces an older one
     * @param priority such as {@code ActionBar.NORMAL}
     */
    protected void showMessage(Key message, Player player, Component text, int priority) {
        failures.run("show a message", () -> core.actionBar().show(message, player.getUniqueId(), text, priority));
    }

    /** Shows a section of the shared sidebar, or removes it if there are no lines. A failure is logged, not thrown. */
    protected void showSection(Key section, UUID player, Component heading, List<Component> lines) {
        failures.run("update the sidebar", () -> core.sidebar().setSection(section, player, heading, lines));
    }
}
