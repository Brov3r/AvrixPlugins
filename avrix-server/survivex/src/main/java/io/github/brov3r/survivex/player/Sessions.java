package io.github.brov3r.survivex.player;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Tracks cumulative online time and the current login segment of an account.
 * <p>
 * Every account has at most one running segment regardless of how many slots or connections
 * report the same account, so duplicate connection notifications are not counted twice.
 * {@link #checkpoint()} moves the elapsed part of a running segment into the stored totals,
 * which keeps a live session counted without losing time between checkpoints.
 * <p>
 * A session also remembers the kill and death totals that were already stored when the first slot
 * connected, so the counters gained since that login can be reported without counting earlier
 * activity. Releasing a slot keeps the segment alive until the last slot disconnects; a later
 * connection starts a new session with a new baseline.
 */
final class Sessions {

    private final LongSupplier clock;
    private final Map<String, Long> totals = new HashMap<>();
    private final Map<String, Active> active = new HashMap<>();

    /**
     * Creates an empty tracker.
     *
     * @param clock monotonic clock returning nanoseconds, never decreasing
     * @throws NullPointerException if the clock is {@code null}
     */
    Sessions(LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock, "Clock cannot be null");
    }

    /**
     * Starts an online segment for an account or adds another slot to the running one.
     * <p>
     * The username is reduced to the shared account key: trimmed, blank names are ignored, and
     * ASCII letters are case-folded. The same account is counted only once while any of its
     * slots stay online. A new segment records a zero kill and death baseline.
     *
     * @param username account name reported by the connection
     */
    synchronized void connect(String username) {
        connect(username, 0L, 0L, 0L);
    }

    /**
     * Starts an online segment for an account with a kill and death baseline or adds another slot.
     * <p>
     * The baseline is stored only when the account has no running segment. Connecting another slot
     * of an account that is already online therefore keeps the original session start and baseline.
     *
     * @param username account name reported by the connection
     * @param zombies  zombie kills already counted before the login
     * @param kills    player kills already counted before the login
     * @param deaths   deaths already counted before the login
     */
    synchronized void connect(String username, long zombies, long kills, long deaths) {
        String key = Accounts.key(username);
        if (key == null) {
            return;
        }
        Active session = active.get(key);
        if (session == null) {
            active.put(key, new Active(clock.getAsLong(), zombies, kills, deaths));
        } else {
            session.slots++;
        }
    }

    /**
     * Releases one online slot of an account.
     * <p>
     * The running segment ends only after the last slot is released. A disconnect without a
     * matching connect is ignored.
     *
     * @param username account name reported by the connection
     */
    synchronized void disconnect(String username) {
        String key = Accounts.key(username);
        if (key == null) {
            return;
        }
        Active session = active.get(key);
        if (session == null) {
            return;
        }
        session.slots--;
        if (session.slots > 0) {
            return;
        }
        long now = clock.getAsLong();
        totals.merge(key, elapsed(session, now), Long::sum);
        active.remove(key);
    }

    /**
     * Returns the running session of an account with its duration and login baseline.
     * <p>
     * Only a currently running segment is reported. A disconnected account has no session until it
     * connects again, which starts a new segment from that moment.
     *
     * @param username account name to query
     * @return the running session, or empty when the account has no online slot
     */
    synchronized Optional<Session> session(String username) {
        String key = Accounts.key(username);
        if (key == null) {
            return Optional.empty();
        }
        Active session = active.get(key);
        if (session == null) {
            return Optional.empty();
        }
        long now = clock.getAsLong();
        return Optional.of(new Session(Math.max(0L, now - session.connectedAt),
                session.zombies, session.kills, session.deaths));
    }

    /**
     * Returns the accumulated online time of an account, including its running segment.
     * <p>
     * The username is reduced to the shared account key with the same trimming and ASCII
     * case-folding rules as {@link #connect(String)}.
     *
     * @param username account name to query
     * @return online time in nanoseconds, or zero when the account is unknown
     */
    synchronized long totalNanos(String username) {
        String key = Accounts.key(username);
        if (key == null) {
            return 0L;
        }
        long total = totals.getOrDefault(key, 0L);
        Active session = active.get(key);
        if (session != null) {
            total += elapsed(session, clock.getAsLong());
        }
        return total;
    }

    /**
     * Checks whether an account currently has at least one online slot.
     *
     * @param username account name to check
     * @return {@code true} if the account is tracked as online
     */
    synchronized boolean isActive(String username) {
        String key = Accounts.key(username);
        return key != null && active.containsKey(key);
    }

    /**
     * Flushes the elapsed part of every running segment into the stored totals.
     * <p>
     * Running segments continue from the checkpoint time, so repeated calls do not double
     * count an online session. The returned snapshot includes active accounts.
     *
     * @return immutable snapshot of accumulated nanoseconds by normalized account name
     */
    synchronized Map<String, Long> checkpoint() {
        long now = clock.getAsLong();
        for (Map.Entry<String, Active> entry : active.entrySet()) {
            totals.merge(entry.getKey(), elapsed(entry.getValue(), now), Long::sum);
            entry.getValue().startedAt = now;
        }
        return Map.copyOf(totals);
    }

    /**
     * Flushes the elapsed part of every running segment and returns only those totals.
     * <p>
     * Running segments continue from the checkpoint time, so repeated calls do not double count an
     * online session. Accounts without a running segment are omitted, which keeps periodic writes
     * proportional to the number of online players rather than to every known account.
     *
     * @return snapshot of accumulated nanoseconds by normalized account name, limited to online accounts
     */
    synchronized Map<String, Long> checkpointActive() {
        long now = clock.getAsLong();
        Map<String, Long> snapshot = new HashMap<>(active.size());
        for (Map.Entry<String, Active> entry : active.entrySet()) {
            long total = totals.merge(entry.getKey(), elapsed(entry.getValue(), now), Long::sum);
            entry.getValue().startedAt = now;
            snapshot.put(entry.getKey(), total);
        }
        return snapshot;
    }

    /**
     * Restores stored totals loaded from persistence.
     * <p>
     * Only positive values are merged. The method is intended for initialization before any
     * connection is tracked.
     *
     * @param stored accumulated nanoseconds by account name
     */
    synchronized void restore(Map<String, Long> stored) {
        if (stored == null) {
            return;
        }
        for (Map.Entry<String, Long> entry : stored.entrySet()) {
            String key = Accounts.key(entry.getKey());
            Long value = entry.getValue();
            if (key == null || value == null || value <= 0L) {
                continue;
            }
            totals.merge(key, value, Long::sum);
        }
    }

    private static long elapsed(Active session, long now) {
        return Math.max(0L, now - session.startedAt);
    }

    /**
     * Running session of one account.
     * <p>
     * The duration is measured from the connection that opened the session and is not shortened by
     * a playtime checkpoint.
     *
     * @param nanos   elapsed time since the session started in nanoseconds
     * @param zombies zombie kills counted before the login
     * @param kills   player kills counted before the login
     * @param deaths  deaths counted before the login
     */
    record Session(long nanos, long zombies, long kills, long deaths) {
    }

    private static final class Active {

        private int slots;
        private long startedAt;
        private final long connectedAt;
        private final long zombies;
        private final long kills;
        private final long deaths;

        private Active(long startedAt, long zombies, long kills, long deaths) {
            this.slots = 1;
            this.startedAt = startedAt;
            this.connectedAt = startedAt;
            this.zombies = zombies;
            this.kills = kills;
            this.deaths = deaths;
        }
    }
}
