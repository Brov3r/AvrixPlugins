package io.github.brov3r.citizens.network;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Maintains the current observers of a replicated actor and limits snapshot resends.
 *
 * <p>Observers are reconciled by diffing the desired set against the current membership, so
 * joining and leaving callbacks run only for actual changes. Duplicate candidates are ignored,
 * which merges split-screen slots that resolve to the same observer token.
 *
 * @param <T> observer token type
 */
final class Audience<T> {
    /**
     * Current observers in insertion order.
     */
    private final Set<T> observers = new LinkedHashSet<>();

    /**
     * Timestamp in milliseconds of the last snapshot sent to each observer.
     */
    private final Map<T, Long> snapshotMillis = new HashMap<>();

    /**
     * Minimum interval in milliseconds between snapshots sent to one observer.
     */
    private final long snapshotIntervalMillis;

    /**
     * Creates an empty audience with the given snapshot rate limit.
     *
     * @param snapshotIntervalMillis minimum interval in milliseconds between snapshots per observer
     * @throws IllegalArgumentException if the interval is negative
     */
    Audience(long snapshotIntervalMillis) {
        if (snapshotIntervalMillis < 0) {
            throw new IllegalArgumentException(
                    "Snapshot interval must not be negative: " + snapshotIntervalMillis);
        }
        this.snapshotIntervalMillis = snapshotIntervalMillis;
    }

    /**
     * Reconciles the current observers with the desired candidates.
     *
     * <p>Removed observers are forgotten before their leave callback runs; new observers are
     * tracked only when the join callback returns {@code true}.
     *
     * @param candidates desired observers, possibly containing duplicates or null entries
     * @param onJoin callback invoked for each newly desired observer; returns whether it is tracked
     * @param onLeave callback invoked for each observer that is no longer desired
     * @return true if the observer membership changed, false otherwise
     * @throws NullPointerException if candidates, onJoin, or onLeave is null
     */
    boolean sync(Collection<? extends T> candidates, Predicate<? super T> onJoin, Consumer<? super T> onLeave) {
        Objects.requireNonNull(candidates, "candidates");
        Objects.requireNonNull(onJoin, "onJoin");
        Objects.requireNonNull(onLeave, "onLeave");
        Set<T> desired = new LinkedHashSet<>();
        for (T candidate : candidates) {
            if (candidate != null) {
                desired.add(candidate);
            }
        }

        List<T> leaving = new ArrayList<>();
        for (T observer : observers) {
            if (!desired.contains(observer)) {
                leaving.add(observer);
            }
        }

        boolean changed = false;
        for (T observer : leaving) {
            observers.remove(observer);
            snapshotMillis.remove(observer);
            changed = true;
            onLeave.accept(observer);
        }
        for (T candidate : desired) {
            if (observers.contains(candidate)) {
                continue;
            }
            snapshotMillis.remove(candidate);
            if (onJoin.test(candidate)) {
                observers.add(candidate);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Returns an unmodifiable snapshot of the current observers.
     *
     * @return unmodifiable copy of the current observers
     */
    Set<T> snapshot() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(observers));
    }

    /**
     * Checks whether the given observer is currently tracked.
     *
     * @param observer observer token to check, may be null
     * @return true if the observer is tracked, false otherwise
     */
    boolean contains(T observer) {
        return observers.contains(observer);
    }

    /**
     * Returns the number of tracked observers.
     *
     * @return count of current observers
     */
    int size() {
        return observers.size();
    }

    /**
     * Checks whether no observers are tracked.
     *
     * @return true if the audience is empty, false otherwise
     */
    boolean isEmpty() {
        return observers.isEmpty();
    }

    /**
     * Adds an observer without invoking a callback or changing its snapshot timestamp.
     *
     * @param observer observer token to track, ignored when null
     */
    void track(T observer) {
        if (observer != null) {
            observers.add(observer);
        }
    }

    /**
     * Removes an observer without invoking a callback and forgets its snapshot timestamp.
     *
     * @param observer observer token to remove, may be null
     * @return true if the observer was tracked, false otherwise
     */
    boolean drop(T observer) {
        snapshotMillis.remove(observer);
        return observers.remove(observer);
    }

    /**
     * Removes every observer and clears all snapshot timestamps.
     */
    void clear() {
        observers.clear();
        snapshotMillis.clear();
    }

    /**
     * Checks whether a snapshot may be sent to the observer at the given time and records it.
     *
     * @param observer observer token requesting a snapshot, ignored when null
     * @param nowMillis current time in milliseconds
     * @return true if the snapshot is allowed, false if it is inside the rate-limit interval
     */
    boolean trySnapshot(T observer, long nowMillis) {
        if (observer == null) {
            return false;
        }
        Long lastMillis = snapshotMillis.get(observer);
        if (lastMillis == null || nowMillis < lastMillis
                || nowMillis - lastMillis >= snapshotIntervalMillis) {
            snapshotMillis.put(observer, nowMillis);
            return true;
        }
        return false;
    }

    /**
     * Records a snapshot for the observer regardless of the rate limit.
     *
     * @param observer observer token that received a snapshot, ignored when null
     * @param nowMillis current time in milliseconds
     */
    void markSnapshot(T observer, long nowMillis) {
        if (observer != null) {
            snapshotMillis.put(observer, nowMillis);
        }
    }
}
