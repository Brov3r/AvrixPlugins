package io.github.brov3r.citizens.npc;

import java.util.LinkedHashMap;
import zombie.core.raknet.UdpConnection;

/**
 * Owner-specific bounded fast-sync leases used by the zombie packet mixin and encounter manager.
 *
 * <p>A lease is keyed by the owner connection identifier and expires after a short bounded interval.
 * Only owners with recent citizen encounters are retained, so the tracker never scans zombies.
 */
public final class ZombieFastSync {

    private static final Object LOCK = new Object();
    private static final LinkedHashMap<Long, Long> LEASES = new LinkedHashMap<>();

    /**
     * Prevents instantiation of the static lease helper.
     *
     * @throws UnsupportedOperationException always
     */
    private ZombieFastSync() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Returns the current monotonic time in milliseconds used for lease expiry.
     *
     * @return current monotonic time in milliseconds
     */
    public static long nowMillis() {
        return System.nanoTime() / 1_000_000L;
    }

    /**
     * Grants or renews the fast-sync lease for an owning connection.
     *
     * @param connection owner connection whose synchronization cadence should stay accelerated
     * @param now current time in milliseconds
     */
    public static void grant(UdpConnection connection, long now) {
        if (connection == null) {
            return;
        }
        grant(connection.getConnectedGUID(), now);
    }

    /**
     * Checks whether the fast-sync lease for an owning connection is still active.
     *
     * @param connection owner connection whose lease is checked
     * @param now current time in milliseconds
     * @return true when the connection has an unexpired fast-sync lease
     */
    public static boolean isActive(UdpConnection connection, long now) {
        return connection != null && isActive(connection.getConnectedGUID(), now);
    }

    static void grant(long ownerGuid, long now) {
        synchronized (LOCK) {
            Long previous = LEASES.get(ownerGuid);
            if (previous != null && !ZombieEncounterRules.isFastSyncLeaseActive(now, previous)) {
                LEASES.remove(ownerGuid);
            }
            if (!LEASES.containsKey(ownerGuid)
                    && LEASES.size() >= ZombieEncounterRules.MAX_TRACKED_OWNERS) {
                LEASES.sequencedKeySet().removeFirst();
            }
            LEASES.put(ownerGuid, now);
        }
    }

    static boolean isActive(long ownerGuid, long now) {
        synchronized (LOCK) {
            Long renewedAt = LEASES.get(ownerGuid);
            if (renewedAt == null) {
                return false;
            }
            if (!ZombieEncounterRules.isFastSyncLeaseActive(now, renewedAt)) {
                LEASES.remove(ownerGuid);
                return false;
            }
            return true;
        }
    }

    static void clear() {
        synchronized (LOCK) {
            LEASES.clear();
        }
    }
}
