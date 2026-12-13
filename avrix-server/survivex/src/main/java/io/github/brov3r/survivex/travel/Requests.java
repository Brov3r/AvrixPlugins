package io.github.brov3r.survivex.travel;

import io.github.brov3r.survivex.player.Accounts;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Tracks outstanding teleport requests between players.
 * <p>
 * A player may take part in at most one request, either as its sender or as its recipient, so a
 * new request is rejected while any side is busy. Each request also records which side travels:
 * a regular request moves the sender to the recipient, while a call-here request moves the
 * recipient to the sender. Usernames are matched ignoring case and surrounding whitespace.
 * Requests expire after a fixed lifetime and are consumed exactly once by the first valid accept,
 * deny or cancel call. The store is not thread-safe and is intended for the server game thread.
 */
final class Requests {

    private static final long MIN_TTL_SECONDS = 1L;
    private static final long MAX_TTL_SECONDS = 86_400L;

    private final int ttlSeconds;
    private final long ttlMillis;
    private final LongSupplier nowMillis;
    private final Map<String, Pending> bySender = new HashMap<>();
    private final Map<String, Pending> byRecipient = new HashMap<>();

    /**
     * Creates a request store that uses the system clock.
     *
     * @param ttlSeconds lifetime of a request in seconds, clamped to the range 1-86400
     */
    Requests(long ttlSeconds) {
        this(ttlSeconds, System::currentTimeMillis);
    }

    /**
     * Creates a request store with an injectable time source.
     *
     * @param ttlSeconds lifetime of a request in seconds, clamped to the range 1-86400
     * @param nowMillis source of the current time in epoch milliseconds
     * @throws NullPointerException if {@code nowMillis} is null
     */
    Requests(long ttlSeconds, LongSupplier nowMillis) {
        long seconds = Math.max(MIN_TTL_SECONDS, Math.min(MAX_TTL_SECONDS, ttlSeconds));
        this.ttlSeconds = (int) seconds;
        this.ttlMillis = seconds * 1000L;
        this.nowMillis = Objects.requireNonNull(nowMillis, "Time source cannot be null");
    }

    /**
     * Stores a request from one player to another.
     * <p>
     * The request is rejected when both names identify the same player or when either player is
     * already involved in an outstanding request.
     *
     * @param sender    username of the requesting player
     * @param recipient username of the receiving player
     * @return outcome containing the stored request or the reason it was rejected
     * @throws IllegalArgumentException if a username is null or blank
     */
    Result request(String sender, String recipient) {
        return request(sender, recipient, Direction.TO_RECIPIENT);
    }

    /**
     * Stores a request that moves the recipient to the sender after it is accepted.
     *
     * @param sender    username of the requesting player
     * @param recipient username of the player who has to travel
     * @return outcome containing the stored request or the reason it was rejected
     * @throws IllegalArgumentException if a username is null or blank
     */
    Result requestHere(String sender, String recipient) {
        return request(sender, recipient, Direction.TO_SENDER);
    }

    private Result request(String sender, String recipient, Direction direction) {
        String senderName = displayName(sender);
        String recipientName = displayName(recipient);
        String senderKey = normalize(senderName);
        String recipientKey = normalize(recipientName);

        long now = nowMillis.getAsLong();
        purgeExpired(now);

        if (senderKey.equals(recipientKey)) {
            return new Result(Outcome.SELF, senderName, recipientName, direction);
        }
        if (involved(senderKey)) {
            return new Result(Outcome.SENDER_BUSY, senderName, recipientName, direction);
        }
        if (involved(recipientKey)) {
            return new Result(Outcome.RECIPIENT_BUSY, senderName, recipientName, direction);
        }

        Pending pending = new Pending(senderName, recipientName, now + ttlMillis, direction);
        bySender.put(senderKey, pending);
        byRecipient.put(recipientKey, pending);
        return new Result(Outcome.CREATED, senderName, recipientName, direction);
    }

    /**
     * Accepts the request addressed to the given player.
     *
     * @param recipient username of the player answering the request
     * @return outcome containing the accepted request, or {@link Outcome#NO_REQUEST}
     * @throws IllegalArgumentException if {@code recipient} is null or blank
     */
    Result accept(String recipient) {
        return answer(recipient, Outcome.ACCEPTED);
    }

    /**
     * Accepts the request addressed to the given player only when it travels in the given direction.
     * <p>
     * A direction mismatch leaves the stored request untouched so the player can still answer it
     * with the matching command.
     *
     * @param recipient  username of the player answering the request
     * @param expected   direction the answering command consents to
     * @return outcome containing the accepted request, or {@link Outcome#NO_REQUEST}
     * @throws IllegalArgumentException if {@code recipient} is null or blank
     * @throws NullPointerException     if {@code expected} is null
     */
    Result accept(String recipient, Direction expected) {
        Objects.requireNonNull(expected, "Direction cannot be null");
        return answer(recipient, expected);
    }

    /**
     * Denies the request addressed to the given player.
     *
     * @param recipient username of the player answering the request
     * @return outcome containing the denied request, or {@link Outcome#NO_REQUEST}
     * @throws IllegalArgumentException if {@code recipient} is null or blank
     */
    Result deny(String recipient) {
        return answer(recipient, Outcome.DENIED);
    }

    /**
     * Cancels the request sent by the given player.
     *
     * @param sender username of the player cancelling the request
     * @return outcome containing the cancelled request, or {@link Outcome#NO_REQUEST}
     * @throws IllegalArgumentException if {@code sender} is null or blank
     */
    Result cancel(String sender) {
        return cancel(sender, null);
    }

    /**
     * Cancels the request sent by the given player only when it travels in the given direction.
     * <p>
     * A direction mismatch leaves the stored request untouched so the other command can still
     * cancel it.
     *
     * @param sender   username of the player cancelling the request
     * @param expected direction the cancelling command operates on, or {@code null} for either
     * @return outcome containing the cancelled request, or {@link Outcome#NO_REQUEST}
     * @throws IllegalArgumentException if {@code sender} is null or blank
     */
    Result cancel(String sender, Direction expected) {
        String senderName = displayName(sender);
        purgeExpired();

        Pending pending = bySender.get(normalize(senderName));
        if (pending == null) {
            return new Result(Outcome.NO_REQUEST, null, null, null);
        }
        if (expected != null && pending.direction() != expected) {
            return new Result(Outcome.WRONG_DIRECTION, pending.sender(), pending.recipient(),
                    pending.direction());
        }

        remove(pending);
        return new Result(Outcome.CANCELLED, pending.sender(), pending.recipient(), pending.direction());
    }

    /**
     * Removes any request involving the given player.
     * <p>
     * Used when a player disconnects so the other participant is not left with a stale request.
     *
     * @param username username of the player leaving the server
     * @return {@code true} if a request was removed
     * @throws IllegalArgumentException if {@code username} is null or blank
     */
    boolean remove(String username) {
        String key = normalize(displayName(username));
        purgeExpired();

        Pending pending = bySender.get(key);
        if (pending == null) {
            pending = byRecipient.get(key);
        }
        if (pending == null) {
            return false;
        }

        remove(pending);
        return true;
    }

    /**
     * Returns the number of outstanding requests, discarding expired entries first.
     *
     * @return number of active requests
     */
    int size() {
        purgeExpired();
        return bySender.size();
    }

    /**
     * Returns the effective request lifetime after configuration clamping.
     *
     * @return lifetime in seconds
     */
    int seconds() {
        return ttlSeconds;
    }

    private Result answer(String recipient, Outcome outcome) {
        String recipientName = displayName(recipient);
        purgeExpired();

        Pending pending = byRecipient.get(normalize(recipientName));
        if (pending == null) {
            return new Result(Outcome.NO_REQUEST, null, null, null);
        }

        remove(pending);
        return new Result(outcome, pending.sender(), pending.recipient(), pending.direction());
    }

    private Result answer(String recipient, Direction expected) {
        String recipientName = displayName(recipient);
        purgeExpired();

        Pending pending = byRecipient.get(normalize(recipientName));
        if (pending == null) {
            return new Result(Outcome.NO_REQUEST, null, null, null);
        }
        if (pending.direction() != expected) {
            return new Result(Outcome.WRONG_DIRECTION, pending.sender(), pending.recipient(),
                    pending.direction());
        }

        remove(pending);
        return new Result(Outcome.ACCEPTED, pending.sender(), pending.recipient(), pending.direction());
    }

    private void remove(Pending pending) {
        bySender.remove(normalize(pending.sender()));
        byRecipient.remove(normalize(pending.recipient()));
    }

    private boolean involved(String key) {
        return bySender.containsKey(key) || byRecipient.containsKey(key);
    }

    private void purgeExpired() {
        purgeExpired(nowMillis.getAsLong());
    }

    private void purgeExpired(long now) {
        Iterator<Pending> iterator = bySender.values().iterator();
        while (iterator.hasNext()) {
            Pending pending = iterator.next();
            if (pending.expiresAt() <= now) {
                iterator.remove();
                byRecipient.remove(normalize(pending.recipient()));
            }
        }
    }

    private static String displayName(String username) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Username cannot be blank");
        }
        return username.strip();
    }

    private static String normalize(String username) {
        return Accounts.key(username);
    }

    /**
     * Direction of the move performed when a request is accepted.
     */
    enum Direction {
        /**
         * The sender travels to the recipient.
         */
        TO_RECIPIENT,

        /**
         * The recipient travels to the sender.
         */
        TO_SENDER
    }

    /**
     * Stored request with its absolute expiry time and travel direction.
     *
     * @param sender     display name of the requesting player
     * @param recipient  display name of the receiving player
     * @param expiresAt  epoch millisecond time at which the request becomes invalid
     * @param direction  direction of the move performed on acceptance
     */
    private record Pending(String sender, String recipient, long expiresAt, Direction direction) {
    }

    /**
     * Kind of result produced by a request operation.
     */
    enum Outcome {
        /**
         * A new request was stored.
         */
        CREATED,

        /**
         * The recipient accepted the request.
         */
        ACCEPTED,

        /**
         * The recipient denied the request.
         */
        DENIED,

        /**
         * The sender cancelled the request.
         */
        CANCELLED,

        /**
         * The stored request travels in the other direction than the command consents to.
         */
        WRONG_DIRECTION,

        /**
         * A player cannot request a teleport to themselves.
         */
        SELF,

        /**
         * The sender already takes part in another request.
         */
        SENDER_BUSY,

        /**
         * The recipient already takes part in another request.
         */
        RECIPIENT_BUSY,

        /**
         * No outstanding request exists for the requested player and operation.
         */
        NO_REQUEST
    }

    /**
     * Outcome of a request operation.
     *
     * @param outcome   result kind
     * @param sender    requester username, or {@code null} when no request exists
     * @param recipient recipient username, or {@code null} when no request exists
     * @param direction travel direction of the stored request, or {@code null} when none exists
     */
    record Result(Outcome outcome, String sender, String recipient, Direction direction) {

        /**
         * Reports whether the operation changed the stored request state.
         *
         * @return {@code true} for a created, accepted, denied or cancelled request
         */
        boolean success() {
            return switch (outcome) {
                case CREATED, ACCEPTED, DENIED, CANCELLED -> true;
                default -> false;
            };
        }
    }
}
