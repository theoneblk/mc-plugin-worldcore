package dev.example.worldcore.testing;

import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.sidebar.Sidebar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.kyori.adventure.text.Component;

/** A sidebar that remembers the sections set for each player. */
public final class RecordingSidebar implements Sidebar {

    /** A section as it was last set. */
    public record Section(Component heading, List<Component> lines) {
    }

    private record Place(Key section, UUID player) {
    }

    private final Map<Place, Section> sections = new HashMap<>();

    @Override
    public void setSection(Key section, UUID player, Component heading, List<Component> lines) {
        if (lines.isEmpty()) {
            clearSection(section, player);
            return;
        }
        sections.put(new Place(section, player), new Section(heading, List.copyOf(lines)));
    }

    @Override
    public void clearSection(Key section, UUID player) {
        sections.remove(new Place(section, player));
    }

    /** The section a player sees, if it is set. */
    public Optional<Section> section(Key section, UUID player) {
        return Optional.ofNullable(sections.get(new Place(section, player)));
    }
}
