package dev.example.worldcore.world;

import dev.example.worldcore.api.EntryFragment;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.actionbar.ActionBar;
import dev.example.worldcore.api.event.PlayerRegionChangeEvent;
import dev.example.worldcore.service.Notices;
import dev.example.worldcore.service.WorldCoreService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Shows the name of a region, and the lines of its entry fragments, when a player enters it. Each
 * player sees a region again only after the cooldown. Main thread only.
 */
public final class EntryMessages implements Listener {

    private static final Key BASE_LINE = new Key("worldcore", "entry_base");
    private static final Key OVERLAY_LINE = new Key("worldcore", "entry_overlay");
    private static final long MILLIS_PER_SECOND = 1_000L;

    private final WorldCoreService service;
    private final LongSupplier clock;
    private final IntSupplier cooldownSeconds;
    private final Logger logger;
    private final Map<UUID, Map<UUID, Long>> lastShown = new HashMap<>();
    private final Set<Key> failedFragments = new HashSet<>();
    private boolean warnedNegativeCooldown;

    /**
     * Creates the listener.
     *
     * @param service the service that holds the action bar and the entry fragments
     * @param clock the current time in epoch milliseconds
     * @param cooldownSeconds the seconds before a region is shown again to a player; read on each use
     * @param logger receives the failures of fragments
     */
    public EntryMessages(WorldCoreService service, LongSupplier clock, IntSupplier cooldownSeconds,
                         Logger logger) {
        this.service = Objects.requireNonNull(service, "service");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.cooldownSeconds = Objects.requireNonNull(cooldownSeconds, "cooldownSeconds");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Shows the entered regions to the player, unless the player has opted out or lacks the permission.
     *
     * @param event the event
     */
    @EventHandler
    public void onRegionChange(PlayerRegionChangeEvent event) {
        if (event.getEntered().isEmpty()) {
            return;
        }
        Player player = event.getPlayer();
        if (!Notices.wantedBy(player)) {
            return;
        }
        for (Region region : event.getEntered()) {
            announce(player, region);
        }
    }

    /**
     * Forgets the cooldowns of a player who quit.
     *
     * @param event the event
     */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastShown.remove(event.getPlayer().getUniqueId());
    }

    private void announce(Player player, Region region) {
        UUID playerId = player.getUniqueId();
        long now = clock.getAsLong();
        Map<UUID, Long> shown = lastShown.computeIfAbsent(playerId, id -> new HashMap<>());
        Long last = shown.get(region.id());
        long cooldownMillis = cooldownMillis();
        if (last != null && cooldownMillis > 0 && now - last < cooldownMillis) {
            return;
        }
        shown.put(region.id(), now);
        Key line = region.overlay() ? OVERLAY_LINE : BASE_LINE;
        service.actionBar().show(line, playerId, describe(playerId, region), ActionBar.NORMAL);
    }

    private long cooldownMillis() {
        int seconds = cooldownSeconds.getAsInt();
        if (seconds < 0) {
            if (!warnedNegativeCooldown) {
                warnedNegativeCooldown = true;
                logger.warning("entry-message-cooldown-seconds is negative; using 0, so every entry is shown.");
            }
            return 0L;
        }
        return seconds * MILLIS_PER_SECOND;
    }

    private Component describe(UUID playerId, Region region) {
        Component text = Component.text(region.name(), NamedTextColor.GOLD);
        for (Map.Entry<Key, EntryFragment> entry : service.fragments().entrySet()) {
            Component fragment = fragment(entry.getKey(), entry.getValue(), playerId, region);
            if (fragment != null) {
                text = text.append(Component.text(" · ", NamedTextColor.DARK_GRAY)).append(fragment);
            }
        }
        return text;
    }

    /** Returns the fragment's line, or null when it has none or fails. A failure is logged once per key. */
    private Component fragment(Key key, EntryFragment fragment, UUID playerId, Region region) {
        try {
            return fragment.describe(playerId, region);
        } catch (RuntimeException e) {
            if (failedFragments.add(key)) {
                logger.log(Level.WARNING, "Entry fragment " + key + " failed; it is left out of entry messages", e);
            }
            return null;
        }
    }
}
