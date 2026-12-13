package io.github.brov3r.survivex.social;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the poll state and its argument rules without the game runtime.
 */
@DisplayName("Social poll state")
class PollTest {

    @Test
    @DisplayName("Counts one vote per account and rejects repeated votes")
    void countsOneVotePerAccount() {
        Poll poll = new Poll("  Keep the night rules?  ", 60, 1_000L);
        assertEquals("Keep the night rules?", poll.question());

        assertEquals(Poll.VoteResult.ACCEPTED, poll.vote("Alice", Poll.Choice.YES));
        assertEquals(Poll.VoteResult.ALREADY_VOTED, poll.vote("alice", Poll.Choice.NO));
        assertEquals(Poll.VoteResult.ACCEPTED, poll.vote("Bob", Poll.Choice.NO));
        assertEquals(Poll.VoteResult.ALREADY_VOTED, poll.vote("BOB", Poll.Choice.YES));

        assertEquals(1L, poll.yesCount());
        assertEquals(1L, poll.noCount());
        assertEquals(new Poll.Result("Keep the night rules?", 1L, 1L, 2L), poll.result());
        assertFalse(poll.isClosed());
    }

    @Test
    @DisplayName("Closes once at the deadline and keeps the final counts")
    void closesOnceAtTheDeadline() {
        Poll poll = new Poll("Keep the night rules?", 10, 5_000L);
        poll.vote("Alice", Poll.Choice.YES);

        assertEquals(1L, poll.remainingSeconds(14_999L));
        assertFalse(poll.isDue(14_999L));
        assertTrue(poll.isDue(15_000L));
        assertEquals(0L, poll.remainingSeconds(15_500L));

        Poll.Result first = poll.close();
        assertEquals(new Poll.Result("Keep the night rules?", 1L, 0L, 1L), first);
        assertTrue(poll.isClosed());
        assertEquals(first, poll.close());
        assertEquals(Poll.VoteResult.CLOSED, poll.vote("Bob", Poll.Choice.NO));
        assertEquals(0L, poll.remainingSeconds(15_500L));
    }

    @Test
    @DisplayName("Rejects blank voters and invalid poll definitions")
    void rejectsBlankVotersAndInvalidDefinitions() {
        Poll poll = new Poll("Keep the night rules?", 10, 0L);
        assertThrows(IllegalArgumentException.class, () -> poll.vote("   ", Poll.Choice.YES));
        assertThrows(NullPointerException.class, () -> poll.vote("Alice", null));

        assertThrows(IllegalArgumentException.class, () -> new Poll("hi", 10, 0L));
        assertThrows(IllegalArgumentException.class, () -> new Poll("Keep the night rules?", 9, 0L));
        assertThrows(IllegalArgumentException.class, () -> new Poll("Keep the night rules?", 86_401, 0L));
    }

    @Test
    @DisplayName("Parses strict vote arguments and the supported duration range")
    void parsesStrictArguments() {
        assertEquals(Optional.of(Poll.Choice.YES), Poll.parseChoice(" YES "));
        assertEquals(Optional.of(Poll.Choice.NO), Poll.parseChoice("No"));
        assertTrue(Poll.parseChoice("maybe").isEmpty());
        assertTrue(Poll.parseChoice(null).isEmpty());

        assertEquals(OptionalInt.of(10), Poll.parseSeconds("10"));
        assertEquals(OptionalInt.of(86_400), Poll.parseSeconds(" 86400 "));
        for (String value : new String[]{"9", "86401", "1.5", "", "ten", null}) {
            assertTrue(Poll.parseSeconds(value).isEmpty(), String.valueOf(value));
        }
    }

    @Test
    @DisplayName("Trims questions and enforces the accepted length")
    void trimsAndValidatesQuestions() {
        assertEquals("Night rules", Poll.normalizeQuestion("  Night rules  ").orElseThrow());
        assertTrue(Poll.normalizeQuestion(null).isEmpty());
        assertTrue(Poll.normalizeQuestion("  hi  ").isEmpty());
        assertTrue(Poll.normalizeQuestion("x".repeat(Poll.MAX_QUESTION_LENGTH + 1)).isEmpty());
        assertEquals(Poll.MAX_QUESTION_LENGTH,
                Poll.normalizeQuestion("x".repeat(Poll.MAX_QUESTION_LENGTH)).orElseThrow().length());
    }
}
