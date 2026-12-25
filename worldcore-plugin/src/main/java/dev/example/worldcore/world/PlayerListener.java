package dev.example.worldcore.world;

import dev.example.worldcore.service.WorldCoreService;
import java.util.Objects;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/** Remembers the name of everyone who joins, before other plugins ask for it. */
public final class PlayerListener implements Listener {

    private final WorldCoreService service;

    public PlayerListener(WorldCoreService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        service.playerSeen(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }
}
