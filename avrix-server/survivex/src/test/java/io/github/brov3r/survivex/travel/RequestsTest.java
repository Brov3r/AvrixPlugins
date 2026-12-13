package io.github.brov3r.survivex.travel;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies request lifetime, participant collisions, answer identity and disconnect cleanup.
 */
class RequestsTest {

    private final AtomicLong clock = new AtomicLong(1_000_000L);
    private final Requests requests = new Requests(60, clock::get);

    @Test
    void requestRejectsSelfAndPreservesDisplayNames() {
        assertEquals(Requests.Outcome.SELF, requests.request(" Alice ", "alice").outcome());

        Requests.Result created = requests.request(" Alice ", " Bob ");
        assertEquals(Requests.Outcome.CREATED, created.outcome());
        assertTrue(created.success());
        assertEquals("Alice", created.sender());
        assertEquals("Bob", created.recipient());
        assertEquals(1, requests.size());
    }

    @Test
    void oneOutstandingRequestPerPlayerRejectsBusySenderAndRecipient() {
        assertTrue(requests.request("Alice", "Bob").success());

        assertEquals(Requests.Outcome.SENDER_BUSY, requests.request("alice", "Carol").outcome());
        assertEquals(Requests.Outcome.RECIPIENT_BUSY, requests.request("Carol", "BOB").outcome());

        assertEquals(Requests.Outcome.CREATED, requests.request("Carol", "Dave").outcome());
        assertEquals(2, requests.size());
    }

    @Test
    void expiredRequestCannotBeAcceptedAndReleasesBothPlayers() {
        assertTrue(requests.request("Alice", "Bob").success());

        clock.addAndGet(60_000L);

        assertEquals(Requests.Outcome.NO_REQUEST, requests.accept("Bob").outcome());
        assertEquals(0, requests.size());
        assertTrue(requests.request("Carol", "Bob").success());
        assertTrue(requests.request("Alice", "Dave").success());
    }

    @Test
    void onlyRecipientCanAcceptAndRequestIsConsumedOnce() {
        assertTrue(requests.request("Alice", "Bob").success());

        assertEquals(Requests.Outcome.NO_REQUEST, requests.accept("Alice").outcome());
        assertEquals(Requests.Outcome.NO_REQUEST, requests.accept("Carol").outcome());

        Requests.Result accepted = requests.accept(" bOb ");
        assertEquals(Requests.Outcome.ACCEPTED, accepted.outcome());
        assertEquals("Alice", accepted.sender());
        assertEquals("Bob", accepted.recipient());

        assertEquals(Requests.Outcome.NO_REQUEST, requests.accept("Bob").outcome());
        assertEquals(0, requests.size());
        assertTrue(requests.request("Bob", "Carol").success());
        assertTrue(requests.request("Alice", "Dave").success());
    }

    @Test
    void onlyRecipientCanDenyAndRequestIsConsumedOnce() {
        assertTrue(requests.request("Alice", "Bob").success());

        assertEquals(Requests.Outcome.NO_REQUEST, requests.deny("Alice").outcome());
        assertEquals(Requests.Outcome.NO_REQUEST, requests.deny("Carol").outcome());

        Requests.Result denied = requests.deny("BOB");
        assertEquals(Requests.Outcome.DENIED, denied.outcome());
        assertEquals("Alice", denied.sender());
        assertEquals("Bob", denied.recipient());

        assertEquals(Requests.Outcome.NO_REQUEST, requests.deny("Bob").outcome());
    }

    @Test
    void onlySenderCanCancelAndRequestIsConsumedOnce() {
        assertTrue(requests.request("Alice", "Bob").success());

        assertEquals(Requests.Outcome.NO_REQUEST, requests.cancel("Bob").outcome());
        assertEquals(Requests.Outcome.NO_REQUEST, requests.cancel("Carol").outcome());

        Requests.Result cancelled = requests.cancel(" alice ");
        assertEquals(Requests.Outcome.CANCELLED, cancelled.outcome());
        assertEquals("Alice", cancelled.sender());
        assertEquals("Bob", cancelled.recipient());

        assertEquals(Requests.Outcome.NO_REQUEST, requests.cancel("Alice").outcome());
    }

    @Test
    void normalRequestMovesTheSenderToTheRecipient() {
        Requests.Result created = requests.request("Alice", "Bob");
        assertEquals(Requests.Direction.TO_RECIPIENT, created.direction());

        Requests.Result accepted = requests.accept("Bob");
        assertEquals(Requests.Outcome.ACCEPTED, accepted.outcome());
        assertEquals(Requests.Direction.TO_RECIPIENT, accepted.direction());
        assertEquals("Alice", accepted.sender());
        assertEquals("Bob", accepted.recipient());
    }

    @Test
    void tpahereRequestMovesTheRecipientToTheSender() {
        Requests.Result created = requests.requestHere("Alice", "Bob");
        assertEquals(Requests.Outcome.CREATED, created.outcome());
        assertEquals(Requests.Direction.TO_SENDER, created.direction());

        Requests.Result accepted = requests.accept("bob");
        assertEquals(Requests.Outcome.ACCEPTED, accepted.outcome());
        assertEquals(Requests.Direction.TO_SENDER, accepted.direction());
        assertEquals("Alice", accepted.sender());
        assertEquals("Bob", accepted.recipient());
    }

    @Test
    void cancellingATpahereRequestKeepsItsDirection() {
        assertTrue(requests.requestHere("Alice", "Bob").success());

        Requests.Result cancelled = requests.cancel("alice");

        assertEquals(Requests.Outcome.CANCELLED, cancelled.outcome());
        assertEquals(Requests.Direction.TO_SENDER, cancelled.direction());
        assertEquals("Alice", cancelled.sender());
        assertEquals("Bob", cancelled.recipient());
        assertEquals(0, requests.size());
    }

    @Test
    void acceptingWithTheWrongDirectionKeepsTheRequest() {
        assertTrue(requests.requestHere("Alice", "Bob").success());

        Requests.Result wrong = requests.accept("Bob", Requests.Direction.TO_RECIPIENT);
        assertEquals(Requests.Outcome.WRONG_DIRECTION, wrong.outcome());
        assertFalse(wrong.success());
        assertEquals(1, requests.size());

        Requests.Result accepted = requests.accept("Bob", Requests.Direction.TO_SENDER);
        assertEquals(Requests.Outcome.ACCEPTED, accepted.outcome());
        assertEquals(Requests.Direction.TO_SENDER, accepted.direction());
        assertEquals(0, requests.size());
    }

    @Test
    void tpahereCancelDoesNotRemoveAnOrdinaryRequest() {
        assertTrue(requests.request("Alice", "Bob").success());

        Requests.Result wrong = requests.cancel("Alice", Requests.Direction.TO_SENDER);
        assertEquals(Requests.Outcome.WRONG_DIRECTION, wrong.outcome());
        assertEquals(1, requests.size());

        Requests.Result cancelled = requests.cancel("Alice", Requests.Direction.TO_RECIPIENT);
        assertEquals(Requests.Outcome.CANCELLED, cancelled.outcome());
        assertEquals(0, requests.size());
    }

    @Test
    void removeClearsRequestForEitherParticipant() {
        assertTrue(requests.request("Alice", "Bob").success());
        assertTrue(requests.remove(" alice "));
        assertEquals(0, requests.size());
        assertFalse(requests.remove("Alice"));

        assertTrue(requests.request("Alice", "Bob").success());
        assertTrue(requests.remove("Bob"));
        assertEquals(0, requests.size());
    }
}
