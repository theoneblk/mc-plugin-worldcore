package dev.example.worldcore.sidebar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.example.worldcore.api.Key;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class SidebarServiceTest {

    private static final Key TIDE = new Key("tides", "tide");
    private static final Key WATER = new Key("water", "level");

    private final UUID id = UUID.randomUUID();
    private final Player player = mock(Player.class);
    private final Scoreboard own = mock(Scoreboard.class);
    /** What each scoreboard shows: the title, then its lines by score. */
    private final Map<Scoreboard, TreeMap<Integer, Component>> contents = new HashMap<>();
    /** Lines sent to the player. */
    private final List<Component> sent = new ArrayList<>();
    private Scoreboard current = own;
    private int boards;
    private final SidebarService service = new SidebarService(who -> who.equals(id) ? player : null, this::board);

    /** Criteria asks the server for its constants when it is first used; without one they are null here. */
    @BeforeAll
    static void loadCriteria() throws ClassNotFoundException {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Class.forName(Criteria.class.getName());
        }
    }

    @BeforeEach
    void setUp() {
        when(player.getScoreboard()).thenAnswer(call -> current);
        doAnswer(call -> current = call.getArgument(0)).when(player).setScoreboard(any());
    }

    @Test
    void aSectionSetWithoutLinesIsRemoved() {
        Component heading = Component.text("Water");
        service.setSection(WATER, id, heading, List.of());
        assertEquals(0, boards);

        service.setSection(TIDE, id, Component.text("Tides"), List.of(Component.text("High")));
        List<Component> before = shown();
        service.setSection(WATER, id, heading, List.of(Component.text("Level 3")));
        service.setSection(WATER, id, heading, List.of());
        assertEquals(before, shown());

        service.setSection(TIDE, id, Component.text("Tides"), List.of());
        assertSame(own, current);
    }

    /** A scoreboard that keeps its title and lines in {@link #contents}. */
    private Scoreboard board() {
        boards++;
        TreeMap<Integer, Component> lines = new TreeMap<>(Comparator.reverseOrder());
        Map<String, Integer> scores = new HashMap<>();
        Scoreboard board = mock(Scoreboard.class);
        contents.put(board, lines);
        when(board.registerNewObjective(anyString(), (Criteria) any(), any(Component.class))).thenAnswer(call -> {
            lines.put(Integer.MAX_VALUE, call.getArgument(2));
            Objective objective = mock(Objective.class);
            String name = call.getArgument(0);
            when(objective.getName()).thenReturn(name);
            when(objective.getScore(anyString())).thenAnswer(line -> {
                String entry = line.getArgument(0);
                Score score = mock(Score.class);
                doAnswer(value -> scores.put(entry, value.getArgument(0))).when(score).setScore(anyInt());
                doAnswer(text -> {
                    sent.add(text.getArgument(0));
                    return lines.put(scores.get(entry), text.getArgument(0));
                }).when(score).customName(any());
                return score;
            });
            when(board.getObjective(DisplaySlot.SIDEBAR)).thenReturn(objective);
            return objective;
        });
        doAnswer(call -> lines.remove(scores.remove(call.<String>getArgument(0)))).when(board).resetScores(anyString());
        return board;
    }

    private List<Component> shown() {
        return List.copyOf(contents.get(current).values());
    }

    private static List<Component> texts(String... lines) {
        return List.of(lines).stream().<Component>map(Component::text).toList();
    }

    private void tide(String line) {
        service.setSection(TIDE, id, Component.text("Tide"), texts(line));
    }

    @Test
    void sectionsOfTwoPluginsShareOneSidebarAndTheOwnOneComesBack() {
        service.setSection(WATER, id, Component.text("Water"), texts("80%"));
        tide("Low");
        assertEquals(texts("Status", "Tide", "Low", "", "Water", "80%"), shown());

        service.forgetNamespace("tides");
        assertEquals(texts("Status", "Water", "80%"), shown());
        service.clearSection(WATER, id);
        assertSame(own, current);
    }

    @Test
    void anUnchangedSectionIsNotSentAgain() {
        tide("Low");
        tide("Low");
        assertEquals(texts("Tide", "Low"), sent);
    }

    @Test
    void onlyTheChangedLineIsSentAndTheScoreboardStays() {
        tide("Low");
        Scoreboard first = current;
        sent.clear();
        tide("High");
        assertEquals(texts("High"), sent);
        assertEquals(texts("Status", "Tide", "High"), shown());
        assertSame(first, current);
        verify(player, times(1)).setScoreboard(any());
    }

    @Test
    void theSidebarComesBackAfterAnotherPluginTookItsPlaceOnTheScoreboard() {
        tide("Low");
        Objective theirs = mock(Objective.class);
        when(theirs.getName()).thenReturn("theirs");
        when(current.getObjective(DisplaySlot.SIDEBAR)).thenReturn(theirs);
        tide("High");
        assertEquals(texts("Status", "Tide", "High"), shown());
        service.clearSection(TIDE, id);
        assertSame(own, current);
    }

    @Test
    void aScoreboardSetByAnotherPluginIsLeftAlone() {
        tide("Low");
        Scoreboard other = mock(Scoreboard.class);
        current = other;
        service.clearSection(TIDE, id);
        assertSame(other, current);
    }

    @Test
    void locationUpdatesAboveSectionsWithABlankLineBetween() {
        tide("Low");
        service.refreshLocation(p -> SidebarService.locationLines(Optional.of("Oak")));
        service.refreshLocation(p -> SidebarService.locationLines(Optional.of("Oak")));
        assertEquals(1, boards);
        assertEquals(texts("Status", "Location: Oak", "", "Tide", "Low"), shown());
        service.refreshLocation(p -> SidebarService.locationLines(Optional.of("Elm")));
        assertEquals(texts("Status", "Location: Elm", "", "Tide", "Low"), shown());
        service.refreshLocation(p -> SidebarService.locationLines(Optional.empty()));
        assertEquals(texts("Status", "Tide", "Low"), shown());
    }

    @Test
    void crowdedSidebarKeepsLaterSectionsVisible() {
        for (String name : List.of("a", "b", "c", "d")) {
            service.setSection(new Key(name, "status"), id, Component.text(name), texts("1", "2", "3", "4"));
        }
        service.refreshLocation(p -> SidebarService.locationLines(Optional.of("Oak")));
        assertEquals(16, shown().size());
        assertEquals(texts("", "d", "1"), shown().subList(13, 16));
    }

    @Test
    void onlyFifteenLinesAreSent() {
        service.setSection(TIDE, id, Component.text("Tide"), Collections.nCopies(20, Component.text("x")));
        assertEquals(1 + 15, shown().size());
    }
}
