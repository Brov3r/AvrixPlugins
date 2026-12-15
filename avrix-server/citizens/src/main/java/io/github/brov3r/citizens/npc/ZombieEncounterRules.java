package io.github.brov3r.citizens.npc;

/**
 * Pure bounds and guard rules for zombie encounter processing.
 */
final class ZombieEncounterRules {

    static final int SEARCH_RADIUS = 4;
    static final int SEARCH_MARGIN = 2;
    static final int MAX_IDS_SCANNED_PER_REFRESH = 32;
    static final int MAX_CITIZENS_PER_REFRESH = 8;
    static final int MAX_TARGETS_PER_CITIZEN = 2;
    static final int MAX_TARGETS_PER_REFRESH = 8;
    static final long ATTACK_COOLDOWN_MILLIS = 1000L;
    static final long CONTROL_ASSIGNMENT_MILLIS = 1500L;
    static final long RESTORE_COOLDOWN_MILLIS = 10_000L;
    static final long RESTORE_FAILURE_COOLDOWN_MILLIS = 1000L;
    static final long CONTROL_LOG_INTERVAL_MILLIS = 10_000L;
    static final long ASSIGNMENT_TTL_MILLIS = 120_000L;
    static final long STATE_TTL_MILLIS = 10_000L;
    static final long OBSERVATION_TTL_MILLIS = 10_000L;
    static final long FAST_SYNC_LEASE_MILLIS = 4500L;
    static final int MAX_TRACKED_ZOMBIES = 256;
    static final int MAX_TRACKED_OWNERS = 64;
    static final float WALK_ATTACK_RANGE = 1.0f;
    static final float SPECIAL_ATTACK_RANGE = 1.3f;

    private ZombieEncounterRules() {
    }

    /**
     * Checks whether a signed short zombie online identifier is allocated.
     *
     * @param zombieId signed zombie online identifier from the server zombie map
     * @return true for every value except the vanilla invalid sentinel -1
     */
    static boolean isValidZombieId(short zombieId) {
        return zombieId != -1;
    }

    /**
     * Checks whether a zombie and a target tile are on the same integer floor.
     *
     * @param zombieZ zombie world z coordinate
     * @param targetZ target integer floor
     * @return true when the zombie z coordinate is finite and floors to targetZ
     */
    static boolean sameFloor(float zombieZ, int targetZ) {
        return Float.isFinite(zombieZ) && (int) Math.floor(zombieZ) == targetZ;
    }

    /**
     * Checks whether a zombie position is within the bounded square search distance.
     *
     * @param zombieX zombie world x coordinate
     * @param zombieY zombie world y coordinate
     * @param targetX target world x coordinate
     * @param targetY target world y coordinate
     * @return true when all coordinates are finite and the actual distance is within the search radius
     */
    static boolean withinSearchRadius(float zombieX, float zombieY, float targetX, float targetY) {
        if (!Float.isFinite(zombieX) || !Float.isFinite(zombieY)
                || !Float.isFinite(targetX) || !Float.isFinite(targetY)) {
            return false;
        }
        double dx = (double) zombieX - targetX;
        double dy = (double) zombieY - targetY;
        return dx * dx + dy * dy <= (double) SEARCH_RADIUS * SEARCH_RADIUS;
    }

    /**
     * Checks whether a zombie position is within tight attack reach of a target position.
     *
     * @param zombieX zombie world x coordinate
     * @param zombieY zombie world y coordinate
     * @param targetX target world x coordinate
     * @param targetY target world y coordinate
     * @param special whether the zombie is crawling or fake dead
     * @return true when all coordinates are finite and the distance is within reach
     */
    static boolean withinAttackRange(float zombieX, float zombieY, float targetX, float targetY,
                                     boolean special) {
        if (!Float.isFinite(zombieX) || !Float.isFinite(zombieY)
                || !Float.isFinite(targetX) || !Float.isFinite(targetY)) {
            return false;
        }
        double dx = (double) zombieX - targetX;
        double dy = (double) zombieY - targetY;
        double range = special ? SPECIAL_ATTACK_RANGE : WALK_ATTACK_RANGE;
        return dx * dx + dy * dy <= range * range;
    }

    /**
     * Checks whether a repeated attack snapshot from one zombie instance is allowed now.
     *
     * @param now current time in milliseconds
     * @param hasPrevious whether an attack record exists for the zombie online id
     * @param previousAttackMillis time of the previously accepted attack
     * @param previousInstanceId runtime instance id stored with the previous attack
     * @param currentInstanceId runtime instance id of the current zombie
     * @return true when the attack is fresh, throttled, or belongs to a reused online id
     */
    static boolean allowAttack(long now, boolean hasPrevious, long previousAttackMillis,
                               int previousInstanceId, int currentInstanceId) {
        if (!hasPrevious || previousInstanceId != currentInstanceId) {
            return true;
        }
        return now >= previousAttackMillis
                && now - previousAttackMillis >= ATTACK_COOLDOWN_MILLIS;
    }

    /**
     * Checks whether a control assignment is still active and not from a future timestamp.
     *
     * @param now current time in milliseconds
     * @param sentAt time when the control packet was sent
     * @return true when the assignment is within its bounded lifetime
     */
    static boolean isAssignmentActive(long now, long sentAt) {
        return now >= sentAt && now - sentAt < CONTROL_ASSIGNMENT_MILLIS;
    }

    /**
     * Checks whether a control assignment is still retained for retries and restore throttling.
     *
     * @param now current time in milliseconds
     * @param sentAt time when the assignment was last attempted
     * @return true when the assignment is within its bounded retention lifetime
     */
    static boolean isAssignmentTracked(long now, long sentAt) {
        return now >= sentAt && now - sentAt < ASSIGNMENT_TTL_MILLIS;
    }

    /**
     * Checks whether tracked state is still within the bounded state lifetime.
     *
     * @param now current time in milliseconds
     * @param observedAt time when the state was recorded
     * @return true when the state is recent and not from a future timestamp
     */
    static boolean isStateLive(long now, long observedAt) {
        return now >= observedAt && now - observedAt < STATE_TTL_MILLIS;
    }

    /**
     * Checks whether an incoming owner target snapshot is still fresh for idle recovery.
     *
     * @param now current time in milliseconds
     * @param observedAt time when the incoming target snapshot was observed
     * @return true when the snapshot is recent and not from a future timestamp
     */
    static boolean isObservationLive(long now, long observedAt) {
        return now >= observedAt && now - observedAt < OBSERVATION_TTL_MILLIS;
    }

    /**
     * Checks whether the owner-specific fast-sync lease is still active.
     *
     * @param now current time in milliseconds
     * @param renewedAt time when the lease was last granted or renewed
     * @return true when the lease is recent and not from a future timestamp
     */
    static boolean isFastSyncLeaseActive(long now, long renewedAt) {
        return now >= renewedAt && now - renewedAt < FAST_SYNC_LEASE_MILLIS;
    }

    /**
     * Checks whether a failed pursuit restore may be attempted again.
     *
     * @param now current time in milliseconds
     * @param lastFailureMillis time of the previous failed restore attempt, or zero when never failed
     * @return true when no restore failed yet or the separate failure throttle has elapsed
     */
    static boolean allowRestoreFailureRetry(long now, long lastFailureMillis) {
        if (lastFailureMillis == 0L) {
            return true;
        }
        return now >= lastFailureMillis
                && now - lastFailureMillis >= RESTORE_FAILURE_COOLDOWN_MILLIS;
    }

    /**
     * Checks whether a zombie is close enough on the same floor to renew an owner fast-sync lease
     * and track an incoming target snapshot for a citizen.
     *
     * @param zombieX zombie world x coordinate
     * @param zombieY zombie world y coordinate
     * @param zombieZ zombie world z coordinate
     * @param citizenX citizen world x coordinate
     * @param citizenY citizen world y coordinate
     * @param citizenZ citizen integer floor
     * @return true when both positions are valid, on the same floor and within the search radius
     */
    static boolean withinRelevantDistance(float zombieX, float zombieY, float zombieZ,
                                          float citizenX, float citizenY, int citizenZ) {
        return sameFloor(zombieZ, citizenZ)
                && withinSearchRadius(zombieX, zombieY, citizenX, citizenY);
    }

    /**
     * Checks whether a first active encounter assignment may try its first pursuit restore
     * immediately before the control assignment window expires.
     *
     * @param now current time in milliseconds
     * @param sentAt time when the active control assignment was sent
     * @param lastRestoreAt time of the last successful restore for the zombie instance, or zero when never restored
     * @param lastRestoreFailureAt time of the last failed restore for the zombie instance, or zero when never failed
     * @param matchingPrior whether the active assignment matches the current owner, citizen and target
     * @param freshStationaryFree whether the cached snapshot is fresh, stationary, idle and free for this target
     * @return true when the first pursuit restore may be attempted before the control window ends
     */
    static boolean allowEarlyFirstRestore(long now, long sentAt, long lastRestoreAt,
                                          long lastRestoreFailureAt, boolean matchingPrior,
                                          boolean freshStationaryFree) {
        return matchingPrior && freshStationaryFree
                && lastRestoreAt == 0L && lastRestoreFailureAt == 0L
                && isAssignmentActive(now, sentAt);
    }

    /**
     * Checks whether a zombie may run an expensive pursuit restore at this time.
     *
     * @param now current time in milliseconds
     * @param lastRestoreMillis time of the previous restore attempt, or zero when never attempted
     * @return true when no restore was attempted yet or the per-zombie cooldown has elapsed
     */
    static boolean allowRestore(long now, long lastRestoreMillis) {
        if (lastRestoreMillis == 0L) {
            return true;
        }
        return now >= lastRestoreMillis && now - lastRestoreMillis >= RESTORE_COOLDOWN_MILLIS;
    }

    /**
     * Checks whether a repeated control retry debug message may be logged at this time.
     *
     * @param now current time in milliseconds
     * @param lastLoggedMillis time of the previous repeated control log, or zero when never logged
     * @return true when no repeated control was logged yet or the log interval has elapsed
     */
    static boolean allowControlLog(long now, long lastLoggedMillis) {
        if (lastLoggedMillis == 0L) {
            return true;
        }
        return now >= lastLoggedMillis && now - lastLoggedMillis >= CONTROL_LOG_INTERVAL_MILLIS;
    }

    /**
     * Checks whether a loaded zombie is free and eligible for a control target assignment.
     *
     * @param alive whether the zombie is alive
     * @param dead whether the zombie is dead
     * @param fakeDead whether the zombie is in fake dead state
     * @param hasTarget whether the zombie already has a target
     * @param busy whether the zombie is already busy attacking, prone, or climbing
     * @param validId whether the zombie online id matches the loaded server zombie map
     * @param validOwner whether the zombie has a connected owning connection
     * @param alreadyControlled whether this zombie already has an active control assignment
     * @return true when the zombie can be assigned to a citizen
     */
    static boolean canAssignZombie(boolean alive, boolean dead, boolean fakeDead, boolean hasTarget,
                                   boolean busy, boolean validId, boolean validOwner,
                                   boolean alreadyControlled) {
        return alive && !dead && !fakeDead && !hasTarget && !busy
                && validId && validOwner && !alreadyControlled;
    }

    /**
     * Checks all gameplay guards required before one Attack snapshot may damage a citizen.
     *
     * @param attackState whether the zombie real state is Attack
     * @param alive whether the zombie is alive
     * @param dead whether the zombie is dead
     * @param sameFloor whether the zombie and citizen are on the same floor
     * @param inRange whether the zombie is within tight attack range
     * @param clearPath whether the path between zombie and citizen is unobstructed
     * @param validId whether the zombie online id matches the loaded server zombie map
     * @param validOwner whether the zombie has a connected owning connection
     * @param freshAttack whether the per-zombie attack throttle allows this snapshot
     * @param mortal whether the citizen is mortal
     * @param zombieVisible whether the citizen is visible to zombies
     * @return true when the attack snapshot is valid and may deal damage
     */
    static boolean canDamageCitizen(boolean attackState, boolean alive, boolean dead,
                                    boolean sameFloor, boolean inRange, boolean clearPath,
                                    boolean validId, boolean validOwner, boolean freshAttack,
                                    boolean mortal, boolean zombieVisible) {
        return attackState && alive && !dead && sameFloor && inRange && clearPath
                && validId && validOwner && freshAttack && mortal && zombieVisible;
    }
}
