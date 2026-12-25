package dev.example.worldcore.api.sidebar;

import dev.example.worldcore.api.Key;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;

/**
 * The sidebar that all plugins share. Minecraft shows a player one sidebar at a time, so each plugin adds a
 * section instead of its own scoreboard. Sections are in order of their keys. Main thread only.
 *
 * <p>Sections disappear when the player quits or the plugin that owns the key's namespace is disabled.
 */
public interface Sidebar {

    /**
     * Shows a section, replacing the one with the same key. Without lines, removes it as {@link #clearSection} does.
     *
     * @param section the key of the section, in the plugin's own namespace
     * @param player the player
     * @param heading the section heading below the shared status information
     * @param lines the lines; Minecraft shows 15 at most, including settlement, headings and blank separators
     */
    void setSection(Key section, UUID player, Component heading, List<Component> lines);

    /** Removes a section, if it is there. */
    void clearSection(Key section, UUID player);
}
