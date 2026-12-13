package io.github.brov3r.survivex.social;

import io.github.brov3r.survivex.player.Accounts;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Runtime state of one yes/no poll with a fixed deadline.
 * <p>
 * Votes are keyed by the shared account key, so one account can vote only once even when several
 * command spellings or player slots are used. The deadline is evaluated against a caller-supplied
 * clock, which keeps the state independent from the game runtime and easy to test.
 */
final class Poll {

    /**
     * Shortest accepted poll duration in seconds.
     */
    static final int MIN_SECONDS = 10;

    /**
     * Longest accepted poll duration in seconds.
     */
    static final int MAX_SECONDS = 86_400;

    /**
     * Shortest accepted poll question after trimming.
     */
    static final int MIN_QUESTION_LENGTH = 3;

    /**
     * Longest accepted poll question after trimming.
     */
    static final int MAX_QUESTION_LENGTH = 200;

    private final String question;
    private final long closesAtMillis;
    private final Map<String, Choice> votes = new HashMap<>();
    private volatile boolean closed;

    /**
     * Creates a poll that is open until the supplied duration elapses.
     *
     * @param question  poll question, trimmed and length-checked
     * @param seconds   duration in seconds inside the supported range
     * @param nowMillis creation time in epoch milliseconds
     * @throws IllegalArgumentException if the question or the duration is outside the accepted range
     */
    Poll(String question, int seconds, long nowMillis) {
        this.question = normalizeQuestion(question)
                .orElseThrow(() -> new IllegalArgumentException("Poll question has an invalid length"));
        if (seconds < MIN_SECONDS || seconds > MAX_SECONDS) {
            throw new IllegalArgumentException("Poll duration is outside the supported range");
        }
        this.closesAtMillis = nowMillis + seconds * 1000L;
    }

    /**
     * Returns the trimmed poll question.
     *
     * @return poll question
     */
    String question() {
        return question;
    }

    /**
     * Reports whether the poll was closed for voting.
     *
     * @return {@code true} after an explicit close
     */
    boolean isClosed() {
        return closed;
    }

    /**
     * Checks whether the deadline has been reached and the poll is still open.
     *
     * @param nowMillis current time in epoch milliseconds
     * @return {@code true} when the poll should be closed automatically
     */
    boolean isDue(long nowMillis) {
        return !closed && nowMillis >= closesAtMillis;
    }

    /**
     * Returns the whole seconds left until the deadline, rounded up.
     *
     * @param nowMillis current time in epoch milliseconds
     * @return remaining seconds, or zero when the deadline passed or the poll is closed
     */
    long remainingSeconds(long nowMillis) {
        if (closed) {
            return 0L;
        }
        long remaining = closesAtMillis - nowMillis;
        return remaining <= 0L ? 0L : (remaining + 999L) / 1000L;
    }

    /**
     * Records one vote for an account.
     *
     * @param account account name reported by the voter
     * @param choice  selected option
     * @return outcome of the attempt
     * @throws NullPointerException     if the choice is {@code null}
     * @throws IllegalArgumentException if the account name is blank
     */
    synchronized VoteResult vote(String account, Choice choice) {
        Objects.requireNonNull(choice, "Vote choice cannot be null");
        String key = Accounts.key(account);
        if (key == null) {
            throw new IllegalArgumentException("Voting account cannot be blank");
        }
        if (closed) {
            return VoteResult.CLOSED;
        }
        if (votes.containsKey(key)) {
            return VoteResult.ALREADY_VOTED;
        }
        votes.put(key, choice);
        return VoteResult.ACCEPTED;
    }

    /**
     * Returns the number of yes votes.
     *
     * @return yes vote count
     */
    synchronized long yesCount() {
        return count(Choice.YES);
    }

    /**
     * Returns the number of no votes.
     *
     * @return no vote count
     */
    synchronized long noCount() {
        return count(Choice.NO);
    }

    /**
     * Closes the poll permanently and returns its final counts.
     * <p>
     * Repeated calls return the same counts and never reopen the poll.
     *
     * @return immutable final result
     */
    synchronized Result close() {
        closed = true;
        return result();
    }

    /**
     * Returns the current counts without closing the poll.
     *
     * @return immutable snapshot of the current counts
     */
    synchronized Result result() {
        return new Result(question, count(Choice.YES), count(Choice.NO), votes.size());
    }

    private long count(Choice choice) {
        return votes.values().stream().filter(value -> value == choice).count();
    }

    /**
     * Parses a strict {@code yes} or {@code no} vote argument.
     *
     * @param raw raw command argument, may be {@code null}
     * @return parsed choice, or empty for any other value
     */
    static Optional<Choice> parseChoice(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "yes" -> Optional.of(Choice.YES);
            case "no" -> Optional.of(Choice.NO);
            default -> Optional.empty();
        };
    }

    /**
     * Parses a whole number of seconds inside the supported poll duration range.
     *
     * @param raw raw command argument, may be {@code null}
     * @return parsed duration, or empty when the value is not a whole number in range
     */
    static OptionalInt parseSeconds(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty() || !value.chars().allMatch(Character::isDigit)) {
            return OptionalInt.empty();
        }
        try {
            int seconds = Integer.parseInt(value);
            return seconds >= MIN_SECONDS && seconds <= MAX_SECONDS
                    ? OptionalInt.of(seconds) : OptionalInt.empty();
        } catch (NumberFormatException overflow) {
            return OptionalInt.empty();
        }
    }

    /**
     * Trims a poll question and checks its length.
     *
     * @param raw raw question text, may be {@code null}
     * @return trimmed question, or empty when it is outside the accepted range
     */
    static Optional<String> normalizeQuestion(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String question = raw.strip();
        if (question.length() < MIN_QUESTION_LENGTH || question.length() > MAX_QUESTION_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(question);
    }

    /**
     * Supported vote options.
     */
    enum Choice {
        /**
         * Positive vote.
         */
        YES,

        /**
         * Negative vote.
         */
        NO
    }

    /**
     * Outcome of a vote attempt.
     */
    enum VoteResult {
        /**
         * The vote was recorded.
         */
        ACCEPTED,

        /**
         * The account already voted in this poll.
         */
        ALREADY_VOTED,

        /**
         * The poll was already closed.
         */
        CLOSED
    }

    /**
     * Immutable snapshot of poll counts.
     *
     * @param question poll question
     * @param yes      number of yes votes
     * @param no       number of no votes
     * @param total    total number of votes
     */
    record Result(String question, long yes, long no, long total) {
    }
}
