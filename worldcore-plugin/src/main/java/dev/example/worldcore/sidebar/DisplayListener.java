package dev.example.worldcore.sidebar;

import dev.example.worldcore.actionbar.ActionBarService;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;

import java.util.Locale;
import java.util.Objects;

/**
 * Drops what the action bar and sidebar show a player who leaves, and what a disabled plugin shows.
 */
public final class DisplayListener implements Listener {

    private final ActionBarService actionBar;
    private final SidebarService sidebar;

    /**
     * Creates the listener.
     *
     * @param actionBar the shared action bar
     * @param sidebar the shared sidebar
     */
    public DisplayListener(ActionBarService actionBar, SidebarService sidebar) {
        this.actionBar = Objects.requireNonNull(actionBar, "actionBar");
        this.sidebar = Objects.requireNonNull(sidebar, "sidebar");
    }

    /**
     * Forgets the player who quit.
     *
     * @param event the event
     */
    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        actionBar.forgetPlayer(event.getPlayer().getUniqueId());
        sidebar.forgetPlayer(event.getPlayer().getUniqueId());
    }

    /**
     * Forgets the namespace of the plugin that was disabled. The namespace is the plugin name in lower case.
     *
     * @param event the event
     */
    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        actionBar.forgetNamespace(event.getPlugin().getName().toLowerCase(Locale.ROOT));
        sidebar.forgetNamespace(event.getPlugin().getName().toLowerCase(Locale.ROOT));
    }
}
