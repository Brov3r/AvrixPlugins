package io.github.brov3r.citizens.npc;

import com.avrix.api.utils.VisibilityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Event-driven personality decisions for danger avoidance and social greetings.
 * <p>
 * The behavior keeps only bounded per-citizen deadlines and never scans on a tick. Each citizen
 * has separate local search, social greeting cooldown, and danger pause deadlines. Local searches
 * are throttled to a fixed one-second interval independent of wander settings, social greetings
 * are rolled only for eligible idle attempts, and danger reactions take priority over greetings.
 */
final class PersonalityBehavior {

    private static final Logger LOGGER = LoggerFactory.getLogger(PersonalityBehavior.class);
    private static final long LOCAL_SCAN_INTERVAL_MILLIS = 1000L;
    private static final long NO_DEADLINE = Long.MIN_VALUE;
    private static final int ZOMBIE_SCAN_RADIUS = 4;
    private static final int CLOSE_ZOMBIE_RADIUS = 2;
    private static final int CLUSTER_ZOMBIE_COUNT = 3;
    private static final long DANGER_MEMORY_MILLIS = 3000L;
    private static final int DEFAULT_FLEE_DISTANCE = 6;

    private final Observer<IsoPlayer> observer;
    private final Visibility visibility;
    private final RandomSource randomSource;
    private final EscapePlanner escapePlanner;
    private final ZombieObserver zombieObserver;
    private final Map<UUID, State> states = new HashMap<>();

    /**
     * Decision returned for one personality evaluation.
     *
     * @param escape escape destination tile, or null when no escape is required
     * @param greet player to greet, or null when no greeting should be attempted
     * @param pause whether a danger pause should be kept active
     */
    record Decision(Routines.Target escape, IsoPlayer greet, boolean pause) {

        /**
         * No-op decision with no escape, no greeting, and no pause.
         */
        static final Decision NONE = new Decision(null, null, false);
    }

    /**
     * Pure outcome of the behavior evaluation before mapping social tokens to game players.
     *
     * @param escape escape destination tile, or null when no escape is required
     * @param greet social candidate token, or null when no greeting should be attempted
     * @param pause whether a danger pause should be kept active
     * @param <P> type of the social candidate token
     */
    record Outcome<P>(Routines.Target escape, P greet, boolean pause) {

        /**
         * Creates a no-op outcome.
         *
         * @param <P> type of the social candidate token
         * @return no-op outcome
         */
        static <P> Outcome<P> none() {
            return new Outcome<>(null, null, false);
        }

        /**
         * Creates a danger pause outcome.
         *
         * @param <P> type of the social candidate token
         * @return pause outcome
         */
        static <P> Outcome<P> paused() {
            return new Outcome<>(null, null, true);
        }

        /**
         * Creates an escape outcome.
         *
         * @param target escape destination tile
         * @param <P> type of the social candidate token
         * @return escape outcome
         */
        static <P> Outcome<P> escape(Routines.Target target) {
            return new Outcome<>(target, null, false);
        }

        /**
         * Creates a greeting outcome.
         *
         * @param social social candidate token
         * @param <P> type of the social candidate token
         * @return greeting outcome
         */
        static <P> Outcome<P> greet(P social) {
            return new Outcome<>(null, social, false);
        }
    }

    /**
     * Injectable local perception seam used by personality evaluation.
     *
     * @param <P> type of the social candidate token
     */
    @FunctionalInterface
    interface Observer<P> {

        /**
         * Performs one local perception scan for a citizen.
         *
         * @param npc citizen being evaluated
         * @param profile personality profile providing scan radii
         * @param scanThreat whether threats are enabled for this evaluation
         * @param scanSocial whether social candidates are enabled for this evaluation
         * @return perception result, or null when nothing was perceived
         */
        LocalPerception.Sighting<P> observe(Citizen npc, Personalities.Profile profile,
                                            boolean scanThreat, boolean scanSocial);
    }

    /**
     * Injectable line-of-sight seam used before greeting.
     */
    @FunctionalInterface
    interface Visibility {

        /**
         * Checks whether there is clear line of sight between two world positions.
         *
         * @param fromX source world x coordinate
         * @param fromY source world y coordinate
         * @param fromZ source world z coordinate
         * @param toX target world x coordinate
         * @param toY target world y coordinate
         * @param toZ target world z coordinate
         * @return true when the line of sight is clear
         */
        boolean clear(float fromX, float fromY, float fromZ,
                      float toX, float toY, float toZ);
    }

    /**
     * Injectable deterministic random source used for social greeting chances.
     */
    @FunctionalInterface
    interface RandomSource {

        /**
         * Returns the next value in the range zero inclusive to one exclusive.
         *
         * @return random value between zero and one
         */
        double nextDouble();
    }

    /**
     * Injectable escape planning seam used for danger flight.
     */
    @FunctionalInterface
    interface EscapePlanner {

        /**
         * Plans an escape destination away from a perceived threat.
         *
         * @param npc fleeing citizen
         * @param threat perceived threat position
         * @param fleeDistance requested flee distance in tiles
         * @return escape destination tile, or null when no safe escape exists
         */
        Routines.Target plan(Citizen npc, LocalPerception.Threat threat, int fleeDistance);
    }

    /**
     * Injectable bounded zombie threat perception seam used for universal survival reactions.
     */
    @FunctionalInterface
    interface ZombieObserver {

        /**
         * Performs one bounded local zombie scan around a citizen.
         *
         * @param npc citizen being evaluated
         * @param radius requested square radius, bounded by the perception limit
         * @return zombie threat scan, or null when nothing was perceived
         */
        LocalPerception.ThreatScan observe(Citizen npc, int radius);
    }

    /**
     * Creates a behavior using local perception, visibility raycasts, and random rolls.
     */
    PersonalityBehavior() {
        this(LocalPerception::sense, VisibilityUtils::hasLineOfSight,
                new Random()::nextDouble, LocalPerception::escape,
                LocalPerception::scanThreats);
    }

    /**
     * Creates a behavior with explicit package-private seams.
     *
     * @param observer perception seam
     * @param visibility visibility seam used before greeting
     * @param randomSource deterministic random source for social chances
     * @param escapePlanner escape planner used for flight
     */
    PersonalityBehavior(Observer<IsoPlayer> observer, Visibility visibility,
                        RandomSource randomSource, EscapePlanner escapePlanner) {
        this(observer, visibility, randomSource, escapePlanner, LocalPerception::scanThreats);
    }

    /**
     * Creates a behavior with explicit package-private seams including zombie perception.
     *
     * @param observer perception seam
     * @param visibility visibility seam used before greeting
     * @param randomSource deterministic random source for social chances
     * @param escapePlanner escape planner used for flight
     * @param zombieObserver bounded zombie threat observer used for universal reactions
     */
    PersonalityBehavior(Observer<IsoPlayer> observer, Visibility visibility,
                        RandomSource randomSource, EscapePlanner escapePlanner,
                        ZombieObserver zombieObserver) {
        this.observer = observer;
        this.visibility = visibility;
        this.randomSource = randomSource;
        this.escapePlanner = escapePlanner;
        this.zombieObserver = zombieObserver;
    }

    /**
     * Evaluates one citizen for danger, escape, greeting, or pause.
     * <p>
     * Fleeing citizens are never interrupted or restarted. Profiles with danger ignored and no
     * social chance perform no scan, random roll, or state update. Idle social attempts require a
     * clear line of sight and an unexpired greeting cooldown.
     *
     * @param npc citizen being evaluated
     * @param profile personality profile of the citizen
     * @param now current time in milliseconds
     * @param moving whether the citizen is currently moving autonomously
     * @param fleeing whether the citizen is already fleeing
     * @return decision for the service, never null
     */
    Decision decide(Citizen npc, Personalities.Profile profile, long now,
                    boolean moving, boolean fleeing) {
        return decide(npc, profile, now, moving, fleeing, null);
    }

    /**
     * Evaluates one citizen including universal close-zombie, cluster and danger-memory survival
     * reactions in addition to the configured personality behavior.
     * <p>
     * Fleeing citizens are never interrupted or restarted. A fresh remembered attacker or a
     * nearby zombie cluster or close zombie triggers an escape for any personality before
     * ordinary personality traits are applied, while ordinary threats continue to follow the
     * configured reaction. Local zombie scans are cached for one second per citizen and danger
     * memory keeps routines paused for a bounded interval after a critical perception.
     *
     * @param npc citizen being evaluated
     * @param profile personality profile of the citizen
     * @param now current time in milliseconds
     * @param moving whether the citizen is currently moving autonomously
     * @param fleeing whether the citizen is already fleeing
     * @param memory recent combat attacker memory, may be null
     * @return decision for the service, never null
     */
    synchronized Decision decide(Citizen npc, Personalities.Profile profile, long now,
                                 boolean moving, boolean fleeing, CombatMemory memory) {
        if (npc == null || profile == null || fleeing) {
            return Decision.NONE;
        }
        UUID id = npc.id();
        State existing = states.get(id);
        if (existing != null && now < existing.pauseUntil) {
            return new Decision(null, null, true);
        }
        Outcome<IsoPlayer> outcome = evaluate(npc, profile, now, moving, fleeing,
                observer, visibility, randomSource, escapePlanner);
        if (outcome.escape() != null) {
            return new Decision(outcome.escape(), null, false);
        }
        LocalPerception.ThreatScan scan = zombieScan(npc, id, now);
        boolean close = scan.nearest() != null
                && distanceSquared(npc, scan.nearest())
                <= (double) CLOSE_ZOMBIE_RADIUS * CLOSE_ZOMBIE_RADIUS;
        boolean cluster = scan.count() >= CLUSTER_ZOMBIE_COUNT;
        LocalPerception.Threat universal = null;
        if (close || cluster) {
            universal = scan.nearest();
        } else if (memory != null && !memory.expired(now)) {
            universal = new LocalPerception.Threat(memory.attackerX(), memory.attackerY());
        }
        State state = states.get(id);
        if (universal != null) {
            if (state == null) {
                state = new State();
                states.put(id, state);
            }
            state.rememberedThreat = universal;
            state.threatMemoryUntil = addDeadline(now, DANGER_MEMORY_MILLIS);
            int distance = profile.fleeDistance() > 0
                    ? profile.fleeDistance() : DEFAULT_FLEE_DISTANCE;
            Routines.Target escape = escapePlanner == null
                    ? null : escapePlanner.plan(npc, universal, distance);
            if (escape != null) {
                scheduleDangerCooldown(state, now, profile);
                return new Decision(escape, null, false);
            }
            scheduleDangerCooldown(state, now, profile);
            return new Decision(null, null, true);
        }
        if (state != null && state.rememberedThreat != null) {
            if (now < state.threatMemoryUntil) {
                return new Decision(null, null, true);
            }
            state.rememberedThreat = null;
        }
        if (outcome.pause()) {
            return new Decision(null, null, true);
        }
        if (outcome.greet() == null) {
            return Decision.NONE;
        }
        return new Decision(null, outcome.greet(), false);
    }

    /**
     * Returns the last remembered critical threat position while its memory is fresh.
     *
     * @param id citizen identifier, may be null
     * @param now current time in milliseconds
     * @return remembered threat position, or null when no fresh danger memory exists
     */
    synchronized LocalPerception.Threat recentThreat(UUID id, long now) {
        if (id == null) {
            return null;
        }
        State state = states.get(id);
        if (state == null || state.rememberedThreat == null) {
            return null;
        }
        if (now >= state.threatMemoryUntil) {
            state.rememberedThreat = null;
            return null;
        }
        return state.rememberedThreat;
    }

    private LocalPerception.ThreatScan zombieScan(Citizen npc, UUID id, long now) {
        State state = states.get(id);
        if (state != null && now < state.zombieScanDeadline) {
            return state.lastZombieScan == null
                    ? LocalPerception.ThreatScan.none() : state.lastZombieScan;
        }
        if (zombieObserver == null) {
            return LocalPerception.ThreatScan.none();
        }
        if (state == null) {
            state = new State();
            states.put(id, state);
        }
        state.zombieScanDeadline = addDeadline(now, LOCAL_SCAN_INTERVAL_MILLIS);
        LocalPerception.ThreatScan scan;
        try {
            scan = zombieObserver.observe(npc, ZOMBIE_SCAN_RADIUS);
            if (scan == null) {
                scan = LocalPerception.ThreatScan.none();
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to scan nearby zombies for citizen {} ({})", npc.name(), id, e);
            scan = LocalPerception.ThreatScan.none();
        }
        state.lastZombieScan = scan;
        return scan;
    }

    private static double distanceSquared(Citizen npc, LocalPerception.Threat threat) {
        double dx = (double) npc.x() - threat.x();
        double dy = (double) npc.y() - threat.y();
        return dx * dx + dy * dy;
    }

    /**
     * Evaluates one citizen using explicit seams and returns a typed outcome.
     *
     * @param npc citizen being evaluated
     * @param profile personality profile of the citizen
     * @param now current time in milliseconds
     * @param moving whether the citizen is currently moving autonomously
     * @param fleeing whether the citizen is already fleeing
     * @param observer perception seam
     * @param visibility visibility seam used before greeting
     * @param randomSource deterministic random source for social chances
     * @param escapePlanner escape planner used for flight
     * @param <P> type of the social candidate token
     * @return typed outcome for this evaluation, never null
     */
    synchronized <P> Outcome<P> evaluate(Citizen npc, Personalities.Profile profile, long now,
                                         boolean moving, boolean fleeing,
                                         Observer<P> observer, Visibility visibility,
                                         RandomSource randomSource,
                                         EscapePlanner escapePlanner) {
        if (npc == null || profile == null || fleeing) {
            return Outcome.none();
        }
        Personalities.Reaction reaction = profile.reaction();
        boolean dangerEnabled = reaction != null
                && reaction != Personalities.Reaction.IGNORE
                && profile.dangerRadius() > 0;
        boolean socialConfigured = profile.socialChance() > 0.0
                && profile.socialRadius() > 0;
        if (!dangerEnabled && !socialConfigured) {
            return Outcome.none();
        }
        boolean socialEnabled = socialConfigured && !moving;
        if (!dangerEnabled && !socialEnabled) {
            return Outcome.none();
        }
        if (observer == null) {
            return Outcome.none();
        }
        UUID id = npc.id();
        State state = states.get(id);
        if (state != null && now < state.pauseUntil) {
            return Outcome.paused();
        }
        if (state != null && state.pauseUntil != NO_DEADLINE) {
            state.pauseUntil = NO_DEADLINE;
            state.searchDeadline = NO_DEADLINE;
        }
        boolean socialCoolingDown = state != null
                && state.socialReadyAt != NO_DEADLINE
                && now < state.socialReadyAt;
        boolean scanSocial = socialEnabled && !socialCoolingDown;
        if (!dangerEnabled && !scanSocial) {
            return Outcome.none();
        }
        if (state != null && now < state.searchDeadline) {
            return Outcome.none();
        }
        if (state == null) {
            state = new State();
            states.put(id, state);
        }
        state.searchDeadline = addDeadline(now, LOCAL_SCAN_INTERVAL_MILLIS);
        LocalPerception.Sighting<P> sighting = observer.observe(npc, profile,
                dangerEnabled, scanSocial);
        if (sighting == null) {
            return Outcome.none();
        }
        if (dangerEnabled && sighting.threat() != null) {
            if (reaction == Personalities.Reaction.PAUSE) {
                return pause(state, now, profile);
            }
            Routines.Target escape = escapePlanner == null
                    ? null
                    : escapePlanner.plan(npc, sighting.threat(), profile.fleeDistance());
            if (escape != null) {
                scheduleDangerCooldown(state, now, profile);
                return Outcome.escape(escape);
            }
            return pause(state, now, profile);
        }
        if (!scanSocial || sighting.overflow() || sighting.social() == null) {
            return Outcome.none();
        }
        if (state.socialReadyAt != NO_DEADLINE && now < state.socialReadyAt) {
            return Outcome.none();
        }
        if (visibility == null || !visibility.clear(npc.x(), npc.y(), npc.z(),
                sighting.socialX(), sighting.socialY(), sighting.socialZ())) {
            return Outcome.none();
        }
        double chance = profile.socialChance();
        if (chance < 1.0 && (randomSource == null
                || randomSource.nextDouble() >= chance)) {
            return Outcome.none();
        }
        return Outcome.greet(sighting.social());
    }

    /**
     * Records a delivered greeting and starts the personality greeting cooldown.
     *
     * @param id citizen identifier
     * @param now current time in milliseconds
     * @param profile personality profile providing the greeting cooldown
     */
    synchronized void greeted(UUID id, long now, Personalities.Profile profile) {
        if (id == null || profile == null) {
            return;
        }
        long cooldown = profile.socialCooldownMillis();
        if (cooldown <= 0) {
            return;
        }
        State state = states.get(id);
        if (state == null) {
            state = new State();
            states.put(id, state);
        }
        state.socialReadyAt = addDeadline(now, cooldown);
    }

    /**
     * Removes all tracked deadlines for a citizen identifier.
     *
     * @param id citizen identifier to forget, may be null
     */
    synchronized void forget(UUID id) {
        if (id != null) {
            states.remove(id);
        }
    }

    private static <P> Outcome<P> pause(State state, long now,
                                        Personalities.Profile profile) {
        scheduleDangerCooldown(state, now, profile);
        return Outcome.paused();
    }

    private static void scheduleDangerCooldown(State state, long now,
                                               Personalities.Profile profile) {
        state.pauseUntil = addDeadline(now, Math.max(0L, profile.dangerCooldownMillis()));
    }

    private static long addDeadline(long now, long delay) {
        if (delay <= 0) {
            return now;
        }
        long deadline = now + delay;
        return deadline < now ? Long.MAX_VALUE : deadline;
    }

    /**
     * Per-citizen deadlines for local search, social greeting cooldown, and danger pause.
     */
    private static final class State {
        private long searchDeadline = NO_DEADLINE;
        private long socialReadyAt = NO_DEADLINE;
        private long pauseUntil = NO_DEADLINE;
        private long zombieScanDeadline = NO_DEADLINE;
        private long threatMemoryUntil = NO_DEADLINE;
        private LocalPerception.ThreatScan lastZombieScan;
        private LocalPerception.Threat rememberedThreat;
    }
}
