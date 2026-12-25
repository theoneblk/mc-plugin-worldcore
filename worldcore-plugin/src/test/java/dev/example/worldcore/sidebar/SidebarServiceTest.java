package dev.example.worldcore.sidebar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import dev.example.worldcore.api.Key;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class SidebarServiceTest {

    private static final Key SEASON = new Key("seasoncycle", "season");
    private static final Key WATER = new Key("water", "level");

    private final UUID id = UUID.randomUUID();
    private final Player player = mock(Player.class);
    private final Scoreboard own = mock(Scoreboard.class);
    private final List<Component> shown = new ArrayList<>();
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

    /** A scoreboard that writes its title and lines, in order, to {@link #shown}. */
    private Scoreboard board() {
        boards++;
        shown.clear();
        Scoreboard board = mock(Scoreboard.class);
        when(board.registerNewObjective(anyString(), (Criteria) any(), any(Component.class))).thenAnswer(call -> {
            shown.add(call.getArgument(2));
            Objective objective = mock(Objective.class);
            when(objective.getScore(anyString())).thenAnswer(line -> {
                Score score = mock(Score.class);
                doAnswer(name -> shown.add(name.getArgument(0))).when(score).customName(any());
                return score;
            });
            return objective;
        });
        return board;
    }

    private static List<Component> texts(String... lines) {
        return List.of(lines).stream().<Component>map(Component::text).toList();
    }

    private void season(String line) {
        service.setSection(SEASON, id, Component.text("Season"), texts(line));
    }

    @Test
    void sectionsOfTwoPluginsShareOneSidebarAndTheOwnOneComesBack() {
        service.setSection(WATER, id, Component.text("Water"), texts("80%"));
        season("Spring");
        assertEquals(texts("Status", "Season", "Spring", "", "Water", "80%"), shown);

        service.forgetNamespace("seasoncycle");
        assertEquals(texts("Status", "Water", "80%"), shown);
        service.clearSection(WATER, id);
        assertSame(own, current);
    }

    @Test
    void anUnchangedSectionIsNotSentAgain() {
        season("Spring");
        season("Spring");
        assertEquals(1, boards);
        season("Summer");
        assertEquals(2, boards);
    }

    @Test
    void aScoreboardSetByAnotherPluginIsLeftAlone() {
        season("Spring");
        Scoreboard other = mock(Scoreboard.class);
        current = other;
        service.clearSection(SEASON, id);
        assertSame(other, current);
    }

    @Test
    void settlementAndTemperatureUpdateIndependentlyAboveSections() {
        season("Spring");
        service.refreshLocation(p -> SidebarService.locationLines(Optional.of("Oak"), OptionalDouble.of(0.75)));
        service.refreshLocation(p -> SidebarService.locationLines(Optional.of("Oak"), OptionalDouble.of(0.75)));
        assertEquals(2, boards);
        assertEquals(texts("Status", "Settlement: Oak", "Temperature: 0.75", "Season", "Spring"), shown);
        service.refreshLocation(p -> SidebarService.locationLines(Optional.of("Oak"), OptionalDouble.of(-0.123)));
        assertEquals(texts("Status", "Settlement: Oak", "Temperature: -0.12", "Season", "Spring"), shown);
        service.refreshLocation(p -> SidebarService.locationLines(Optional.empty(), OptionalDouble.of(0.5)));
        assertEquals(texts("Status", "Temperature: 0.50", "Season", "Spring"), shown);
        service.refreshLocation(p -> SidebarService.locationLines(Optional.empty(), OptionalDouble.empty()));
        assertEquals(texts("Status", "Season", "Spring"), shown);
    }

    @Test
    void crowdedSidebarKeepsLaterSectionsVisible() {
        for (String name : List.of("a", "b", "c", "d")) {
            service.setSection(new Key(name, "status"), id, Component.text(name), texts("1", "2", "3", "4"));
        }
        service.refreshLocation(p -> SidebarService.locationLines(Optional.of("Oak"), OptionalDouble.of(0.75)));
        assertEquals(16, shown.size());
        assertEquals(texts("", "d", "1"), shown.subList(13, 16));
    }

    @Test
    void onlyFifteenLinesAreSent() {
        service.setSection(SEASON, id, Component.text("Season"), Collections.nCopies(20, Component.text("x")));
        assertEquals(1 + 15, shown.size());
    }
}
