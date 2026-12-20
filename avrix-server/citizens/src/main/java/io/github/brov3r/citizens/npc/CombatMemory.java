package io.github.brov3r.citizens.npc;

import java.util.Objects;

/**
 * Transient threat state remembered for a single hurt citizen NPC.
 * <p>
 * The memory stores only the latest attacker observation and selects an abstract reaction state
 * for the game. It does not perform actions, identify weapons, or change the game world.
 * One instance is expected to be kept per hurt NPC.
 */
final class CombatMemory {

    /** Time in milliseconds after which a remembered target becomes stale and is discarded. */
    private static final long TARGET_TIMEOUT_MILLIS = 10_000L;

    /** Remaining health at or below which a threatened citizen retreats. */
    private static final int LOW_HEALTH_THRESHOLD = 25;

    /** Maximum two-dimensional distance in tiles for a close melee reaction. */
    private static final int MELEE_RANGE = 2;

    /** Maximum two-dimensional distance in tiles for a ranged reaction when capability is present. */
    private static final int RANGED_RANGE = 12;

    /** Target identifier reported when no active attacker is remembered. */
    private static final short NO_TARGET_ID = -1;

    private Source source;
    private short targetId = NO_TARGET_ID;
    private float attackerX;
    private float attackerY;
    private int attackerZ;
    private long lastObservationMillis;
    private boolean rangedCapable;
    private boolean hasTarget;

    /**
     * Abstract origin of a remembered threat.
     */
    enum Source {

        /** Threat came from a player character. */
        PLAYER,

        /** Threat came from a zombie. */
        ZOMBIE,

        /** Threat came from another citizen NPC. */
        CITIZEN
    }

    /**
     * Abstract reaction state selected for a citizen under threat.
     */
    enum Reaction {

        /** No active or fresh threat target is remembered. */
        IDLE,

        /** A fresh threat exists without a more specific close, ranged, or retreat condition. */
        DEFEND,

        /** The threat is within close melee distance. */
        MELEE,

        /** The threat is within ranged distance and the NPC has ranged capability. */
        RANGED,

        /** The threat is active and the NPC has low remaining health. */
        RETREAT
    }

    /**
     * Creates empty transient threat memory for one hurt citizen NPC.
     */
    CombatMemory() {
    }

    /**
     * Remembers the latest attacker observation and whether this NPC has ranged capability.
     *
     * @param source source of the attacker
     * @param onlineId online identifier of the attacker
     * @param x last known attacker x coordinate
     * @param y last known attacker y coordinate
     * @param z last known attacker z level
     * @param nowMillis observation time in milliseconds
     * @param ranged true if the NPC has ranged capability available
     * @throws NullPointerException if source is null
     * @throws IllegalArgumentException if x or y is not finite
     */
    void remember(Source source, short onlineId, float x, float y, int z, long nowMillis, boolean ranged) {
        Objects.requireNonNull(source, "source");
        if (!Float.isFinite(x)) {
            throw new IllegalArgumentException("Attacker x must be finite: " + x);
        }
        if (!Float.isFinite(y)) {
            throw new IllegalArgumentException("Attacker y must be finite: " + y);
        }
        this.source = source;
        this.targetId = onlineId;
        this.attackerX = x;
        this.attackerY = y;
        this.attackerZ = z;
        this.lastObservationMillis = nowMillis;
        this.rangedCapable = ranged;
        this.hasTarget = true;
    }

    long biteReactionRemaining(long now) {
        if (!hasTarget || source != Source.ZOMBIE || now < lastObservationMillis) {
            return 0L;
        }
        // The remote player cannot initiate a shove until its bite reaction finishes.
        return Math.max(0L, 1_200L - (now - lastObservationMillis));
    }

    /**
     * Computes an abstract reaction to the remembered attacker at the current time.
     * <p>
     * Returns {@link Reaction#IDLE} when no fresh target exists, {@link Reaction#RETREAT} when
     * {@link Citizen#health()} is low, {@link Reaction#DEFEND} when the attacker is on another floor,
     * {@link Reaction#MELEE} within close range, and {@link Reaction#RANGED} within ranged range
     * only when ranged capability was remembered. Close range takes precedence over ranged capability;
     * otherwise {@link Reaction#DEFEND} is returned. Range is checked with continuous two-dimensional
     * squared distance in tiles without flooring.
     *
     * @param citizen citizen evaluating the threat, providing position, floor, and current health
     * @param nowMillis current time in milliseconds
     * @return abstract reaction state for the game
     * @throws NullPointerException if citizen is null
     */
    Reaction reaction(Citizen citizen, long nowMillis) {
        return reaction(citizen, nowMillis, LOW_HEALTH_THRESHOLD);
    }

    /**
     * Computes an abstract reaction to the remembered attacker using a custom retreat threshold.
     * <p>
     * Returns {@link Reaction#IDLE} when no fresh target exists, {@link Reaction#RETREAT} when
     * the citizen health is at or below {@code retreatHealth}, {@link Reaction#DEFEND} on another
     * floor, {@link Reaction#MELEE} within close range, {@link Reaction#RANGED} within ranged range
     * only with remembered ranged capability, and {@link Reaction#DEFEND} otherwise.
     *
     * @param citizen citizen evaluating the threat, providing position, floor, and current health
     * @param nowMillis current time in milliseconds
     * @param retreatHealth inclusive health threshold at or below which retreat is selected
     * @return abstract reaction state for the game
     * @throws NullPointerException if citizen is null
     */
    Reaction reaction(Citizen citizen, long nowMillis, int retreatHealth) {
        Objects.requireNonNull(citizen, "citizen");
        if (expired(nowMillis)) {
            return Reaction.IDLE;
        }
        if (citizen.health() <= retreatHealth) {
            return Reaction.RETREAT;
        }
        if (attackerZ != citizen.z()) {
            return Reaction.DEFEND;
        }
        double distanceSquared = distanceSquaredTo(citizen);
        if (distanceSquared <= MELEE_RANGE * MELEE_RANGE) {
            return Reaction.MELEE;
        }
        if (rangedCapable && distanceSquared <= RANGED_RANGE * RANGED_RANGE) {
            return Reaction.RANGED;
        }
        return Reaction.DEFEND;
    }

    /**
     * Returns the last remembered attacker world x coordinate.
     *
     * @return remembered attacker x coordinate, or zero when no target was remembered
     */
    float attackerX() {
        return attackerX;
    }

    /**
     * Returns the last remembered attacker world y coordinate.
     *
     * @return remembered attacker y coordinate, or zero when no target was remembered
     */
    float attackerY() {
        return attackerY;
    }

    /**
     * Returns the last remembered attacker floor level.
     *
     * @return remembered attacker z level, or zero when no target was remembered
     */
    int attackerZ() {
        return attackerZ;
    }

    /**
     * Checks whether the remembered target is missing or stale and discards stale target state.
     * <p>
     * A target becomes stale once {@link #TARGET_TIMEOUT_MILLIS} milliseconds have elapsed since
     * the last {@link #remember(Source, short, float, float, int, long, boolean)} call. Stale
     * state is cleared, so subsequent {@link #source()} and {@link #targetId()} calls report no target.
     *
     * @param nowMillis current time in milliseconds
     * @return true if no active target remains, false if the target is still fresh
     */
    boolean expired(long nowMillis) {
        if (!hasTarget) {
            return true;
        }
        if (!isStale(lastObservationMillis, nowMillis)) {
            return false;
        }
        clearTarget();
        return true;
    }

    /**
     * Returns the source of the remembered attacker, if any.
     *
     * @return attacker source, or null when no active target is remembered
     */
    Source source() {
        return source;
    }

    /**
     * Returns the online identifier of the remembered attacker, if any.
     *
     * @return attacker online identifier, or {@code -1} when no active target is remembered
     */
    short targetId() {
        return targetId;
    }

    private static boolean isStale(long lastObservationMillis, long nowMillis) {
        if (nowMillis <= lastObservationMillis) {
            return false;
        }
        long elapsed = nowMillis - lastObservationMillis;
        return elapsed < 0 || elapsed >= TARGET_TIMEOUT_MILLIS;
    }

    private double distanceSquaredTo(Citizen citizen) {
        double dx = (double) attackerX - citizen.x();
        double dy = (double) attackerY - citizen.y();
        return dx * dx + dy * dy;
    }

    private void clearTarget() {
        source = null;
        targetId = NO_TARGET_ID;
        attackerX = 0f;
        attackerY = 0f;
        attackerZ = 0;
        lastObservationMillis = 0L;
        rangedCapable = false;
        hasTarget = false;
    }
}
