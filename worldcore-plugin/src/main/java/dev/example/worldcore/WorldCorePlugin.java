package dev.example.worldcore;

import dev.example.worldcore.actionbar.ActionBarService;
import dev.example.worldcore.api.ConfigException;
import dev.example.worldcore.api.ConfigFile;
import dev.example.worldcore.api.StorageException;
import dev.example.worldcore.api.Key;
import org.bukkit.entity.Player;
import net.kyori.adventure.text.Component;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.command.WorldCoreCommand;
import dev.example.worldcore.service.LoadedChunks;
import dev.example.worldcore.service.HistoryRetention;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.sidebar.DisplayListener;
import dev.example.worldcore.sidebar.SidebarService;
import dev.example.worldcore.storage.H2Storage;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.world.AttackerTracker;
import dev.example.worldcore.world.EntryMessages;
import dev.example.worldcore.world.PlayerListener;
import dev.example.worldcore.world.PluginDisableListener;
import dev.example.worldcore.world.RegionScanner;
import dev.example.worldcore.world.RegionTracker;
import dev.example.worldcore.world.VillageDiscovery;
import dev.example.worldcore.world.WorldListener;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.Configuration;
import org.bukkit.event.Event;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.logging.Level;

/** Entry point for the WorldCore plugin. Wires storage, the service, listeners and the command. */
public final class WorldCorePlugin extends JavaPlugin {

    private static final long TICK_PERIOD = 100L;
    private static final long ACTION_BAR_PERIOD = 2L;
    private static final Duration SAVE_LIMIT = Duration.ofSeconds(30);
    private static final Key TEMPERATURE = new Key("seasoncycle", "temperature");
    private static final long CHECK_PERIOD = 20L;
    private static final int DEFAULT_ENTRY_COOLDOWN_SECONDS = 300;
    private static final String HISTORY_RETENTION = "history-retention-days";
    /** Pruning runs every 24 hours: 24 * 60 * 60 seconds at 20 ticks a second. */
    private static final long PRUNE_PERIOD_TICKS = 24L * 60 * 60 * 20;
    private static final String SETTLEMENT_STRUCTURES = "settlements.structures";
    private static final String SETTLEMENT_MARGIN = "settlements.margin";

    private WriteBehind writer;
    private Configuration config;

    @Override
    public void onEnable() {
        try {
            ConfigFile.Loaded<Configuration> loaded = ConfigFile.load(this, WorldCorePlugin::configExample,
                    (file, warnings) -> file);
            loaded.warnings().forEach(warning -> getLogger().warning("config.yml: " + warning));
            config = loaded.settings();
        } catch (ConfigException e) {
            e.errors().forEach(error -> getLogger().severe("config.yml: " + error));
            getLogger().severe("Fix config.yml and restart. WorldCore is disabled.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        Set<String> ignored = Set.copyOf(config.getStringList("ignored-worlds"));

        SidebarService sidebar = new SidebarService(Bukkit::getPlayer,
                () -> Bukkit.getScoreboardManager().getNewScoreboard());
        ActionBarService actionBar = new ActionBarService(WorldCorePlugin::sendActionBar,
                () -> System.nanoTime() / 1_000_000L);
        AttackerTracker attackers = new AttackerTracker(new NamespacedKey(this, "set_off_by"),
                getServer()::getCurrentTick, getServer()::getPlayer);
        H2Storage storage = null;
        WriteBehind created = null;
        WorldCoreService service;
        try {
            Path folder = getDataFolder().toPath();
            Path data = Files.createDirectories(folder.resolve("data"));
            Path legacy = folder.resolve("worldcore.mv.db");
            if (!Files.notExists(legacy)) {
                Files.move(legacy, data.resolve("worldcore.mv.db"));
            }
            storage = new H2Storage(data.resolve("worldcore"));
            Snapshot snapshot = storage.loadAll();
            created = new WriteBehind(storage, getLogger(), System::currentTimeMillis);
            service = new WorldCoreService(snapshot, created, System::currentTimeMillis, loadedChunks(),
                    getLogger(), actionBar, sidebar, attackers, Event::callEvent);
        } catch (IOException | StorageException | RuntimeException e) {
            getLogger().log(Level.SEVERE, "WorldCore could not start: " + e.getMessage(), e);
            closeAfterFailure(storage, created);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        writer = created;

        Set<UUID> present = new HashSet<>();
        for (World world : getServer().getWorlds()) {
            if (ignored.contains(world.getName())) {
                continue;
            }
            service.registerWorld(world.getUID(), world.getName(), world.getSeed());
            present.add(world.getUID());
        }
        service.deactivateWorldsExcept(present);

        RegionScanner scanner = new RegionScanner(service);
        VillageDiscovery villages = villageDiscovery(service);
        int regions = 0;
        for (World world : getServer().getWorlds()) {
            if (!present.contains(world.getUID())) {
                continue;
            }
            for (Chunk chunk : world.getLoadedChunks()) {
                scanner.scan(chunk);
            }
            if (villages != null) {
                villages.enqueueLoaded(world);
            }
            regions += service.baseRegions(world.getUID()).size();
        }

        getServer().getPluginManager().registerEvents(new WorldListener(service, scanner, ignored), this);
        getServer().getPluginManager().registerEvents(new PluginDisableListener(service), this);
        getServer().getPluginManager().registerEvents(new PlayerListener(service), this);
        getServer().getOnlinePlayers().forEach(player -> service.playerSeen(player.getUniqueId(), player.getName()));
        service.setNameFallback(name -> {
            OfflinePlayer cached = getServer().getOfflinePlayerIfCached(name);
            return cached == null ? null : cached.getUniqueId();
        });
        if (villages != null) {
            getServer().getPluginManager().registerEvents(villages, this);
            getServer().getScheduler().runTaskTimer(this, villages, VillageDiscovery.PERIOD_TICKS,
                    VillageDiscovery.PERIOD_TICKS);
        }
        getServer().getPluginManager().registerEvents(new DisplayListener(actionBar, sidebar), this);
        getServer().getPluginManager().registerEvents(attackers, this);
        RegionTracker tracker = new RegionTracker(service, Event::callEvent);
        getServer().getPluginManager().registerEvents(tracker, this);
        int cooldown = config.getInt("entry-message-cooldown-seconds", DEFAULT_ENTRY_COOLDOWN_SECONDS);
        if (cooldown < 0) {
            getLogger().warning("entry-message-cooldown-seconds is negative; using 0 (always show).");
            cooldown = 0;
        }
        int cooldownSeconds = cooldown;
        getServer().getPluginManager().registerEvents(new EntryMessages(service, System::currentTimeMillis,
                () -> cooldownSeconds, getLogger()), this);

        PluginCommand command = Objects.requireNonNull(getCommand("worldcore"),
                "worldcore is missing from plugin.yml");
        Executor mainThread = task -> {
            if (isEnabled()) {
                getServer().getScheduler().runTask(this, task);
            }
        };
        WorldCoreCommand handler = new WorldCoreCommand(service, () -> getServer().getWorlds(), mainThread,
                this::isEnabled, System::currentTimeMillis, getLogger(),
                () -> villages == null ? 0 : villages.waiting());
        command.setExecutor(handler);
        command.setTabCompleter(handler);

        getServer().getScheduler().runTaskTimer(this, writer::tick, TICK_PERIOD, TICK_PERIOD);
        getServer().getScheduler().runTaskTimer(this, actionBar::tick, ACTION_BAR_PERIOD, ACTION_BAR_PERIOD);
        getServer().getScheduler().runTaskTimer(this, () -> {
            tracker.checkAll(getServer().getOnlinePlayers());
            sidebar.refreshLocation(player -> {
                var location = player.getLocation();
                UUID world = player.getWorld().getUID();
                int x = location.getBlockX();
                int y = location.getBlockY();
                int z = location.getBlockZ();
                return SidebarService.locationLines(service.settlement(world, x, y, z).map(region -> region.name()),
                        service.query(TEMPERATURE, world, x, y, z));
            });
        }, CHECK_PERIOD, CHECK_PERIOD);
        service.setRetention(historyRetention());
        getServer().getPluginManager().registerEvents(handler.selections(), this);
        schedulePrune(service, mainThread);
        getServer().getServicesManager().register(WorldCore.class, service, this, ServicePriority.Normal);

        getLogger().info("Enabled: " + present.size() + " world(s), " + regions + " region(s).");
    }

    @Override
    public void onDisable() {
        if (writer == null) {
            return;
        }
        List<String> unsaved = writer.close(SAVE_LIMIT);
        unsaved.forEach(getLogger()::severe);
        writer = null;
    }

    /** Event types are the admin's to list. The section is empty in the jar, which YAML reads as missing. */
    private static Object configExample(String path, Configuration bundled) {
        if (path.equals(HISTORY_RETENTION)) {
            return bundled;
        }
        return path.startsWith(HISTORY_RETENTION + ".") ? ConfigFile.ANYTHING : null;
    }

    private static void sendActionBar(UUID playerId, Component text) {
        Player player = Bukkit.getPlayer(playerId);
        if (player != null) {
            player.sendActionBar(text);
        }
    }

    /** Tells whether a chunk is loaded, for location queries. A missing world has no loaded chunks. */
    private static LoadedChunks loadedChunks() {
        return (world, chunkX, chunkZ) -> {
            World found = Bukkit.getWorld(world);
            return found != null && found.isChunkLoaded(chunkX, chunkZ);
        };
    }

    /**
     * Reads the settlement discovery settings and creates the discovery, or returns null if no structure is listed.
     * Warns once about each unknown structure.
     */
    private VillageDiscovery villageDiscovery(WorldCoreService service) {
        List<String> entries = config.isList(SETTLEMENT_STRUCTURES)
                ? config.getStringList(SETTLEMENT_STRUCTURES) : VillageDiscovery.Settings.DEFAULT_STRUCTURES;
        Set<String> structures = new LinkedHashSet<>();
        for (String entry : entries) {
            Optional<String> key = VillageDiscovery.structureKey(entry);
            if (key.isEmpty()) {
                getLogger().warning("settlements.structures has an invalid entry, which is ignored: " + entry);
                continue;
            }
            structures.add(key.get());
            if (RegistryAccess.registryAccess().getRegistry(RegistryKey.STRUCTURE)
                    .get(NamespacedKey.fromString(key.get())) == null) {
                getLogger().warning("settlements.structures lists an unknown structure, which never matches: "
                        + key.get());
            }
        }
        if (structures.isEmpty()) {
            return null;
        }
        int margin = VillageDiscovery.margin(config.get(SETTLEMENT_MARGIN), getLogger());
        return new VillageDiscovery(service, VillageDiscovery.bukkit(getServer()),
                new VillageDiscovery.Settings(structures, margin), getLogger());
    }

    /**
     * Reads the history-retention-days section. Entries that are malformed, negative or not whole numbers are
     * ignored with a warning. A missing section keeps everything.
     */
    private HistoryRetention historyRetention() {
        ConfigurationSection section = config.getConfigurationSection(HISTORY_RETENTION);
        return HistoryRetention.fromValues(section == null ? Map.of() : section.getValues(false), getLogger());
    }

    /** Prunes old history once now and then every 24 hours. Each failure is logged once. */
    private void schedulePrune(WorldCoreService service, Executor mainThread) {
        boolean[] logged = {false};
        Runnable prune = () -> service.pruneHistory(System.currentTimeMillis()).whenComplete((ignored, failure) ->
                mainThread.execute(() -> {
                    if (failure != null && !logged[0]) {
                        logged[0] = true;
                        getLogger().log(Level.WARNING, "Could not delete old WorldCore history; later failures are"
                                + " not logged", failure);
                    }
                }));
        prune.run();
        getServer().getScheduler().runTaskTimer(this, prune, PRUNE_PERIOD_TICKS, PRUNE_PERIOD_TICKS);
    }

    /** Releases what a failed start opened. A failure here is logged, not thrown. */
    private void closeAfterFailure(H2Storage storage, WriteBehind created) {
        try {
            if (created != null) {
                created.close(SAVE_LIMIT).forEach(getLogger()::severe);
            } else if (storage != null) {
                storage.close();
            }
        } catch (StorageException | RuntimeException e) {
            getLogger().log(Level.SEVERE, "Could not close the WorldCore database", e);
        }
    }
}
