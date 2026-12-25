package dev.example.worldcore.actionbar;

import dev.example.worldcore.api.Key;
import dev.example.worldcore.api.actionbar.ActionBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActionBarServiceTest {

    private static final long TICK_MS = 100L;
    private static final UUID ALICE = new UUID(0L, 1L);
    private static final UUID BOB = new UUID(0L, 2L);
    private static final Key ALPHA_ONE = new Key("alpha", "one");
    private static final Key ALPHA_TWO = new Key("alpha", "two");
    private static final Key BETA_ONE = new Key("beta", "one");
    private static final Key ALPHA_A = new Key("alpha", "a");
    private static final Key ALPHA_B = new Key("alpha", "b");
    private static final Key ALPHA_C = new Key("alpha", "c");
    private static final Key ALPHA_N1 = new Key("alpha", "n1");
    private static final Key ALPHA_N2 = new Key("alpha", "n2");
    private static final Key ALPHA_N3 = new Key("alpha", "n3");
    private static final Key ALPHA_LOW = new Key("alpha", "low");
    private static final Key ALPHA_H = new Key("alpha", "h");
    private static final Key ALPHA_X = new Key("alpha", "x");
    private static final Key ALPHA_Y = new Key("alpha", "y");
    private static final Key ALPHA_Q = new Key("alpha", "q");
    private static final Key BETA_A = new Key("beta", "a");
    private static final Key BETA_B = new Key("beta", "b");

    private record Sent(long at, UUID player, Component text) {
    }

    private final List<Sent> sent = new ArrayList<>();
    private long now;
    private boolean failAlice;
    private ActionBarService service;

    @BeforeEach
    void setUp() {
        service = new ActionBarService((player, text) -> {
            if (failAlice && player.equals(ALICE)) {
                throw new IllegalStateException("sender failed");
            }
            sent.add(new Sent(now, player, text));
        }, () -> now);
    }

    /** Ticks every 100 ms up to the given time, then ticks at it. */
    private void advance(long to) {
        while (now + TICK_MS < to) {
            now += TICK_MS;
            service.tick();
        }
        now = to;
        service.tick();
    }

    private List<String> texts(UUID player) {
        return sent.stream()
                .filter(s -> s.player().equals(player))
                .map(s -> ((TextComponent) s.text()).content())
                .toList();
    }

    private String last(UUID player) {
        List<String> texts = texts(player);
        return texts.get(texts.size() - 1);
    }

    private long timeOf(UUID player, String text) {
        return sent.stream()
                .filter(s -> s.player().equals(player) && ((TextComponent) s.text()).content().equals(text))
                .findFirst()
                .orElseThrow()
                .at();
    }

    private static Component text(String text) {
        return Component.text(text);
    }

    @Test
    void messageShowsAtOnceWhenNothingIsShowing() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.NORMAL);

        assertEquals(List.of("a"), texts(ALICE));
    }

    @Test
    void messageEndsAtExactlyThreeThousandMillisecondsAndTheQueuedMessageFollows() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.NORMAL);
        service.show(BETA_B, ALICE, text("b"), ActionBar.NORMAL);

        advance(2_999);
        assertFalse(texts(ALICE).contains("b"));
        assertEquals("a", last(ALICE));

        advance(3_000);
        assertEquals("b", last(ALICE));
        assertEquals(3_000L, timeOf(ALICE, "b"));
    }

    @Test
    void higherPriorityReplacesTheShowingMessageAtOnceAndTheReplacedOneIsNotRequeued() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.NORMAL);
        advance(500);
        service.show(BETA_B, ALICE, text("b"), ActionBar.HIGH);
        assertEquals(500L, timeOf(ALICE, "b"));

        advance(10_000);

        // "b" was sent at 500, 1500 and 2500, then ended at 3500 with nothing to follow.
        assertEquals(List.of("a", "b", "b", "b"), texts(ALICE));
    }

    @Test
    void equalOrLowerPriorityIsQueuedBehindTheShowingMessage() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.HIGH);
        service.show(BETA_B, ALICE, text("b"), ActionBar.HIGH);
        service.show(ALPHA_C, ALICE, text("c"), ActionBar.LOW);

        advance(2_999);
        assertEquals("a", last(ALICE));

        advance(3_000);
        assertEquals("b", last(ALICE));
    }

    @Test
    void queueIsOrderedByPriorityBeforeAge() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.HIGH);
        service.show(ALPHA_N1, ALICE, text("n1"), ActionBar.NORMAL);
        advance(1_000);
        service.show(ALPHA_H, ALICE, text("h"), ActionBar.HIGH);

        advance(3_000);

        assertEquals("h", last(ALICE));
    }

    @Test
    void equalPriorityQueueIsOrderedOldestFirst() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.HIGH);
        service.show(ALPHA_N1, ALICE, text("n1"), ActionBar.NORMAL);
        advance(1_000);
        service.show(ALPHA_N2, ALICE, text("n2"), ActionBar.NORMAL);

        advance(3_000);
        assertEquals("n1", last(ALICE));

        advance(6_000);
        assertEquals("n2", last(ALICE));
    }

    @Test
    void fullQueueDropsTheLastMessageInQueueOrder() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.HIGH);
        service.show(ALPHA_LOW, ALICE, text("low"), ActionBar.LOW);
        advance(1_000);
        service.show(ALPHA_N1, ALICE, text("n1"), ActionBar.NORMAL);
        advance(2_000);
        service.show(ALPHA_N2, ALICE, text("n2"), ActionBar.NORMAL);
        advance(2_500);
        service.show(ALPHA_N3, ALICE, text("n3"), ActionBar.NORMAL);

        // Four were queued, so the LOW message, last in queue order, is dropped.
        advance(3_000);
        assertEquals("n1", last(ALICE));
        advance(6_000);
        assertEquals("n2", last(ALICE));
        assertFalse(texts(ALICE).contains("low"));
    }

    @Test
    void newestMessageIsDroppedWhenItIsLastInQueueOrder() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.HIGH);
        service.show(ALPHA_N1, ALICE, text("n1"), ActionBar.NORMAL);
        advance(1_000);
        service.show(ALPHA_N2, ALICE, text("n2"), ActionBar.NORMAL);
        advance(2_000);
        service.show(ALPHA_N3, ALICE, text("n3"), ActionBar.NORMAL);
        advance(2_500);
        service.show(ALPHA_LOW, ALICE, text("low"), ActionBar.LOW);
        service.show(ALPHA_Q, ALICE, text("q"), ActionBar.NORMAL);

        advance(6_000);

        assertEquals("n2", last(ALICE));
        assertFalse(texts(ALICE).contains("low"));
        assertFalse(texts(ALICE).contains("q"));
    }

    @Test
    void queuedMessageThatWaitedExactlyFiveSecondsIsStillShown() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.HIGH);
        service.show(ALPHA_B, ALICE, text("b"), ActionBar.NORMAL);
        advance(1_000);
        service.show(ALPHA_C, ALICE, text("c"), ActionBar.NORMAL);

        advance(3_000);
        assertEquals("b", last(ALICE));

        advance(6_000);
        assertEquals("c", last(ALICE));
        assertEquals(6_000L, timeOf(ALICE, "c"));
    }

    @Test
    void queuedMessageThatWaitedMoreThanFiveSecondsIsDroppedInsteadOfShown() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.HIGH);
        service.show(ALPHA_B, ALICE, text("b"), ActionBar.NORMAL);
        advance(999);
        service.show(ALPHA_C, ALICE, text("c"), ActionBar.NORMAL);

        advance(3_000);
        assertEquals("b", last(ALICE));

        advance(6_000);
        assertFalse(texts(ALICE).contains("c"));
    }

    @Test
    void sameIdAsShowingMessageReplacesTextAtOnce() {
        service.show(ALPHA_A, ALICE, text("a1"), ActionBar.NORMAL);
        advance(500);

        service.show(ALPHA_A, ALICE, text("a2"), ActionBar.NORMAL);

        assertEquals("a2", last(ALICE));
        assertEquals(500L, timeOf(ALICE, "a2"));
    }

    @Test
    void sameIdAsShowingMessageWithEmptyQueueStartsThreeSecondsAgain() {
        service.show(ALPHA_A, ALICE, text("a1"), ActionBar.NORMAL);
        advance(2_000);
        service.show(ALPHA_A, ALICE, text("a2"), ActionBar.NORMAL);
        service.show(BETA_B, ALICE, text("b"), ActionBar.NORMAL);

        advance(4_999);
        assertFalse(texts(ALICE).contains("b"));

        advance(5_000);
        assertEquals("b", last(ALICE));
    }

    @Test
    void sameIdAsShowingMessageKeepsItsEndTimeWhenQueueIsNotEmpty() {
        service.show(ALPHA_A, ALICE, text("a1"), ActionBar.NORMAL);
        service.show(BETA_B, ALICE, text("b"), ActionBar.NORMAL);
        advance(1_000);
        service.show(ALPHA_A, ALICE, text("a2"), ActionBar.NORMAL);

        advance(2_999);
        assertFalse(texts(ALICE).contains("b"));

        advance(3_000);
        assertEquals("b", last(ALICE));
    }

    @Test
    void sameIdUpdatedEvery100MillisecondsCannotStarveTheWaitingMessage() {
        service.show(ALPHA_A, ALICE, text("a0"), ActionBar.NORMAL);
        service.show(BETA_B, ALICE, text("b"), ActionBar.NORMAL);

        for (long t = TICK_MS; t <= 6_000L; t += TICK_MS) {
            advance(t);
            service.show(ALPHA_A, ALICE, text("a" + t), ActionBar.NORMAL);
        }

        assertEquals(3_000L, timeOf(ALICE, "b"));
        assertTrue(texts(ALICE).contains("a6000"));
    }

    @Test
    void queuedSameIdKeepsItsAgeAndTakesTheNewTextAndPriority() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.HIGH);
        service.show(ALPHA_X, ALICE, text("x"), ActionBar.NORMAL);
        advance(100);
        service.show(ALPHA_Y, ALICE, text("y"), ActionBar.NORMAL);
        advance(200);

        service.show(ALPHA_X, ALICE, text("x2"), ActionBar.HIGH);

        advance(3_000);
        assertEquals("x2", last(ALICE));
        assertEquals(3_000L, timeOf(ALICE, "x2"));
    }

    @Test
    void queuedSameIdRaisedAboveTheShowingMessageShowsAtOnceAndOnlyOnce() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.NORMAL);
        service.show(ALPHA_X, ALICE, text("x"), ActionBar.LOW);

        service.show(ALPHA_X, ALICE, text("x2"), ActionBar.HIGH);

        assertEquals(List.of("a", "x2"), texts(ALICE));
        advance(6_000);
        assertFalse(texts(ALICE).contains("x"));
    }

    @Test
    void repeatedSenderFailuresAreLoggedOnce() {
        List<java.util.logging.LogRecord> records = new ArrayList<>();
        java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override
            public void publish(java.util.logging.LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        java.util.logging.Logger logger = java.util.logging.Logger.getLogger("WorldCore");
        logger.addHandler(handler);
        try {
            service.setLine(ALPHA_ONE, ALICE, text("alice"));
            failAlice = true;
            advance(5_000);
        } finally {
            logger.removeHandler(handler);
        }
        assertEquals(1, records.size());
    }

    @Test
    void lineShowsWhenNoMessageIsShowing() {
        service.setLine(ALPHA_ONE, ALICE, text("one"));

        assertEquals(List.of("one"), texts(ALICE));
    }

    @Test
    void mostRecentNewLineShowsAndUpdatingAnOlderLineDoesNotMakeItRecent() {
        service.setLine(ALPHA_ONE, ALICE, text("one"));
        advance(100);
        service.setLine(ALPHA_TWO, ALICE, text("two"));
        advance(200);

        service.setLine(ALPHA_ONE, ALICE, text("uno"));
        assertEquals(List.of("one", "two"), texts(ALICE));

        service.clearLine(ALPHA_TWO, ALICE);
        assertEquals("uno", last(ALICE));
    }

    @Test
    void linesOfDifferentPlayersAreIndependent() {
        service.setLine(ALPHA_ONE, ALICE, text("alice"));
        service.setLine(ALPHA_ONE, BOB, text("bob"));

        assertEquals(List.of("alice"), texts(ALICE));
        assertEquals(List.of("bob"), texts(BOB));
    }

    @Test
    void lineWithEqualTextSendsNothingExtra() {
        service.setLine(ALPHA_ONE, ALICE, text("one"));
        service.setLine(ALPHA_ONE, ALICE, text("one"));

        assertEquals(List.of("one"), texts(ALICE));
    }

    @Test
    void changedTextOfDisplayedLineIsSentAtOnce() {
        service.setLine(ALPHA_ONE, ALICE, text("one"));
        advance(100);

        service.setLine(ALPHA_ONE, ALICE, text("uno"));

        assertEquals(List.of("one", "uno"), texts(ALICE));
        assertEquals(100L, timeOf(ALICE, "uno"));
    }

    @Test
    void displayedLineIsSentAgainEverySecondAndNotBefore() {
        service.setLine(ALPHA_ONE, ALICE, text("one"));

        advance(999);
        assertEquals(1, texts(ALICE).size());

        advance(1_000);
        assertEquals(2, texts(ALICE).size());

        advance(1_500);
        assertEquals(2, texts(ALICE).size());

        advance(2_000);
        assertEquals(3, texts(ALICE).size());
    }

    @Test
    void lineIsNotSentWhileAMessageShows() {
        service.show(ALPHA_A, ALICE, text("m"), ActionBar.NORMAL);
        advance(100);

        service.setLine(ALPHA_ONE, ALICE, text("one"));
        advance(2_999);

        assertFalse(texts(ALICE).contains("one"));
    }

    @Test
    void whenMessageEndsTheDisplayedLineIsSentAtOnce() {
        service.show(ALPHA_A, ALICE, text("m"), ActionBar.NORMAL);
        advance(100);
        service.setLine(ALPHA_ONE, ALICE, text("one"));

        advance(3_000);

        assertEquals("one", last(ALICE));
        assertEquals(3_000L, timeOf(ALICE, "one"));
    }

    @Test
    void whenMessageEndsWithNothingLeftNothingIsSent() {
        service.show(ALPHA_A, ALICE, text("m"), ActionBar.NORMAL);

        advance(3_000);

        // Sent at 0, 1000 and 2000 only. Nothing at 3000, when the client fades it.
        assertEquals(List.of("m", "m", "m"), texts(ALICE));
    }

    @Test
    void shownMessageIsSentAgainEverySecondUntilItEnds() {
        service.show(ALPHA_A, ALICE, text("m"), ActionBar.NORMAL);

        advance(999);
        assertEquals(1, texts(ALICE).size());

        advance(1_000);
        assertEquals(2, texts(ALICE).size());

        advance(2_000);
        assertEquals(3, texts(ALICE).size());

        advance(3_000);
        assertEquals(3, texts(ALICE).size());
    }

    @Test
    void clearingTheDisplayedLineShowsTheNextLineAtOnce() {
        service.setLine(ALPHA_ONE, ALICE, text("one"));
        advance(100);
        service.setLine(ALPHA_TWO, ALICE, text("two"));
        advance(200);

        service.clearLine(ALPHA_TWO, ALICE);

        assertEquals("one", last(ALICE));
        assertEquals(200L, sent.get(sent.size() - 1).at());
    }

    @Test
    void clearingTheLastDisplayedLineSendsAnEmptyText() {
        service.setLine(ALPHA_ONE, ALICE, text("one"));
        advance(100);

        service.clearLine(ALPHA_ONE, ALICE);

        assertEquals(Component.empty(), sent.get(sent.size() - 1).text());
    }

    @Test
    void clearingAHiddenLineSendsNothing() {
        service.setLine(ALPHA_ONE, ALICE, text("one"));
        advance(100);
        service.setLine(ALPHA_TWO, ALICE, text("two"));
        advance(200);

        service.clearLine(ALPHA_ONE, ALICE);

        assertEquals(List.of("one", "two"), texts(ALICE));
    }

    @Test
    void clearingALineWhileAMessageShowsSendsNothing() {
        service.show(ALPHA_A, ALICE, text("m"), ActionBar.NORMAL);
        service.setLine(ALPHA_ONE, ALICE, text("one"));
        int before = sent.size();

        service.clearLine(ALPHA_ONE, ALICE);

        assertEquals(before, sent.size());
    }

    @Test
    void clearingAnUnknownLineSendsNothing() {
        service.setLine(ALPHA_ONE, ALICE, text("one"));
        int before = sent.size();

        service.clearLine(ALPHA_TWO, ALICE);
        service.clearLine(ALPHA_ONE, BOB);

        assertEquals(before, sent.size());
    }

    @Test
    void forgetNamespaceRemovesItsDisplayedLineAndShowsTheNext() {
        service.setLine(ALPHA_ONE, ALICE, text("alpha"));
        advance(100);
        service.setLine(BETA_ONE, ALICE, text("beta"));
        advance(200);

        service.forgetNamespace("beta");

        assertEquals("alpha", last(ALICE));
    }

    @Test
    void forgetNamespaceSendsAnEmptyTextWhenNoLineIsLeft() {
        service.setLine(ALPHA_ONE, ALICE, text("alpha"));

        service.forgetNamespace("alpha");

        assertEquals(Component.empty(), sent.get(sent.size() - 1).text());
    }

    @Test
    void forgetNamespaceSendsNothingForAHiddenLine() {
        service.setLine(ALPHA_ONE, ALICE, text("alpha"));
        advance(100);
        service.setLine(BETA_ONE, ALICE, text("beta"));
        int before = sent.size();

        service.forgetNamespace("alpha");

        assertEquals(before, sent.size());
    }

    @Test
    void forgetNamespaceEndsItsShowingMessageAndShowsTheNextQueuedOne() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.HIGH);
        service.show(BETA_B, ALICE, text("b"), ActionBar.NORMAL);

        service.forgetNamespace("alpha");

        assertEquals("b", last(ALICE));
        assertEquals(0L, timeOf(ALICE, "b"));
    }

    @Test
    void forgetNamespaceEndsItsShowingMessageAndSendsAnEmptyTextIfNothingFollows() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.NORMAL);

        service.forgetNamespace("alpha");

        assertEquals(Component.empty(), sent.get(sent.size() - 1).text());
    }

    @Test
    void forgetNamespaceEndsItsShowingMessageAndShowsTheDisplayedLine() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.NORMAL);
        service.setLine(BETA_ONE, ALICE, text("beta"));

        service.forgetNamespace("alpha");

        assertEquals("beta", last(ALICE));
    }

    @Test
    void forgetNamespaceDropsQueuedMessagesOfThatNamespace() {
        service.show(BETA_A, ALICE, text("a"), ActionBar.HIGH);
        service.show(ALPHA_Q, ALICE, text("q"), ActionBar.NORMAL);

        service.forgetNamespace("alpha");
        advance(3_000);

        assertFalse(texts(ALICE).contains("q"));
    }

    @Test
    void forgetPlayerRemovesEverythingAndSendsNothing() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.NORMAL);
        service.show(BETA_B, ALICE, text("b"), ActionBar.NORMAL);
        service.setLine(ALPHA_ONE, ALICE, text("one"));
        int before = sent.size();

        service.forgetPlayer(ALICE);
        advance(10_000);

        assertEquals(before, sent.size());
    }

    @Test
    void failingSenderDoesNotStopOtherPlayersInTick() {
        service.setLine(ALPHA_ONE, ALICE, text("alice"));
        service.setLine(ALPHA_ONE, BOB, text("bob"));
        failAlice = true;

        advance(1_000);

        assertEquals(List.of("bob", "bob"), texts(BOB));
    }

    @Test
    void playersHaveIndependentMessages() {
        service.show(ALPHA_A, ALICE, text("a"), ActionBar.NORMAL);
        service.show(ALPHA_B, BOB, text("b"), ActionBar.NORMAL);

        assertEquals(List.of("a"), texts(ALICE));
        assertEquals(List.of("b"), texts(BOB));
    }

    @Test
    void nullArgumentsAreRejected() {
        assertThrows(NullPointerException.class, () -> service.setLine(null, ALICE, text("x")));
        assertThrows(NullPointerException.class, () -> service.setLine(ALPHA_ONE, null, text("x")));
        assertThrows(NullPointerException.class, () -> service.setLine(ALPHA_ONE, ALICE, null));
        assertThrows(NullPointerException.class, () -> service.clearLine(null, ALICE));
        assertThrows(NullPointerException.class, () -> service.show(null, ALICE, text("x"), ActionBar.NORMAL));
        assertThrows(NullPointerException.class, () -> service.show(ALPHA_A, null, text("x"), ActionBar.NORMAL));
        assertThrows(NullPointerException.class, () -> service.show(ALPHA_A, ALICE, null, ActionBar.NORMAL));
        assertThrows(NullPointerException.class, () -> service.forgetPlayer(null));
        assertThrows(NullPointerException.class, () -> service.forgetNamespace(null));
    }
}
