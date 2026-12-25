package dev.example.worldcore.testing;

import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.actionbar.ActionBar;
import net.kyori.adventure.text.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * An {@link ActionBar} for tests. It keeps the current line of each owner and records every message in
 * the order it was shown. It sends nothing to any player.
 */
public final class RecordingActionBar implements ActionBar {

    private final Map<UUID, Map<Key, Component>> lines = new HashMap<>();
    private final List<Shown> shown = new ArrayList<>();

    @Override
    public void setLine(Key owner, UUID player, Component text) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(text, "text");
        lines.computeIfAbsent(player, id -> new HashMap<>()).put(owner, text);
    }

    @Override
    public void clearLine(Key owner, UUID player) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(player, "player");
        Map<Key, Component> playerLines = lines.get(player);
        if (playerLines == null) {
            return;
        }
        playerLines.remove(owner);
        if (playerLines.isEmpty()) {
            lines.remove(player);
        }
    }

    @Override
    public void show(Key id, UUID player, Component text, int priority) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(text, "text");
        shown.add(new Shown(id, player, text, priority));
    }

    /**
     * Returns the current line of an owner for a player.
     *
     * @param owner the owner of the line
     * @param player the player
     * @return the text of the line, empty if it is not set or was cleared
     */
    public Optional<Component> line(Key owner, UUID player) {
        Map<Key, Component> playerLines = lines.get(player);
        return playerLines == null ? Optional.empty() : Optional.ofNullable(playerLines.get(owner));
    }

    /**
     * Returns every message shown so far, oldest first.
     *
     * @return an unmodifiable copy of the recorded messages
     */
    public List<Shown> shown() {
        return List.copyOf(shown);
    }

    /**
     * A message passed to {@link #show}.
     *
     * @param id the message id
     * @param player the player who was sent the message
     * @param text the text
     * @param priority the priority
     */
    public record Shown(Key id, UUID player, Component text, int priority) {
    }
}
