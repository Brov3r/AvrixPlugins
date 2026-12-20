package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.api.DialogueOption;
import io.github.brov3r.citizens.api.DialoguePage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DialogueSessionsTest {

    @Test
    void ignoredGreetingReleasesCitizenButAnswerRestoresNormalTimeout() {
        AtomicLong clock = new AtomicLong();
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(clock::get, 60_000L);
        UUID idle = UUID.randomUUID();
        UUID engaged = UUID.randomUUID();
        sessions.start(new Object(), new Object(), idle, optionsPage("Hello"), true);
        var active = sessions.start(new Object(), new Object(), engaged, optionsPage("Hi"), true);
        clock.set(10_000L);
        assertTrue(sessions.touch(active, optionsPage("How are you?")));
        clock.set(12_000L);
        assertFalse(sessions.hasActiveSession(idle));
        assertTrue(sessions.hasActiveSession(engaged));
        assertEquals(70_000L, active.expiresAtMillis());
        var shortSessions = new DialogueSessions<>(clock::get, 5_000L);
        var brief = shortSessions.start(new Object(), new Object(), idle, optionsPage("Hello"), true);
        assertEquals(17_000L, brief.expiresAtMillis());
    }

    @Test
    void twoSimultaneousPlayersKeepIndependentSessionsAndPendingActions() {
        AtomicLong clock = new AtomicLong(1_000L);
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(clock::get);
        Object connectionOne = new Object();
        Object connectionTwo = new Object();
        Object playerOne = new Object();
        Object playerTwo = new Object();
        UUID npcOne = UUID.randomUUID();
        UUID npcTwo = UUID.randomUUID();
        DialoguePage pageOne = optionsPage("One");
        DialoguePage pageTwo = optionsPage("Two");

        DialogueSessions.Session<Object, Object> sessionOne =
                sessions.start(connectionOne, playerOne, npcOne, pageOne);
        DialogueSessions.Session<Object, Object> sessionTwo =
                sessions.start(connectionTwo, playerTwo, npcTwo, pageTwo);

        assertSame(sessionOne, sessions.active(connectionOne, playerOne));
        assertSame(sessionTwo, sessions.active(connectionTwo, playerTwo));
        assertNull(sessions.active(connectionOne, playerTwo));
        assertTrue(sessions.hasActiveSession(npcOne));
        assertTrue(sessions.hasActiveSession(npcTwo));

        sessions.enqueue(connectionOne, playerOne, npcOne, pageOne,
                DialogueSessions.ActionKind.CHOICE, 1, "");
        sessions.enqueue(connectionTwo, playerTwo, npcTwo, pageTwo,
                DialogueSessions.ActionKind.CHOICE, 1, "");
        assertEquals(2, sessions.pendingCount());
        List<DialogueSessions.Pending<Object, Object>> drained = sessions.pollPending(10);
        assertEquals(2, drained.size());
        assertEquals(connectionOne, drained.get(0).key().connection());
        assertEquals(connectionTwo, drained.get(1).key().connection());
        assertEquals(0, sessions.pendingCount());

        sessions.end(sessionOne);
        assertNull(sessions.active(connectionOne, playerOne));
        assertSame(sessionTwo, sessions.active(connectionTwo, playerTwo));
        assertFalse(sessions.hasActiveSession(npcOne));
        assertTrue(sessions.hasActiveSession(npcTwo));
    }

    @Test
    void multipleParticipantsCanKeepOneCitizenDialogueOpen() {
        AtomicLong clock = new AtomicLong(1_000L);
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(clock::get);
        Object connectionOne = new Object();
        Object connectionTwo = new Object();
        Object playerOne = new Object();
        Object playerTwo = new Object();
        UUID npc = UUID.randomUUID();

        DialogueSessions.Session<Object, Object> first =
                sessions.start(connectionOne, playerOne, npc, optionsPage("Hello"));
        DialogueSessions.Session<Object, Object> second =
                sessions.start(connectionTwo, playerTwo, npc, optionsPage("Hello"));

        assertTrue(sessions.hasActiveSession(npc));
        sessions.end(first);
        assertTrue(sessions.hasActiveSession(npc));
        sessions.end(second);
        assertFalse(sessions.hasActiveSession(npc));
    }

    @Test
    void expirationEndsInactiveSessionAndActionsRefreshTimeout() {
        AtomicLong clock = new AtomicLong(1_000L);
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(clock::get);
        Object connection = new Object();
        Object player = new Object();
        UUID npc = UUID.randomUUID();
        DialoguePage page = optionsPage("First");
        DialoguePage next = optionsPage("Second");
        DialogueSessions.Session<Object, Object> session =
                sessions.start(connection, player, npc, page);
        assertEquals(61_000L, session.expiresAtMillis());

        sessions.enqueue(connection, player, npc, page,
                DialogueSessions.ActionKind.CHOICE, 1, "");
        clock.set(31_000L);
        assertTrue(sessions.touch(session, next));
        assertEquals(91_000L, session.expiresAtMillis());
        assertSame(session, sessions.active(connection, player));

        clock.set(90_999L);
        assertTrue(sessions.isActive(session));
        clock.set(91_000L);
        assertNull(sessions.active(connection, player));
        assertFalse(sessions.hasActiveSession(npc));
        List<DialogueSessions.Session<Object, Object>> expired = sessions.expire();
        assertEquals(1, expired.size());
        assertSame(session, expired.get(0));
        assertEquals(0, sessions.pendingCount());
    }

    @Test
    void duplicatePendingForSameObservedPageIsCollapsedAndStalePageIsRejected() {
        AtomicLong clock = new AtomicLong(1_000L);
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(clock::get);
        Object connection = new Object();
        Object player = new Object();
        UUID npc = UUID.randomUUID();
        DialoguePage page = optionsPage("Current");
        DialoguePage next = optionsPage("Next");
        DialogueSessions.Session<Object, Object> session =
                sessions.start(connection, player, npc, page);

        DialogueSessions.Pending<Object, Object> first = sessions.enqueue(connection, player, npc,
                page, DialogueSessions.ActionKind.CHOICE, 1, "");
        DialogueSessions.Pending<Object, Object> duplicate = sessions.enqueue(connection, player,
                npc, page, DialogueSessions.ActionKind.CHOICE, 2, "");
        assertSame(first, duplicate);
        assertEquals(1, sessions.pendingCount());
        assertEquals(1, first.choice());

        assertTrue(sessions.touch(session, next));
        assertFalse(sessions.matchesPending(session, first));
        assertTrue(sessions.begin(session));
        assertNull(sessions.enqueue(connection, player, npc, next,
                DialogueSessions.ActionKind.CHOICE, 1, ""));
        sessions.finish(session);

        assertNull(sessions.pending(connection, player));
        DialogueSessions.Pending<Object, Object> replacement = sessions.enqueue(connection, player,
                npc, next, DialogueSessions.ActionKind.CHOICE, 1, "");
        assertNotNull(replacement);
        assertSame(next, replacement.observedPage());
        assertTrue(sessions.matchesPending(session, replacement));
        assertEquals(1, sessions.pendingCount());
        assertEquals(1, sessions.pollPending(5).size());
        assertEquals(0, sessions.pendingCount());
    }

    @Test
    void greetingAvailabilityRequiresFreeParticipantTargetAndNoPendingStart() {
        AtomicLong clock = new AtomicLong(1_000L);
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(clock::get);
        Object connectionOne = new Object();
        Object connectionTwo = new Object();
        Object playerOne = new Object();
        Object playerTwo = new Object();
        UUID npcOne = UUID.randomUUID();
        UUID npcTwo = UUID.randomUUID();

        assertTrue(sessions.availableForGreeting(connectionOne, playerOne, npcOne));
        assertFalse(sessions.availableForGreeting(null, playerOne, npcOne));

        DialogueSessions.Session<Object, Object> session =
                sessions.start(connectionOne, playerOne, npcOne, optionsPage("Hello"));
        assertFalse(sessions.availableForGreeting(connectionOne, playerOne, npcOne));
        assertFalse(sessions.availableForGreeting(connectionOne, playerOne, npcTwo));
        assertFalse(sessions.availableForGreeting(connectionTwo, playerTwo, npcOne));
        assertTrue(sessions.availableForGreeting(connectionTwo, playerTwo, npcTwo));
        sessions.end(session);
        assertTrue(sessions.availableForGreeting(connectionOne, playerOne, npcOne));

        sessions.enqueue(connectionOne, playerOne, npcOne, null,
                DialogueSessions.ActionKind.START, 0, "");
        assertFalse(sessions.availableForGreeting(connectionTwo, playerTwo, npcOne));
        assertFalse(sessions.availableForGreeting(connectionOne, playerOne, npcTwo));
        assertTrue(sessions.availableForGreeting(connectionTwo, playerTwo, npcTwo));
        sessions.pollPending(10);
        assertTrue(sessions.availableForGreeting(connectionOne, playerOne, npcOne));

        sessions.enqueue(connectionOne, playerOne, npcTwo, null,
                DialogueSessions.ActionKind.CHOICE, 1, "");
        assertFalse(sessions.availableForGreeting(connectionOne, playerOne, npcOne));
        assertTrue(sessions.availableForGreeting(connectionTwo, playerTwo, npcTwo));
        sessions.pollPending(10);
        assertTrue(sessions.availableForGreeting(connectionOne, playerOne, npcOne));
    }

    @Test
    void activeForNpcReturnsOnlyUnexpiredSessionsTargetingCitizen() {
        AtomicLong clock = new AtomicLong(1_000L);
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(clock::get, 5_000L);
        Object connectionOne = new Object();
        Object connectionTwo = new Object();
        Object connectionThree = new Object();
        Object playerOne = new Object();
        Object playerTwo = new Object();
        Object playerThree = new Object();
        UUID target = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        DialogueSessions.Session<Object, Object> first = sessions.start(
                connectionOne, playerOne, target, optionsPage("One"));
        DialogueSessions.Session<Object, Object> second = sessions.start(
                connectionTwo, playerTwo, target, optionsPage("Two"));
        sessions.start(connectionThree, playerThree, other, optionsPage("Other"));

        List<DialogueSessions.Session<Object, Object>> active =
                sessions.activeForNpc(target);
        assertEquals(2, active.size());
        assertSame(first, active.get(0));
        assertSame(second, active.get(1));

        clock.set(5_999L);
        assertEquals(2, sessions.activeForNpc(target).size());
        clock.set(6_000L);
        assertTrue(sessions.activeForNpc(target).isEmpty());
        assertTrue(sessions.activeForNpc(null).isEmpty());
    }

    @Test
    void rangeRequiresSameFloorAndAtMostFourTiles() {
        assertTrue(DialogueSessions.withinRange(0f, 0f, 0, 4f, 0f, 0));
        assertTrue(DialogueSessions.withinRange(0f, 0f, 0, 0f, -4f, 0));
        assertTrue(DialogueSessions.withinRange(0f, 0f, 2, 2f, 2f, 2));
        assertFalse(DialogueSessions.withinRange(0f, 0f, 0, 3f, 3f, 0));
        assertFalse(DialogueSessions.withinRange(0f, 0f, 0, 4.01f, 0f, 0));
        assertFalse(DialogueSessions.withinRange(0f, 0f, 0, 1f, 1f, 1));
        assertFalse(DialogueSessions.withinRange(Float.NaN, 0f, 0, 0f, 0f, 0));
    }

    @Test
    void rangeOverloadAndTimeoutAreConfigurable() {
        assertTrue(DialogueSessions.withinRange(0f, 0f, 0, 9f, 0f, 0, 9.0));
        assertFalse(DialogueSessions.withinRange(0f, 0f, 0, 9.01f, 0f, 0, 9.0));
        assertFalse(DialogueSessions.withinRange(0f, 0f, 0, 1f, 0f, 0, 0.0));
        assertFalse(DialogueSessions.withinRange(0f, 0f, 0, 1f, 0f, 0, Double.NaN));

        AtomicLong clock = new AtomicLong(1_000L);
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(clock::get, 5_000L);
        Object connection = new Object();
        Object player = new Object();
        UUID npc = UUID.randomUUID();
        DialogueSessions.Session<Object, Object> session =
                sessions.start(connection, player, npc, optionsPage("Hello"));
        assertEquals(6_000L, session.expiresAtMillis());
        clock.set(5_999L);
        assertTrue(sessions.isActive(session));
        clock.set(6_000L);
        assertNull(sessions.active(connection, player));
        assertEquals(1, sessions.expire().size());
    }

    @Test
    void consumedIncomingTextSuppressesRadioCopiesAfterPageChangesAndEndUntilTtl() {
        AtomicLong clock = new AtomicLong(1_000L);
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(clock::get);
        Object connection = new Object();
        Object player = new Object();
        UUID npc = UUID.randomUUID();
        DialogueSessions.Session<Object, Object> session =
                sessions.start(connection, player, npc, optionsPage("Hello"));
        sessions.recordConsumed(connection, "Bob, show me your goods");
        sessions.touch(session, optionsPage("Next page"));
        sessions.end(session);

        clock.set(5_000L);
        assertTrue(sessions.isRecentlyConsumed(connection, "  bob, SHOW me your goods  "));
        clock.set(1_000L + DialogueSessions.RECENT_CONSUMED_TTL_MILLIS - 1L);
        assertTrue(sessions.isRecentlyConsumed(connection, "Bob, show me your goods"));
        clock.set(1_000L + DialogueSessions.RECENT_CONSUMED_TTL_MILLIS);
        assertFalse(sessions.isRecentlyConsumed(connection, "Bob, show me your goods"));

        clock.set(20_000L);
        for (int index = 0; index < DialogueSessions.MAX_RECENT_CONSUMED + 2; index++) {
            sessions.recordConsumed(connection, "Answer " + index);
        }
        assertFalse(sessions.isRecentlyConsumed(connection, "Answer 0"));
        assertTrue(sessions.isRecentlyConsumed(connection,
                "Answer " + (DialogueSessions.MAX_RECENT_CONSUMED + 1)));
    }

    @Test
    void startThrottleIsPerParticipantAndDisconnectCleansOnlyMatchingState() {
        AtomicLong clock = new AtomicLong(1_000L);
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(clock::get);
        Object connectionOne = new Object();
        Object connectionTwo = new Object();
        Object playerOne = new Object();
        Object playerTwo = new Object();
        UUID npcOne = UUID.randomUUID();
        UUID npcTwo = UUID.randomUUID();

        assertTrue(sessions.allowStart(connectionOne, playerOne));
        assertFalse(sessions.allowStart(connectionOne, playerOne));
        assertTrue(sessions.allowStart(connectionTwo, playerTwo));
        clock.set(1_000L + DialogueSessions.START_THROTTLE_MILLIS);
        assertTrue(sessions.allowStart(connectionOne, playerOne));

        DialogueSessions.Session<Object, Object> first =
                sessions.start(connectionOne, playerOne, npcOne, optionsPage("One"));
        DialogueSessions.Session<Object, Object> second =
                sessions.start(connectionTwo, playerTwo, npcTwo, optionsPage("Two"));
        sessions.enqueue(connectionOne, playerOne, npcOne, first.currentPage(),
                DialogueSessions.ActionKind.CHOICE, 1, "");
        sessions.recordConsumed(connectionOne, "One answer");
        sessions.recordConsumed(connectionTwo, "Two answer");

        List<DialogueSessions.Session<Object, Object>> removed =
                sessions.removeByConnection(connectionOne);
        assertEquals(1, removed.size());
        assertSame(first, removed.get(0));
        assertNull(sessions.active(connectionOne, playerOne));
        assertSame(second, sessions.active(connectionTwo, playerTwo));
        assertNull(sessions.pending(connectionOne, playerOne));
        assertFalse(sessions.isRecentlyConsumed(connectionOne, "One answer"));
        assertTrue(sessions.isRecentlyConsumed(connectionTwo, "Two answer"));
        assertTrue(sessions.allowStart(connectionOne, playerOne));
    }

    private static DialoguePage optionsPage(String text) {
        return DialoguePage.withOptions(text, List.of(
                new DialogueOption("First", "first"),
                new DialogueOption("Second", "second")));
    }
}
