package dev.example.worldcore.api.actionbar;

import dev.example.worldcore.api.Key;
import net.kyori.adventure.text.Component;

import java.util.UUID;

/**
 * Shares each player's action bar between plugins, so their text does not overwrite each other.
 *
 * <p>There are two kinds of text. A <em>line</em> lasts, such as a status display. Each owner has at
 * most one line per player, and the most recently set line shows while no message does. A
 * <em>message</em> is short. Messages show for a few seconds, one at a time, and a message with a
 * higher priority replaces the one showing.
 *
 * <p>Nulls throw {@link NullPointerException}. Call from the server main thread only.
 */
public interface ActionBar {

    /** Priority for a message that may wait behind others. */
    int LOW = 0;

    /** Priority for an ordinary message. */
    int NORMAL = 10;

    /** Priority for a message that replaces any showing message of lower priority. */
    int HIGH = 20;

    /**
     * Sets a line for a player. A line that already exists keeps its place as the most recent line
     * when its text changes. A line that is new becomes the most recent one.
     *
     * @param owner the key of the owner of the line; one line per owner
     * @param player the player who sees the line
     * @param text the text to show
     */
    void setLine(Key owner, UUID player, Component text);

    /**
     * Removes a player's line. If it was showing, the next line shows, or nothing if none is left.
     *
     * @param owner the key of the owner of the line
     * @param player the player who sees the line
     */
    void clearLine(Key owner, UUID player);

    /**
     * Shows a short message to a player. The message shows at once if no message is showing, or
     * replaces the showing one if its priority is higher. Otherwise it waits in a queue.
     *
     * @param id the key of the message; a message with the same id updates the one it matches
     * @param player the player who sees the message
     * @param text the text to show
     * @param priority {@link #LOW}, {@link #NORMAL}, {@link #HIGH} or a value between them
     */
    void show(Key id, UUID player, Component text, int priority);
}
