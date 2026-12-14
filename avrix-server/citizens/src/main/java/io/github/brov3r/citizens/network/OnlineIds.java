package io.github.brov3r.citizens.network;

import java.util.Arrays;
import java.util.function.IntPredicate;

/**
 * Pool of temporary online identifiers for active NPCs.
 *
 * <p>Identifiers are allocated from the range accepted by the vanilla client (0 to 1023).
 * Identifiers below four times the configured player limit are reserved for player slots
 * and are never handed out. Released identifiers stay on cooldown before they can be reused.
 */
final class OnlineIds {
    /**
     * Exclusive upper bound of identifiers accepted by the vanilla client.
     */
    static final int LIMIT = 1024;

    /**
     * Number of identifiers reserved by each player slot.
     */
    private static final int IDS_PER_PLAYER_SLOT = 4;

    /**
     * Minimum time in milliseconds a released identifier stays unavailable to outlast the client timeout.
     */
    private static final long RELEASE_COOLDOWN_MILLIS = 6000L;

    /**
     * Whether each identifier is currently allocated by this pool.
     */
    private final boolean[] allocated = new boolean[LIMIT];

    /**
     * Timestamp in milliseconds before which each identifier cannot be allocated again.
     */
    private final long[] cooldownUntil = new long[LIMIT];

    /**
     * Creates an empty pool with every unreserved identifier available.
     */
    OnlineIds() {
        Arrays.fill(cooldownUntil, Long.MIN_VALUE);
    }

    /**
     * Allocates the highest available identifier that is not reserved for a player slot.
     *
     * @param playerLimit number of configured player slots whose identifier ranges are reserved
     * @param occupied predicate reporting identifiers occupied outside this pool
     * @param nowMillis current time in milliseconds used to evaluate release cooldowns
     * @return allocated identifier, or {@code -1} when no identifier is available
     */
    short acquire(int playerLimit, IntPredicate occupied, long nowMillis) {
        int minimumId = reservedMinimum(playerLimit);
        for (int id = LIMIT - 1; id >= minimumId; id--) {
            if (allocated[id] || nowMillis < cooldownUntil[id] || occupied.test(id)) {
                continue;
            }
            allocated[id] = true;
            cooldownUntil[id] = Long.MIN_VALUE;
            return (short) id;
        }
        return -1;
    }

    /**
     * Releases an allocated identifier and starts its reuse cooldown.
     *
     * <p>Unknown, invalid, or already released identifiers are ignored.
     *
     * @param id identifier returned by {@link #acquire(int, IntPredicate, long)}
     * @param nowMillis current time in milliseconds used to start the cooldown
     */
    void release(short id, long nowMillis) {
        if (id < 0 || id >= LIMIT || !allocated[id]) {
            return;
        }
        allocated[id] = false;
        cooldownUntil[id] = nowMillis + RELEASE_COOLDOWN_MILLIS;
    }

    /**
     * Computes the lowest identifier that is not reserved for a player slot.
     *
     * @param playerLimit number of configured player slots
     * @return first identifier available to the pool, or {@link #LIMIT} when none are available
     */
    private static int reservedMinimum(int playerLimit) {
        if (playerLimit <= 0) {
            return 0;
        }
        long reserved = (long) playerLimit * IDS_PER_PLAYER_SLOT;
        return reserved >= LIMIT ? LIMIT : (int) reserved;
    }
}
