package dev.example.worldcore.sidebar;

import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.sidebar.Sidebar;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;

/**
 * Implements {@link Sidebar}. A player's own scoreboard comes back when the last section goes, and a
 * scoreboard that another plugin set since is left alone. Main thread only.
 */
public final class SidebarService implements Sidebar {

    /** The most lines that Minecraft shows. */
    private static final int MAX_LINES = 15;
    private static final String OBJECTIVE = "worldcore";

    private record Section(Component heading, List<Component> lines) {
    }

    private static final class PlayerSidebar {
        private final Map<Key, Section> sections = new TreeMap<>(Comparator.comparing(Key::toString));
        private List<Component> location = List.of();
        private Scoreboard ours;
        /** The lines on {@link #ours}, from the top. */
        private List<Component> shown = List.of();
        private Scoreboard previous;
    }

    private final Function<UUID, Player> players;
    private final Supplier<Scoreboard> newScoreboard;
    private final Map<UUID, PlayerSidebar> sidebars = new HashMap<>();

    /**
     * Creates the service.
     *
     * @param players finds an online player, or returns null
     * @param newScoreboard makes an empty scoreboard
     */
    public SidebarService(Function<UUID, Player> players, Supplier<Scoreboard> newScoreboard) {
        this.players = Objects.requireNonNull(players, "players");
        this.newScoreboard = Objects.requireNonNull(newScoreboard, "newScoreboard");
    }

    @Override
    public void setSection(Key section, UUID player, Component heading, List<Component> lines) {
        Objects.requireNonNull(section, "section");
        Section shown = new Section(Objects.requireNonNull(heading, "heading"), List.copyOf(lines));
        if (shown.lines().isEmpty()) {
            clearSection(section, player);
            return;
        }
        Player online = players.apply(player);
        if (online == null) {
            return;
        }
        PlayerSidebar sidebar = sidebars.computeIfAbsent(player, id -> new PlayerSidebar());
        boolean unchanged = shown.equals(sidebar.sections.put(section, shown));
        if (!unchanged || online.getScoreboard() != sidebar.ours) {
            render(online, sidebar);
        }
    }

    @Override
    public void clearSection(Key section, UUID player) {
        PlayerSidebar sidebar = sidebars.get(player);
        if (sidebar == null || sidebar.sections.remove(section) == null) {
            return;
        }
        Player online = players.apply(player);
        if (online != null) {
            render(online, sidebar);
        }
        if (sidebar.sections.isEmpty()) {
            sidebars.remove(player);
        }
    }

    /** Forgets a player who quit. */
    public void forgetPlayer(UUID player) {
        sidebars.remove(player);
    }

    /** Removes the sections of a plugin that was disabled. */
    public void forgetNamespace(String namespace) {
        for (UUID player : List.copyOf(sidebars.keySet())) {
            for (Key section : List.copyOf(sidebars.get(player).sections.keySet())) {
                if (section.namespace().equals(namespace)) {
                    clearSection(section, player);
                }
            }
        }
    }

    public static List<Component> locationLines(Optional<String> place) {
        return place.<Component>map(name -> Component.text("Location: " + name)).stream().toList();
    }

    /** Refreshes the shared location row for players with active sections. */
    public void refreshLocation(Function<Player, List<Component>> location) {
        sidebars.forEach((id, sidebar) -> {
            Player player = players.apply(id);
            if (player != null) {
                List<Component> lines = location.apply(player);
                if (!lines.equals(sidebar.location)) {
                    sidebar.location = lines;
                    render(player, sidebar);
                }
            }
        });
    }

    private void render(Player player, PlayerSidebar sidebar) {
        Scoreboard current = player.getScoreboard();
        if (sidebar.sections.isEmpty()) {
            if (current == sidebar.ours) {
                player.setScoreboard(sidebar.previous);
            }
            return;
        }
        if (current != sidebar.ours) {
            sidebar.previous = current;
        }
        List<Component> lines = new ArrayList<>(sidebar.location);
        // Reserve a heading and the first detail for later sections before showing extra rows.
        int reserved = sidebar.sections.values().stream()
                .mapToInt(section -> section.lines().isEmpty() ? 2 : 3).sum();
        for (Section section : sidebar.sections.values()) {
            int minimum = section.lines().isEmpty() ? 0 : 1;
            reserved -= 2 + minimum;
            if (!lines.isEmpty()) {
                if (lines.size() + 2 + minimum > MAX_LINES) {
                    break;
                }
                lines.add(Component.empty());
            }
            lines.add(section.heading());
            int available = Math.max(minimum, MAX_LINES - lines.size() - reserved);
            lines.addAll(section.lines().subList(0, Math.min(available, section.lines().size())));
        }
        showLines(sidebar, lines);
        if (current != sidebar.ours) {
            player.setScoreboard(sidebar.ours);
        }
    }

    /** Changes only the lines that differ, since every change is sent to the player. */
    private void showLines(PlayerSidebar sidebar, List<Component> lines) {
        Objective objective = sidebar.ours == null ? null : sidebar.ours.getObjective(DisplaySlot.SIDEBAR);
        if (objective == null || !objective.getName().equals(OBJECTIVE)) { // none yet, or another plugin replaced it
            sidebar.ours = newScoreboard.get();
            sidebar.shown = List.of();
            objective = sidebar.ours.registerNewObjective(OBJECTIVE, Criteria.DUMMY, Component.text("Status"));
            objective.setDisplaySlot(DisplaySlot.SIDEBAR);
            objective.numberFormat(NumberFormat.blank());
        }
        int before = sidebar.shown.size();
        for (int i = 0; i < lines.size(); i++) {
            if (i < before && lines.get(i).equals(sidebar.shown.get(i))) {
                continue;
            }
            Score score = objective.getScore("line" + i);
            if (i >= before) {
                score.setScore(MAX_LINES - i); // the highest is on top
            }
            score.customName(lines.get(i));
        }
        for (int i = lines.size(); i < before; i++) {
            sidebar.ours.resetScores("line" + i);
        }
        sidebar.shown = List.copyOf(lines);
    }
}
