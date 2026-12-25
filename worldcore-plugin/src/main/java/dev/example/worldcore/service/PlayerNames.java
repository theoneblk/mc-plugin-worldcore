package dev.example.worldcore.service;

import dev.example.worldcore.storage.PlayerRow;
import dev.example.worldcore.storage.WriteBehind;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** The last known name of everyone who joined. Names change hands, so the latest holder counts. */
final class PlayerNames {

    private final WriteBehind writer;
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<String, UUID> ids = new HashMap<>();

    /** @param stored the latest holder of a name last */
    PlayerNames(List<PlayerRow> stored, WriteBehind writer) {
        this.writer = writer;
        stored.forEach(row -> remember(row.id(), row.name()));
    }

    void seen(UUID player, String name, long now) {
        if (!name.equals(names.get(player)) || !player.equals(ids.get(key(name)))) {
            remember(player, name);
            writer.put(new PlayerRow(player, name, now));
        }
    }

    Optional<String> name(UUID player) {
        return Optional.ofNullable(names.get(player));
    }

    Optional<UUID> id(String name) {
        return Optional.ofNullable(ids.get(key(name)));
    }

    private void remember(UUID player, String name) {
        String before = names.put(player, name);
        if (before != null) {
            ids.remove(key(before), player);
        }
        ids.put(key(name), player);
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
