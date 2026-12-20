package io.github.brov3r.citizens.dialogue;

import com.avrix.api.utils.WorldDistanceUtils;
import io.github.brov3r.citizens.api.DialoguePage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Game-independent dialogue session state, pending action deduplication and consumed text tracking.
 * <p>
 * Sessions are keyed by connection and player identity so two participants can talk at the same
 * time without sharing state. The class never calls game code or providers.
 *
 * @param <C> connection type
 * @param <P> player type
 */
final class DialogueSessions<C, P> {

    static final long TIMEOUT_MILLIS = 60_000L;
    private static final long GREETING_WAIT_MILLIS = 12_000L;
    static final long VALIDATION_INTERVAL_MILLIS = 1_000L;
    static final long RECENT_CONSUMED_TTL_MILLIS = 15_000L;
    static final long START_THROTTLE_MILLIS = 500L;
    static final int MAX_RECENT_CONSUMED = 8;
    static final double RANGE_TILES = 4.0;

    /**
     * Kind of queued participant action.
     */
    enum ActionKind {
        /**
         * Starts a new dialogue with the target citizen.
         */
        START,
        /**
         * Selects one numbered option on the observed page.
         */
        CHOICE,
        /**
         * Submits free-form text for the observed input page.
         */
        INPUT,
        /**
         * Closes the active dialogue.
         */
        CLOSE,
        /**
         * Reports an ambiguous phrase match without invoking the provider.
         */
        AMBIGUOUS
    }

    private final LongSupplier clock;
    private final long timeoutMillis;
    private final Map<Key<C, P>, Session<C, P>> sessions = new LinkedHashMap<>();
    private final Map<Key<C, P>, Pending<C, P>> pending = new LinkedHashMap<>();
    private final Map<UUID, Set<Session<C, P>>> sessionsByNpc = new HashMap<>();
    private final Map<C, List<RecentConsumed>> recentConsumed = new IdentityHashMap<>();
    private final Map<Key<C, P>, Long> startAttempts = new HashMap<>();

    /**
     * Creates an empty session table using the supplied clock and the default timeout.
     *
     * @param clock millisecond clock used for timeouts and throttling
     */
    DialogueSessions(LongSupplier clock) {
        this(clock, TIMEOUT_MILLIS);
    }

    /**
     * Creates an empty session table using the supplied clock and session timeout.
     *
     * @param clock millisecond clock used for timeouts and throttling
     * @param timeoutMillis positive session inactivity timeout in milliseconds
     * @throws IllegalArgumentException if timeoutMillis is not positive
     */
    DialogueSessions(LongSupplier clock, long timeoutMillis) {
        this.clock = Objects.requireNonNull(clock, "clock");
        if (timeoutMillis <= 0L) {
            throw new IllegalArgumentException("Dialogue timeout must be positive: " + timeoutMillis);
        }
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * Finds a session for the exact connection and player identity.
     *
     * @param connection connection identity of the participant
     * @param player player identity of the participant
     * @return stored session, or null when absent
     */
    Session<C, P> find(C connection, P player) {
        if (connection == null || player == null) {
            return null;
        }
        return sessions.get(new Key<>(connection, player));
    }

    /**
     * Finds a non-expired session for the exact connection and player identity.
     *
     * @param connection connection identity of the participant
     * @param player player identity of the participant
     * @return active session, or null when absent or expired
     */
    Session<C, P> active(C connection, P player) {
        Session<C, P> session = find(connection, player);
        if (session == null || clock.getAsLong() >= session.expiresAtMillis) {
            return null;
        }
        return session;
    }

    /**
     * Checks whether the supplied session is still stored and not expired.
     *
     * @param session session to check, may be null
     * @return true when the session is current and active
     */
    boolean isActive(Session<C, P> session) {
        return session != null
                && sessions.get(session.key) == session
                && clock.getAsLong() < session.expiresAtMillis;
    }

    /**
     * Checks whether the session is still stored, regardless of expiration.
     *
     * @param session session to check, may be null
     * @return true when the session is current
     */
    boolean contains(Session<C, P> session) {
        return session != null && sessions.get(session.key) == session;
    }

    /**
     * Checks whether a pending action is bound to the current page identity of its session.
     *
     * @param session current session
     * @param action pending action to check
     * @return true when identity, NPC and observed page all match
     */
    boolean matchesPending(Session<C, P> session, Pending<C, P> action) {
        return session != null
                && action != null
                && sessions.get(session.key) == session
                && session.key.equals(action.key)
                && session.npcId.equals(action.npcId)
                && action.observedPage != null
                && action.observedPage == session.currentPage;
    }

    /**
     * Applies per-participant start throttling.
     *
     * @param connection connection identity of the participant
     * @param player player identity of the participant
     * @return true when a new public start attempt is allowed now
     */
    boolean allowStart(C connection, P player) {
        Key<C, P> key = new Key<>(connection, player);
        long now = clock.getAsLong();
        Long previous = startAttempts.get(key);
        if (previous != null && now - previous < START_THROTTLE_MILLIS) {
            return false;
        }
        startAttempts.put(key, now);
        return true;
    }

    /**
     * Stores a new active session with the configured inactivity timeout.
     *
     * @param connection connection identity of the participant
     * @param player player identity of the participant
     * @param npcId identifier of the citizen NPC
     * @param initialPage first page shown by the dialogue
     * @return created session
     */
    Session<C, P> start(C connection, P player, UUID npcId, DialoguePage initialPage) {
        return start(connection, player, npcId, initialPage, false);
    }

    Session<C, P> start(C connection, P player, UUID npcId, DialoguePage initialPage,
                        boolean unsolicited) {
        Key<C, P> key = new Key<>(connection, player);
        Session<C, P> session = new Session<>(key, Objects.requireNonNull(npcId, "npcId"),
                Objects.requireNonNull(initialPage, "initialPage"));
        long now = clock.getAsLong();
        session.lastActivityMillis = now;
        // A reply restores the normal inactivity timeout through touch().
        session.expiresAtMillis = now + (unsolicited
                ? Math.min(GREETING_WAIT_MILLIS, timeoutMillis) : timeoutMillis);
        session.nextValidationMillis = now + VALIDATION_INTERVAL_MILLIS;
        sessions.put(key, session);
        sessionsByNpc.computeIfAbsent(npcId, ignored -> new LinkedHashSet<>()).add(session);
        return session;
    }

    /**
     * Updates the current page and refreshes the timeout and validation schedule of a session.
     *
     * @param session session to update
     * @param nextPage next page to store
     * @return true when the session is still current, false otherwise
     */
    boolean touch(Session<C, P> session, DialoguePage nextPage) {
        if (!contains(session)) {
            return false;
        }
        long now = clock.getAsLong();
        session.currentPage = Objects.requireNonNull(nextPage, "nextPage");
        session.lastActivityMillis = now;
        session.expiresAtMillis = now + timeoutMillis;
        session.nextValidationMillis = now + VALIDATION_INTERVAL_MILLIS;
        Pending<C, P> queued = pending.get(session.key);
        if (queued != null && queued.observedPage != null && queued.observedPage != nextPage) {
            pending.remove(session.key);
        }
        return true;
    }

    /**
     * Marks a session busy so new pending actions are rejected while an action is in flight.
     *
     * @param session session to lock for one action
     * @return true when the session was current and idle
     */
    boolean begin(Session<C, P> session) {
        if (!contains(session) || session.busy) {
            return false;
        }
        session.busy = true;
        return true;
    }

    /**
     * Clears the busy flag of a current session.
     *
     * @param session session to unlock
     */
    void finish(Session<C, P> session) {
        if (contains(session)) {
            session.busy = false;
        }
    }

    /**
     * Removes a session and its pending action.
     *
     * @param session session to remove
     * @return removed session, or null when it was already absent
     */
    Session<C, P> end(Session<C, P> session) {
        if (!contains(session)) {
            return null;
        }
        sessions.remove(session.key);
        pending.remove(session.key);
        Set<Session<C, P>> byNpc = sessionsByNpc.get(session.npcId);
        if (byNpc != null) {
            byNpc.remove(session);
            if (byNpc.isEmpty()) {
                sessionsByNpc.remove(session.npcId);
            }
        }
        return session;
    }

    /**
     * Removes all expired sessions and prunes pending actions, throttling and consumed text history.
     *
     * @return sessions removed because their timeout elapsed
     */
    List<Session<C, P>> expire() {
        long now = clock.getAsLong();
        List<Session<C, P>> expired = new ArrayList<>();
        Iterator<Map.Entry<Key<C, P>, Session<C, P>>> iterator = sessions.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Key<C, P>, Session<C, P>> entry = iterator.next();
            Session<C, P> session = entry.getValue();
            if (now < session.expiresAtMillis) {
                continue;
            }
            iterator.remove();
            Pending<C, P> queued = pending.get(entry.getKey());
            if (queued != null && queued.kind != ActionKind.START) {
                pending.remove(entry.getKey());
            }
            Set<Session<C, P>> byNpc = sessionsByNpc.get(session.npcId);
            if (byNpc != null) {
                byNpc.remove(session);
                if (byNpc.isEmpty()) {
                    sessionsByNpc.remove(session.npcId);
                }
            }
            expired.add(session);
        }
        pruneStartAttempts(now);
        pruneRecentConsumed(now);
        return expired;
    }

    /**
     * Selects a bounded number of idle sessions whose periodic revalidation is due.
     *
     * @param limit maximum number of sessions returned in one tick
     * @return sessions due for validation
     */
    List<Session<C, P>> claimValidationDue(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        long now = clock.getAsLong();
        List<Session<C, P>> due = new ArrayList<>();
        for (Session<C, P> session : sessions.values()) {
            if (due.size() >= limit) {
                break;
            }
            if (!session.busy && now >= session.nextValidationMillis) {
                session.nextValidationMillis = now + VALIDATION_INTERVAL_MILLIS;
                due.add(session);
            }
        }
        return due;
    }

    /**
     * Queues one pending action for a participant, preserving one pending action per participant.
     *
     * @param connection connection identity of the participant
     * @param player player identity of the participant
     * @param npcId identifier of the citizen NPC
     * @param observedPage page identity observed during synchronous classification, or null for start
     * @param kind kind of queued action
     * @param choice one-based choice index for choice actions
     * @param input free-form input text for input actions
     * @return stored pending action, or null when the session is busy
     */
    Pending<C, P> enqueue(C connection, P player, UUID npcId, DialoguePage observedPage,
                          ActionKind kind, int choice, String input) {
        Key<C, P> key = new Key<>(connection, player);
        Session<C, P> session = sessions.get(key);
        if (session != null && session.busy) {
            return null;
        }
        if (session != null && observedPage != null && observedPage != session.currentPage) {
            return null;
        }
        Pending<C, P> existing = pending.get(key);
        if (existing != null && existing.observedPage != null
                && (session == null || existing.observedPage != session.currentPage)) {
            pending.remove(key);
            existing = null;
        }
        if (existing != null) {
            if (observedPage != null && existing.observedPage == observedPage) {
                return existing;
            }
            if (observedPage == null && existing.observedPage == null
                    && existing.kind == kind && existing.npcId.equals(npcId)) {
                return existing;
            }
        }
        Pending<C, P> created = new Pending<>(key, Objects.requireNonNull(npcId, "npcId"),
                observedPage, Objects.requireNonNull(kind, "kind"), choice,
                input == null ? "" : input, clock.getAsLong());
        pending.put(key, created);
        return created;
    }

    /**
     * Removes and returns the oldest pending actions up to the supplied limit.
     *
     * @param limit maximum number of pending actions to drain
     * @return pending actions in insertion order
     */
    List<Pending<C, P>> pollPending(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<Pending<C, P>> drained = new ArrayList<>();
        Iterator<Map.Entry<Key<C, P>, Pending<C, P>>> iterator = pending.entrySet().iterator();
        while (iterator.hasNext() && drained.size() < limit) {
            drained.add(iterator.next().getValue());
            iterator.remove();
        }
        return drained;
    }

    /**
     * Returns the currently stored pending action for a participant.
     *
     * @param connection connection identity of the participant
     * @param player player identity of the participant
     * @return pending action, or null when none is stored
     */
    Pending<C, P> pending(C connection, P player) {
        if (connection == null || player == null) {
            return null;
        }
        return pending.get(new Key<>(connection, player));
    }

    /**
     * Returns the number of stored pending actions, used by tests and diagnostics.
     *
     * @return number of pending actions across all participants
     */
    int pendingCount() {
        return pending.size();
    }

    /**
     * Lists non-expired sessions owned by a connection without exposing other participants.
     *
     * @param connection connection identity
     * @return active sessions for the connection
     */
    List<Session<C, P>> activeForConnection(C connection) {
        if (connection == null) {
            return List.of();
        }
        long now = clock.getAsLong();
        List<Session<C, P>> result = new ArrayList<>();
        for (Session<C, P> session : sessions.values()) {
            if (session.key.connection == connection && now < session.expiresAtMillis) {
                result.add(session);
            }
        }
        return result;
    }

    /**
     * Removes every session, pending action, throttle entry and reply cache of a connection.
     *
     * @param connection connection identity whose state is removed
     * @return removed sessions
     */
    List<Session<C, P>> removeByConnection(C connection) {
        if (connection == null) {
            return List.of();
        }
        List<Session<C, P>> removed = new ArrayList<>();
        Iterator<Map.Entry<Key<C, P>, Session<C, P>>> iterator = sessions.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Key<C, P>, Session<C, P>> entry = iterator.next();
            if (entry.getKey().connection != connection) {
                continue;
            }
            Session<C, P> session = entry.getValue();
            iterator.remove();
            pending.remove(entry.getKey());
            Set<Session<C, P>> byNpc = sessionsByNpc.get(session.npcId);
            if (byNpc != null) {
                byNpc.remove(session);
                if (byNpc.isEmpty()) {
                    sessionsByNpc.remove(session.npcId);
                }
            }
            removed.add(session);
        }
        pending.keySet().removeIf(key -> key.connection == connection);
        startAttempts.keySet().removeIf(key -> key.connection == connection);
        recentConsumed.remove(connection);
        return removed;
    }

    /**
     * Removes every session, pending action, throttle entry and reply cache.
     *
     * @return removed sessions
     */
    List<Session<C, P>> removeAll() {
        List<Session<C, P>> removed = new ArrayList<>(sessions.values());
        sessions.clear();
        pending.clear();
        sessionsByNpc.clear();
        recentConsumed.clear();
        startAttempts.clear();
        return removed;
    }

    /**
     * Checks whether a participant and citizen are both free for an unsolicited greeting start.
     * <p>
     * The check requires no stored session and no pending action for the exact connection and
     * player identity, no active session for the citizen, and no pending start action targeting
     * the citizen.
     *
     * @param connection connection identity of the greeted player
     * @param player player identity of the greeted player
     * @param npcId identifier of the citizen to greet
     * @return true when the greeting can start without replacing or racing existing dialogue state
     */
    boolean availableForGreeting(C connection, P player, UUID npcId) {
        if (connection == null || player == null || npcId == null) {
            return false;
        }
        Key<C, P> key = new Key<>(connection, player);
        if (sessions.containsKey(key) || pending.containsKey(key)) {
            return false;
        }
        if (hasActiveSession(npcId)) {
            return false;
        }
        for (Pending<C, P> queued : pending.values()) {
            if (queued.kind == ActionKind.START && npcId.equals(queued.npcId)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Lists non-expired sessions targeting the given citizen.
     *
     * @param npcId identifier of the citizen, may be null
     * @return active sessions for the citizen in insertion order
     */
    List<Session<C, P>> activeForNpc(UUID npcId) {
        if (npcId == null) {
            return List.of();
        }
        Set<Session<C, P>> byNpc = sessionsByNpc.get(npcId);
        if (byNpc == null || byNpc.isEmpty()) {
            return List.of();
        }
        long now = clock.getAsLong();
        List<Session<C, P>> result = new ArrayList<>();
        for (Session<C, P> session : byNpc) {
            if (now < session.expiresAtMillis) {
                result.add(session);
            }
        }
        return result;
    }

    /**
     * Checks whether at least one non-expired session targets the given citizen.
     *
     * @param npcId identifier of the citizen, may be null
     * @return true when any participant currently has an active dialogue with the citizen
     */
    boolean hasActiveSession(UUID npcId) {
        if (npcId == null) {
            return false;
        }
        Set<Session<C, P>> byNpc = sessionsByNpc.get(npcId);
        if (byNpc == null) {
            return false;
        }
        long now = clock.getAsLong();
        for (Session<C, P> session : byNpc) {
            if (now < session.expiresAtMillis) {
                return true;
            }
        }
        return false;
    }

    /**
     * Remembers a consumed incoming player answer for brief radio duplicate filtering.
     *
     * @param connection connection identity that sent the consumed chat text
     * @param text trimmed incoming player chat text that was consumed
     */
    void recordConsumed(C connection, String text) {
        if (connection == null || text == null || text.isBlank()) {
            return;
        }
        long now = clock.getAsLong();
        List<RecentConsumed> consumed = recentConsumed.computeIfAbsent(connection,
                ignored -> new ArrayList<>());
        pruneConsumed(consumed, now);
        String normalized = text.strip();
        consumed.removeIf(entry -> entry.text.equalsIgnoreCase(normalized));
        consumed.add(new RecentConsumed(normalized, now + RECENT_CONSUMED_TTL_MILLIS));
        while (consumed.size() > MAX_RECENT_CONSUMED) {
            consumed.remove(0);
        }
    }

    /**
     * Checks whether text duplicates a briefly remembered consumed chat answer.
     *
     * @param connection connection identity to inspect
     * @param text candidate radio message text
     * @return true when the text duplicates a non-expired consumed answer
     */
    boolean isRecentlyConsumed(C connection, String text) {
        if (connection == null || text == null) {
            return false;
        }
        List<RecentConsumed> consumed = recentConsumed.get(connection);
        if (consumed == null) {
            return false;
        }
        long now = clock.getAsLong();
        pruneConsumed(consumed, now);
        if (consumed.isEmpty()) {
            recentConsumed.remove(connection);
            return false;
        }
        String normalized = text.strip();
        for (RecentConsumed entry : consumed) {
            if (entry.text.equalsIgnoreCase(normalized)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether player and citizen are on the same floor and within four tiles.
     *
     * @param playerX player x coordinate
     * @param playerY player y coordinate
     * @param playerZ player floor level
     * @param npcX citizen x coordinate
     * @param npcY citizen y coordinate
     * @param npcZ citizen floor level
     * @return true when both share a floor and their horizontal distance is at most four tiles
     */
    static boolean withinRange(float playerX, float playerY, int playerZ,
                               float npcX, float npcY, int npcZ) {
        return withinRange(playerX, playerY, playerZ, npcX, npcY, npcZ, RANGE_TILES);
    }

    /**
     * Checks whether player and citizen are on the same floor and within the given range.
     *
     * @param playerX player x coordinate
     * @param playerY player y coordinate
     * @param playerZ player floor level
     * @param npcX citizen x coordinate
     * @param npcY citizen y coordinate
     * @param npcZ citizen floor level
     * @param range maximum horizontal distance in tiles, must be positive
     * @return true when both share a floor and their horizontal distance is at most range
     */
    static boolean withinRange(float playerX, float playerY, int playerZ,
                               float npcX, float npcY, int npcZ, double range) {
        if (playerZ != npcZ) {
            return false;
        }
        if (!Float.isFinite(playerX) || !Float.isFinite(playerY)
                || !Float.isFinite(npcX) || !Float.isFinite(npcY)) {
            return false;
        }
        if (!Double.isFinite(range) || range <= 0.0) {
            return false;
        }
        float floatRange = (float) range;
        if ((double) floatRange == range) {
            return WorldDistanceUtils.isWithinRadius(playerX, playerY, npcX, npcY, floatRange);
        }
        double dx = (double) npcX - (double) playerX;
        double dy = (double) npcY - (double) playerY;
        return dx * dx + dy * dy <= range * range;
    }

    private void pruneStartAttempts(long now) {
        startAttempts.values().removeIf(previous -> now - previous > START_THROTTLE_MILLIS * 2L);
    }

    private void pruneRecentConsumed(long now) {
        Iterator<Map.Entry<C, List<RecentConsumed>>> iterator = recentConsumed.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<C, List<RecentConsumed>> entry = iterator.next();
            pruneConsumed(entry.getValue(), now);
            if (entry.getValue().isEmpty()) {
                iterator.remove();
            }
        }
    }

    private static void pruneConsumed(List<RecentConsumed> consumed, long now) {
        consumed.removeIf(entry -> now >= entry.expiresAtMillis);
    }

    /**
     * Identity-based participant key.
     *
     * @param <C> connection type
     * @param <P> player type
     */
    static final class Key<C, P> {
        private final C connection;
        private final P player;

        private Key(C connection, P player) {
            this.connection = connection;
            this.player = player;
        }

        C connection() {
            return connection;
        }

        P player() {
            return player;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Key<?, ?> key)) {
                return false;
            }
            return connection == key.connection && player == key.player;
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(connection) + System.identityHashCode(player);
        }
    }

    /**
     * Stored dialogue session bound to one participant and one citizen NPC.
     *
     * @param <C> connection type
     * @param <P> player type
     */
    static final class Session<C, P> {
        private final Key<C, P> key;
        private final UUID npcId;
        private volatile DialoguePage currentPage;
        private volatile long lastActivityMillis;
        private volatile long expiresAtMillis;
        private volatile long nextValidationMillis;
        private volatile boolean busy;

        private Session(Key<C, P> key, UUID npcId, DialoguePage currentPage) {
            this.key = key;
            this.npcId = npcId;
            this.currentPage = currentPage;
        }

        Key<C, P> key() {
            return key;
        }

        UUID npcId() {
            return npcId;
        }

        DialoguePage currentPage() {
            return currentPage;
        }

        long lastActivityMillis() {
            return lastActivityMillis;
        }

        long expiresAtMillis() {
            return expiresAtMillis;
        }

        boolean busy() {
            return busy;
        }
    }

    /**
     * Pending participant action bound to an observed page identity.
     *
     * @param <C> connection type
     * @param <P> player type
     */
    static final class Pending<C, P> {
        private final Key<C, P> key;
        private final UUID npcId;
        private final DialoguePage observedPage;
        private final ActionKind kind;
        private final int choice;
        private final String input;
        private final long createdAtMillis;

        private Pending(Key<C, P> key, UUID npcId, DialoguePage observedPage, ActionKind kind,
                        int choice, String input, long createdAtMillis) {
            this.key = key;
            this.npcId = npcId;
            this.observedPage = observedPage;
            this.kind = kind;
            this.choice = choice;
            this.input = input;
            this.createdAtMillis = createdAtMillis;
        }

        Key<C, P> key() {
            return key;
        }

        UUID npcId() {
            return npcId;
        }

        DialoguePage observedPage() {
            return observedPage;
        }

        ActionKind kind() {
            return kind;
        }

        int choice() {
            return choice;
        }

        String input() {
            return input;
        }

        long createdAtMillis() {
            return createdAtMillis;
        }
    }

    private static final class RecentConsumed {
        private final String text;
        private final long expiresAtMillis;

        private RecentConsumed(String text, long expiresAtMillis) {
            this.text = text;
            this.expiresAtMillis = expiresAtMillis;
        }
    }
}
