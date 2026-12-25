package dev.example.worldcore.world;

import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.event.PlayerRegionChangeEvent;
import dev.example.worldcore.service.WorldCoreService;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Notices when the regions a player is in change, and publishes a {@link PlayerRegionChangeEvent}.
 * Players are checked on move, teleport, join and world change. Every online player is also checked by
 * {@link #checkAll} on a timer, because overlays can change around a player who does not move. Main thread only.
 */
public final class RegionTracker implements Listener {

    private final WorldCoreService service;
    private final Consumer<PlayerRegionChangeEvent> publisher;
    private final Map<UUID, List<Region>> current = new HashMap<>();

    /**
     * Creates the tracker.
     *
     * @param service the service that finds regions
     * @param publisher publishes each change; the plugin passes {@code Event::callEvent}
     */
    public RegionTracker(WorldCoreService service, Consumer<PlayerRegionChangeEvent> publisher) {
        this.service = Objects.requireNonNull(service, "service");
        this.publisher = Objects.requireNonNull(publisher, "publisher");
    }

    /**
     * Checks a player who moved to another block. Moves inside one block are ignored.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!event.hasChangedBlock()) {
            return;
        }
        update(event.getPlayer(), event.getTo());
    }

    /**
     * Checks a teleported player at the place they are sent to.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        update(event.getPlayer(), event.getTo());
    }

    /**
     * Checks a player who joined.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        update(player, player.getLocation());
    }

    /**
     * Checks a player who changed world.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        update(player, player.getLocation());
    }

    /**
     * Forgets a player who quit. Publishes nothing.
     *
     * @param event the event
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        current.remove(event.getPlayer().getUniqueId());
    }

    /**
     * Checks every online player against the regions at their location. Call it regularly, such as every 20
     * ticks. This also notices settlements and overlays that are created, changed, removed, activated or
     * deactivated around a player who stands still, and riders whom a move does not reach.
     *
     * @param online the players on the server
     */
    public void checkAll(Collection<? extends Player> online) {
        Objects.requireNonNull(online, "online");
        for (Player player : online) {
            update(player, player.getLocation());
        }
    }

    private void update(Player player, Location location) {
        UUID id = player.getUniqueId();
        List<Region> before = current.getOrDefault(id, List.of());
        List<Region> now = regionsAt(location);
        if (now.isEmpty()) {
            current.remove(id);
        } else {
            current.put(id, now);
        }
        if (sameIds(before, now)) {
            return;
        }
        List<Region> entered = new ArrayList<>();
        for (Region region : now) {
            if (!containsId(before, region.id())) {
                entered.add(region);
            }
        }
        List<Region> left = new ArrayList<>();
        for (Region region : before) {
            if (!containsId(now, region.id())) {
                left.add(region);
            }
        }
        publisher.accept(new PlayerRegionChangeEvent(player, location, entered, left));
    }

    /** The regions at a location: the base region first, then the overlays in overlay order. */
    private List<Region> regionsAt(Location location) {
        World world = location.getWorld();
        if (world == null) {
            return List.of();
        }
        UUID worldId = world.getUID();
        int x = location.getBlockX();
        int y = location.getBlockY();
        int z = location.getBlockZ();
        Optional<Region> base = service.baseRegion(worldId, x, z);
        List<Region> overlays = service.overlays(worldId, x, y, z);
        if (base.isEmpty()) {
            return overlays;
        }
        List<Region> all = new ArrayList<>(overlays.size() + 1);
        all.add(base.get());
        all.addAll(overlays);
        return all;
    }

    private static boolean sameIds(List<Region> a, List<Region> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (Region region : a) {
            if (!containsId(b, region.id())) {
                return false;
            }
        }
        return true;
    }

    private static boolean containsId(List<Region> regions, UUID id) {
        for (Region region : regions) {
            if (region.id().equals(id)) {
                return true;
            }
        }
        return false;
    }
}
