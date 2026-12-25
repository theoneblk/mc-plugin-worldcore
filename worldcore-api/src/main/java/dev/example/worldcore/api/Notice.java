package dev.example.worldcore.api;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.entity.Player;

/**
 * Something to tell players, for {@link WorldCore#publish}. The plugin says what it is and whom it concerns;
 * WorldCore decides who sees it.
 *
 * <pre>{@code
 * core.publish(Notice.news(world.getPlayers()).chat(text).title(title));
 * core.publish(Notice.newsForEveryone().about(target).chat(text));
 * core.publish(Notice.answer(player).chat(text));
 * }</pre>
 *
 * @param audience whom it is for
 * @param players the players it concerns; empty for {@link Audience#EVERYONE}
 * @param about the players it is directly about, who see it even with notices off
 * @param chat the chat message, or null
 * @param title the title, or null
 * @param sound the sound, or null
 */
public record Notice(Audience audience, Collection<? extends Player> players, Set<UUID> about,
                     Component chat, Title title, Sound sound) {

    /** Whom a notice is for. */
    public enum Audience {
        /** News for some players. Those who turned notices off don't see it. */
        PLAYERS,
        /** News for everyone online. Those who turned notices off don't see it. The console gets the chat text. */
        EVERYONE,
        /** The answer to something a player just did. It is always shown. */
        ANSWER
    }

    public Notice {
        players = List.copyOf(players);
        about = Set.copyOf(about);
    }

    /** News that these players did not ask for, such as an event that has started. */
    public static Notice news(Collection<? extends Player> players) {
        return new Notice(Audience.PLAYERS, players, Set.of(), null, null, null);
    }

    /** News for everyone online, and the console. */
    public static Notice newsForEveryone() {
        return new Notice(Audience.EVERYONE, List.of(), Set.of(), null, null, null);
    }

    /** The answer to something the player just did, such as why it was refused. */
    public static Notice answer(Player player) {
        return new Notice(Audience.ANSWER, List.of(player), Set.of(), null, null, null);
    }

    /** Makes sure these players see the news if they are among those it is for. */
    public Notice about(UUID... ids) {
        return new Notice(audience, players, Set.of(ids), chat, title, sound);
    }

    public Notice chat(Component text) {
        return new Notice(audience, players, about, text, title, sound);
    }

    public Notice title(Title shown) {
        return new Notice(audience, players, about, chat, shown, sound);
    }

    public Notice sound(Sound played) {
        return new Notice(audience, players, about, chat, title, played);
    }
}
