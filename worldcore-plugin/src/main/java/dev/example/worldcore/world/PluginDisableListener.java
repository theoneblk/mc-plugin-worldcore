package dev.example.worldcore.world;

import dev.example.worldcore.service.WorldCoreService;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;

import java.util.Objects;

/** Drops the queries and fragments of a plugin when the plugin is disabled. */
public final class PluginDisableListener implements Listener {

    private final WorldCoreService service;

    /**
     * Creates the listener.
     *
     * @param service the service whose providers are dropped
     */
    public PluginDisableListener(WorldCoreService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPluginDisable(PluginDisableEvent event) {
        service.pluginDisabled(event.getPlugin());
    }
}
