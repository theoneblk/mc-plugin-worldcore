package dev.example.worldcore.world;

import dev.example.worldcore.api.Box;
import dev.example.worldcore.api.EntryFragment;
import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.Namespace;
import dev.example.worldcore.api.Notice;
import dev.example.worldcore.api.Region;
import dev.example.worldcore.api.WorldCore;
import dev.example.worldcore.api.BiomeGroup;
import dev.example.worldcore.geo.Partition;
import dev.example.worldcore.api.actionbar.ActionBar;
import dev.example.worldcore.api.event.PlayerRegionChangeEvent;
import dev.example.worldcore.service.Notices;
import dev.example.worldcore.service.WorldCoreService;
import dev.example.worldcore.storage.Snapshot;
import dev.example.worldcore.storage.WriteBehind;
import dev.example.worldcore.testing.RecordingActionBar;
import dev.example.worldcore.testsupport.TestServices;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EntryMessagesTest {

    private static final Key BASE = new Key("worldcore", "entry_base");
    private static final Key OVERLAY = new Key("worldcore", "entry_overlay");
    private static final NamespacedKey OPTED_OUT = new NamespacedKey("worldcore", "notices_off");

    private final UUID playerId = UUID.randomUUID();
    private final UUID worldId = UUID.randomUUID();
    private final RecordingActionBar actionBar = new RecordingActionBar();
    private final Logger logger = Logger.getLogger(EntryMessagesTest.class.getName());
    private long now;
    private int cooldown;
    private WorldCoreService service;
    private Namespace alpha;
    private Player player;
    private PersistentDataContainer data;
    private World world;

    @BeforeEach
    void setUp() {
        now = 1_000_000L;
        cooldown = 300;
        WriteBehind writer = TestServices.writer();
        service = new WorldCoreService(new Snapshot(List.of(), List.of(), List.of(), List.of(), List.of(), Set.of()),
                writer, () -> now, (loaded, chunkX, chunkZ) -> true, logger, actionBar, TestServices.NO_SIDEBAR, TestServices.NO_ATTACKERS, TestServices.NO_CONTAINERS, changes -> { });
        Plugin alpha = mock(Plugin.class);
        when(alpha.getName()).thenReturn("Alpha");
        when(alpha.isEnabled()).thenReturn(true);
        this.alpha = service.claim(alpha);
        data = mock(PersistentDataContainer.class);
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.hasPermission(Notices.PERMISSION)).thenReturn(true);
        when(player.getPersistentDataContainer()).thenReturn(data);
        world = mock(World.class);
        when(world.getUID()).thenReturn(worldId);
    }

    private EntryMessages listener() {
        return new EntryMessages(service, () -> now, () -> cooldown,
                Logger.getLogger(EntryMessagesTest.class.getName()));
    }

    private static Region region(UUID id, String name, boolean overlay) {
        return new Region(id, UUID.randomUUID(), overlay, name, new Key("worldcore", "forest"), "worldcore",
                new Box(0, 0, 0, 15, 255, 15), 0, 1L);
    }

    private PlayerRegionChangeEvent entering(Region... regions) {
        return new PlayerRegionChangeEvent(player, new Location(world, 1, 64, 1), List.of(regions), List.of());
    }

    private void register(String name, EntryFragment fragment) {
        alpha.registerFragment(new Key("alpha", name), fragment);
    }

    private static String text(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private List<String> shownTexts() {
        return actionBar.shown().stream().map(shown -> text(shown.text())).toList();
    }

    @Test
    void aBaseRegionOutsideSettlementsIsShownAsWilderness() {
        Region hill = region(UUID.randomUUID(), "Mossy Hill", false);
        listener().onRegionChange(entering(hill));

        assertEquals(List.of("Wilderness"), shownTexts());
        assertEquals(BASE, actionBar.shown().get(0).id());
        assertEquals(ActionBar.NORMAL, actionBar.shown().get(0).priority());
        assertEquals(playerId, actionBar.shown().get(0).player());
        assertEquals(NamedTextColor.GOLD, actionBar.shown().get(0).text().color());
    }

    @Test
    void oneAndTwoFragmentsFollowInKeyOrderWithSeparators() {
        register("zeta", (player, region) -> Component.text("Z"));
        register("alpha", (player, region) -> Component.text("A"));
        Region hill = region(UUID.randomUUID(), "Mossy Hill", false);
        listener().onRegionChange(entering(hill));

        assertEquals(List.of("Wilderness · A · Z"), shownTexts());
        assertEquals(NamedTextColor.DARK_GRAY, actionBar.shown().get(0).text().children().get(0).color());
    }

    @Test
    void aNullFragmentIsLeftOutAndAThrowingFragmentIsLoggedOnce() {
        register("blank", (player, region) -> null);
        register("broken", (player, region) -> {
            throw new IllegalStateException("boom");
        });
        register("count", (player, region) -> Component.text("3 rooms"));
        Logger quiet = Logger.getLogger("entry-test-" + UUID.randomUUID());
        List<LogRecord> records = new ArrayList<>();
        quiet.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        EntryMessages messages = new EntryMessages(service, () -> now, () -> 0, quiet);
        messages.onRegionChange(entering(region(UUID.randomUUID(), "Mossy Hill", false)));
        messages.onRegionChange(entering(region(UUID.randomUUID(), "Lake", false)));

        assertEquals(List.of("Wilderness · 3 rooms", "Wilderness · 3 rooms"), shownTexts());
        assertEquals(1, records.stream().filter(record -> record.getLevel() == Level.WARNING).count());
    }

    @Test
    void anOverlayUsesItsOwnLineSoItDoesNotReplaceTheBaseRegion() {
        Region hill = region(UUID.randomUUID(), "Mossy Hill", false);
        Region ring = region(UUID.randomUUID(), "Fairy Ring", true);
        listener().onRegionChange(entering(hill, ring));

        assertEquals(List.of("Wilderness", "Fairy Ring"), shownTexts());
        assertEquals(BASE, actionBar.shown().get(0).id());
        assertEquals(OVERLAY, actionBar.shown().get(1).id());
    }

    @Test
    void leavingASettlementShowsWildernessAndEnteringOneShowsOnlyItsName() {
        service.registerWorld(worldId, "overworld", 7L);
        Partition grid = new Partition(7L, Partition.DEFAULT_CELL_SIZE);
        Region base = service.materialise(worldId, grid.cellAt(1, 1), BiomeGroup.FOREST);
        service.materialise(worldId, grid.cellAt(100, 1), BiomeGroup.FOREST);
        EntryMessages messages = listener();
        Region oak = service.saveOverlay(null, worldId, "Oakhollow", WorldCore.SETTLEMENT,
                new Box(0, 0, 0, 15, 255, 15), Region.OWNER_WORLDCORE, 0);
        messages.onRegionChange(entering(base, oak));
        assertEquals(List.of("Oakhollow"), shownTexts());

        messages.onRegionChange(new PlayerRegionChangeEvent(player, new Location(world, 100, 64, 1),
                List.of(), List.of(oak)));
        assertEquals(List.of("Oakhollow", "Wilderness"), shownTexts());
    }

    @Test
    void crossingBaseRegionsInTheWildernessIsShownOnlyWithAFragment() {
        Region hill = region(UUID.randomUUID(), "Mossy Hill", false);
        Region lake = region(UUID.randomUUID(), "Quiet Lake", false);
        PlayerRegionChangeEvent crossing = new PlayerRegionChangeEvent(player, new Location(world, 1, 64, 1),
                List.of(lake), List.of(hill));
        EntryMessages messages = listener();
        messages.onRegionChange(crossing);
        assertTrue(actionBar.shown().isEmpty());

        register("count", (player, region) -> Component.text("3 rooms"));
        messages.onRegionChange(crossing);
        assertEquals(List.of("Wilderness · 3 rooms"), shownTexts());
    }

    @Test
    void theCooldownStopsARepeatUntilItExpires() {
        cooldown = 10;
        EntryMessages messages = listener();
        Region hill = region(UUID.randomUUID(), "Mossy Hill", false);
        messages.onRegionChange(entering(hill));
        now += 9_999L;
        messages.onRegionChange(entering(hill));
        assertEquals(1, actionBar.shown().size());

        now += 1L;
        messages.onRegionChange(entering(hill));
        assertEquals(2, actionBar.shown().size());
    }

    @Test
    void theCooldownIsSeparateForEachRegion() {
        cooldown = 60;
        EntryMessages messages = listener();
        Region hill = region(UUID.randomUUID(), "Mossy Hill", false);
        Region lake = region(UUID.randomUUID(), "Quiet Lake", false);
        messages.onRegionChange(entering(hill));
        messages.onRegionChange(entering(lake));
        messages.onRegionChange(entering(hill));
        messages.onRegionChange(entering(lake));

        assertEquals(List.of("Wilderness", "Wilderness"), shownTexts());
    }

    @Test
    void theCooldownIsSeparateForEachPlayer() {
        cooldown = 60;
        EntryMessages messages = listener();
        Region hill = region(UUID.randomUUID(), "Mossy Hill", false);
        messages.onRegionChange(entering(hill));

        Player other = mock(Player.class);
        UUID otherId = UUID.randomUUID();
        when(other.getUniqueId()).thenReturn(otherId);
        when(other.hasPermission(Notices.PERMISSION)).thenReturn(true);
        when(other.getPersistentDataContainer()).thenReturn(mock(PersistentDataContainer.class));
        messages.onRegionChange(new PlayerRegionChangeEvent(other, new Location(world, 1, 64, 1),
                List.of(hill), List.of()));

        assertEquals(2, actionBar.shown().size());
        assertEquals(otherId, actionBar.shown().get(1).player());
    }

    @Test
    void aPlayerWhoOptedOutSeesNothingAndStartsNoCooldown() {
        cooldown = 60;
        when(data.has(OPTED_OUT)).thenReturn(true);
        EntryMessages messages = listener();
        Region hill = region(UUID.randomUUID(), "Mossy Hill", false);
        messages.onRegionChange(entering(hill));
        assertTrue(actionBar.shown().isEmpty());

        when(data.has(OPTED_OUT)).thenReturn(false);
        messages.onRegionChange(entering(hill));
        assertEquals(1, actionBar.shown().size());
    }

    @Test
    void setEnabledWritesTheOptOutKeyAndRemovesItWhenOn() {
        Notices.setEnabled(player, false);
        verify(data).set(OPTED_OUT, PersistentDataType.BOOLEAN, true);

        Notices.setEnabled(player, true);
        verify(data).remove(OPTED_OUT);
    }

    @Test
    void aPlayerWithoutThePermissionSeesNothing() {
        when(player.hasPermission(Notices.PERMISSION)).thenReturn(false);
        listener().onRegionChange(entering(region(UUID.randomUUID(), "Mossy Hill", false)));

        assertTrue(actionBar.shown().isEmpty());
    }

    @Test
    void cooldownZeroAlwaysShows() {
        cooldown = 0;
        EntryMessages messages = listener();
        Region hill = region(UUID.randomUUID(), "Mossy Hill", false);
        messages.onRegionChange(entering(hill));
        messages.onRegionChange(entering(hill));
        messages.onRegionChange(entering(hill));

        assertEquals(3, actionBar.shown().size());
    }

    @Test
    void aNegativeCooldownIsTreatedAsZeroWithOneWarning() {
        cooldown = -5;
        EntryMessages messages = listener();
        Region hill = region(UUID.randomUUID(), "Mossy Hill", false);
        messages.onRegionChange(entering(hill));
        messages.onRegionChange(entering(hill));

        assertEquals(2, actionBar.shown().size());
    }

    @Test
    void aQuitPlayerForgetsTheirCooldown() {
        cooldown = 600;
        EntryMessages messages = listener();
        Region hill = region(UUID.randomUUID(), "Mossy Hill", false);
        messages.onRegionChange(entering(hill));
        messages.onQuit(new org.bukkit.event.player.PlayerQuitEvent(player, Component.empty(), org.bukkit.event.player.PlayerQuitEvent.QuitReason.DISCONNECTED));
        messages.onRegionChange(entering(hill));

        assertEquals(2, actionBar.shown().size());
    }

    @Test
    void aMessageWithNoEnteredRegionShowsNothing() {
        listener().onRegionChange(new PlayerRegionChangeEvent(player, new Location(world, 1, 64, 1),
                List.of(), List.of(region(UUID.randomUUID(), "Mossy Hill", false))));

        assertTrue(actionBar.shown().isEmpty());
        verify(player, org.mockito.Mockito.never()).hasPermission(any(String.class));
    }

    @Test
    void newsReachesThoseWhoWantItOrWhomItIsAboutAndAnswersAlwaysDo() {
        Player muted = mock(Player.class);
        UUID mutedId = UUID.randomUUID();
        when(muted.getUniqueId()).thenReturn(mutedId);
        when(muted.hasPermission(Notices.PERMISSION)).thenReturn(true);
        PersistentDataContainer mutedData = mock(PersistentDataContainer.class);
        when(muted.getPersistentDataContainer()).thenReturn(mutedData);
        when(mutedData.has(OPTED_OUT)).thenReturn(true);
        Component text = Component.text("The gate has opened");
        Title title = Title.title(text, text);

        service.publish(Notice.news(List.of(player, muted)).chat(text).title(title));
        verify(player).sendMessage(text);
        verify(player).showTitle(title);
        verify(muted, never()).sendMessage(any(Component.class));
        verify(muted, never()).showTitle(any(Title.class));

        service.publish(Notice.news(List.of(player, muted)).about(mutedId).chat(text));
        verify(muted, times(1)).sendMessage(text);
        service.publish(Notice.answer(muted).chat(text));
        verify(muted, times(2)).sendMessage(text);
    }

    @Test
    void newsForEveryoneAlsoReachesTheConsole() {
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        Component text = Component.text("Ann is Wanted");
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(player));
            bukkit.when(Bukkit::getConsoleSender).thenReturn(console);
            service.publish(Notice.newsForEveryone().chat(text));
        }
        verify(player).sendMessage(text);
        verify(console).sendMessage(text);
    }
}
