package dev.example.worldcore.actionbar;

import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.actionbar.ActionBar;
import net.kyori.adventure.text.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Implements {@link ActionBar} for every player. It decides what each player's action bar shows and
 * sends the text through the sender. Time only moves when {@link #tick()} runs or a call is made, so
 * it is driven entirely by the clock.
 *
 * <p>A message shows for 3 seconds. Up to three messages wait behind it, and a waiting message is dropped
 * once it has waited more than 5 seconds. A line shows while no message does. Sent text is repeated
 * every second so the client does not fade it. Main thread only.
 */
public final class ActionBarService implements ActionBar {

    private static final long MESSAGE_MS = 3_000L;
    private static final long MAX_WAIT_MS = 5_000L;
    private static final long RESEND_MS = 1_000L;
    private static final int QUEUE_LIMIT = 3;
    private static final Logger LOG = Logger.getLogger("WorldCore");
    private static final Comparator<Queued> QUEUE_ORDER = Comparator.comparingInt(Queued::priority).reversed()
            .thenComparingLong(Queued::enqueuedAt)
            .thenComparingLong(Queued::order);

    private final BiConsumer<UUID, Component> sender;
    private final LongSupplier clock;
    private final Map<UUID, PlayerBar> bars = new HashMap<>();
    private boolean failureLogged;

    /**
     * Creates the service.
     *
     * @param sender sends the text to a player's action bar; may throw, which {@link #tick()} catches
     * @param clock the current time in milliseconds; it must never go backwards
     */
    public ActionBarService(BiConsumer<UUID, Component> sender, LongSupplier clock) {
        this.sender = Objects.requireNonNull(sender, "sender");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void setLine(Key owner, UUID player, Component text) {
        requireNonNulls(owner, player, text);
        long now = clock.getAsLong();
        PlayerBar bar = bars.computeIfAbsent(player, id -> new PlayerBar());
        Line line = bar.lines.get(owner);
        if (line == null) {
            bar.lines.put(owner, new Line(owner, text, ++bar.lineOrder));
            if (bar.message == null) {
                send(player, bar, text, now);
            }
            return;
        }
        if (line.text().equals(text)) {
            return;
        }
        bar.lines.put(owner, new Line(owner, text, line.order()));
        Line shown = displayed(bar);
        if (bar.message == null && shown != null && shown.owner().equals(owner)) {
            send(player, bar, text, now);
        }
    }

    @Override
    public void clearLine(Key owner, UUID player) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(player, "player");
        PlayerBar bar = bars.get(player);
        if (bar == null || !bar.lines.containsKey(owner)) {
            return;
        }
        long now = clock.getAsLong();
        Line before = displayed(bar);
        boolean wasShown = bar.message == null && before != null && before.owner().equals(owner);
        bar.lines.remove(owner);
        if (wasShown) {
            Line next = displayed(bar);
            send(player, bar, next == null ? Component.empty() : next.text(), now);
        }
        prune(player, bar);
    }

    @Override
    public void show(Key id, UUID player, Component text, int priority) {
        requireNonNulls(id, player, text);
        long now = clock.getAsLong();
        PlayerBar bar = bars.computeIfAbsent(player, key -> new PlayerBar());
        expireQueued(bar, now);
        if (bar.message == null) {
            start(player, bar, id, text, priority, now);
        } else if (bar.message.id().equals(id)) {
            long endAt = bar.queue.isEmpty() ? now + MESSAGE_MS : bar.message.endAt();
            bar.message = new Message(id, text, priority, endAt);
            send(player, bar, text, now);
        } else {
            int index = indexOfQueued(bar, id);
            if (priority > bar.message.priority()) {
                if (index >= 0) {
                    bar.queue.remove(index);
                }
                start(player, bar, id, text, priority, now);
            } else if (index >= 0) {
                Queued old = bar.queue.get(index);
                bar.queue.set(index, new Queued(id, text, priority, old.enqueuedAt(), old.order()));
                bar.queue.sort(QUEUE_ORDER);
            } else {
                enqueue(bar, id, text, priority, now);
            }
        }
    }

    /**
     * Ends messages whose time is up, sends the next text that is due, and drops queued messages that
     * have waited too long. Call it every few server ticks. Each player is handled on its own: a failing
     * sender does not stop the others. Only the first failure is logged, because ticks are frequent.
     */
    public void tick() {
        long now = clock.getAsLong();
        for (UUID player : List.copyOf(bars.keySet())) {
            PlayerBar bar = bars.get(player);
            if (bar == null) {
                continue;
            }
            try {
                tickPlayer(player, bar, now);
            } catch (RuntimeException e) {
                if (!failureLogged) {
                    failureLogged = true;
                    LOG.log(Level.WARNING, "Could not update the action bar of " + player
                            + "; further failures are not logged", e);
                }
            }
        }
    }

    /**
     * Forgets everything about a player, such as when they leave. Nothing is sent.
     *
     * @param player the player
     */
    public void forgetPlayer(UUID player) {
        Objects.requireNonNull(player, "player");
        bars.remove(player);
    }

    /**
     * Removes the lines and messages of one namespace from every player. A line that was showing is replaced
     * by the next line. A message that was showing ends as if its time were up, but an empty text is sent
     * if nothing follows.
     *
     * @param namespace the namespace, lower case, as in {@link Key#namespace()}
     */
    public void forgetNamespace(String namespace) {
        Objects.requireNonNull(namespace, "namespace");
        long now = clock.getAsLong();
        for (UUID player : List.copyOf(bars.keySet())) {
            PlayerBar bar = bars.get(player);
            if (bar == null) {
                continue;
            }
            bar.queue.removeIf(queued -> queued.id().namespace().equals(namespace));
            Line shown = bar.message == null ? displayed(bar) : null;
            bar.lines.keySet().removeIf(owner -> owner.namespace().equals(namespace));
            if (bar.message != null && bar.message.id().namespace().equals(namespace)) {
                endMessage(player, bar, now, true);
            } else if (shown != null && !bar.lines.containsKey(shown.owner())) {
                Line next = displayed(bar);
                send(player, bar, next == null ? Component.empty() : next.text(), now);
            }
            prune(player, bar);
        }
    }

    private void tickPlayer(UUID player, PlayerBar bar, long now) {
        expireQueued(bar, now);
        if (bar.message != null && now >= bar.message.endAt()) {
            endMessage(player, bar, now, false);
        }
        if (bar.message != null) {
            if (now - bar.sentAt >= RESEND_MS) {
                send(player, bar, bar.message.text(), now);
            }
        } else {
            Line line = displayed(bar);
            if (line != null && now - bar.sentAt >= RESEND_MS) {
                send(player, bar, line.text(), now);
            }
        }
        prune(player, bar);
    }

    /**
     * Ends the showing message. The next queued message shows, else the line shows, else an empty text
     * is sent when {@code emptyIfIdle} is set. Otherwise nothing is sent and the client fades the text.
     */
    private void endMessage(UUID player, PlayerBar bar, long now, boolean emptyIfIdle) {
        bar.message = null;
        expireQueued(bar, now);
        if (!bar.queue.isEmpty()) {
            Queued next = bar.queue.remove(0);
            bar.message = new Message(next.id(), next.text(), next.priority(), now + MESSAGE_MS);
            send(player, bar, next.text(), now);
            return;
        }
        Line line = displayed(bar);
        if (line != null) {
            send(player, bar, line.text(), now);
        } else if (emptyIfIdle) {
            send(player, bar, Component.empty(), now);
        }
    }

    private void start(UUID player, PlayerBar bar, Key id, Component text, int priority, long now) {
        bar.message = new Message(id, text, priority, now + MESSAGE_MS);
        send(player, bar, text, now);
    }

    private void enqueue(PlayerBar bar, Key id, Component text, int priority, long now) {
        bar.queue.add(new Queued(id, text, priority, now, ++bar.queueOrder));
        bar.queue.sort(QUEUE_ORDER);
        while (bar.queue.size() > QUEUE_LIMIT) {
            bar.queue.remove(bar.queue.size() - 1);
        }
    }

    private void send(UUID player, PlayerBar bar, Component text, long now) {
        bar.sentAt = now;
        sender.accept(player, text);
    }

    private void prune(UUID player, PlayerBar bar) {
        if (bar.lines.isEmpty() && bar.message == null && bar.queue.isEmpty()) {
            bars.remove(player);
        }
    }

    private static void expireQueued(PlayerBar bar, long now) {
        bar.queue.removeIf(queued -> now - queued.enqueuedAt() > MAX_WAIT_MS);
    }

    private static int indexOfQueued(PlayerBar bar, Key id) {
        for (int i = 0; i < bar.queue.size(); i++) {
            if (bar.queue.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    /** The line that shows: the one set most recently. */
    private static Line displayed(PlayerBar bar) {
        return bar.lines.values().stream().max(Comparator.comparingLong(Line::order)).orElse(null);
    }

    private static void requireNonNulls(Key key, UUID player, Component text) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(text, "text");
    }

    /** Everything the service knows about one player. */
    private static final class PlayerBar {
        private final Map<Key, Line> lines = new HashMap<>();
        private final List<Queued> queue = new ArrayList<>();
        private Message message;
        private long lineOrder;
        private long queueOrder;
        private long sentAt;
    }

    /** A message on the bar, with the time it ends. */
    private record Message(Key id, Component text, int priority, long endAt) {
    }

    /** A message waiting behind the showing one. The order breaks ties between equal times. */
    private record Queued(Key id, Component text, int priority, long enqueuedAt, long order) {
    }

    /** A line for one owner. The order is the time it was set, and only grows when it is absent. */
    private record Line(Key owner, Component text, long order) {
    }
}
