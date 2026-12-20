package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.CitizenActivity;
import io.github.brov3r.citizens.network.Replication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Bounded injury recovery for mortal citizens.
 * <p>
 * Recovery tracks per-citizen injury timing, shelter attempts and a single bandage attempt.
 * It never scans for shelter or starts treatment for citizens that are not hurt, requires a quiet
 * window after danger or a hit, and interrupts an in-flight attempt on a new hit, danger, position
 * change, cancellation or lost projection without stopping independent activities. A successful
 * heal is granted only on a later bounded decision after the same animation completed naturally,
 * the same projection is still present and safety is still satisfied. Heals are followed by a
 * cooldown that cannot be bypassed by cancellation or a new hit.
 */
final class Recovery {

    private static final Logger LOGGER = LoggerFactory.getLogger(Recovery.class);
    private static final long NO_DEADLINE = Long.MIN_VALUE;
    private static final int MAX_SHELTER_ATTEMPTS = 3;
    private static final int MAX_SHELTER_FAILURES = 6;
    private static final int MAX_SHELTER_BACKOFF_SHIFT = 4;
    private static final long MIN_SHELTER_RETRY_MILLIS = 1000L;
    private static final long MAX_SHELTER_RETRY_MILLIS = 120_000L;
    private static final long SHELTER_EXHAUSTED_COOLDOWN_MILLIS = 120_000L;
    private static final long SHELTER_LOG_THROTTLE_MILLIS = 5000L;
    private static final Decision IDLE = new Decision(false, null, 0);
    private static final Decision BUSY = new Decision(true, null, 0);

    private final Safety safety;
    private final ShelterFinder shelterFinder;
    private final Projection projection;
    private final Animation animation;
    private final Predicate<UUID> performing;
    private final Map<UUID, State> states = new HashMap<>();

    /**
     * Creates recovery backed by the given replication service and default shelter checks.
     *
     * @param replication replication service used to play bandage animations and resolve the
     *                    current citizen projection
     * @throws NullPointerException if replication is null
     */
    Recovery(Replication replication) {
        this(Objects.requireNonNull(replication, "replication"), true);
    }

    private Recovery(Replication replication, boolean defaults) {
        this((npc, radius) -> Shelter.safe(npc, radius, replication.player(npc.id())),
                (npc, radius, attempt) -> Shelter.find(npc, radius, attempt,
                        replication.player(npc.id())),
                id -> replication.player(id),
                (id, activity, durationMillis, now, completed) ->
                        replication.play(id, activity, durationMillis, now, completed),
                replication::performing);
    }

    /**
     * Creates recovery with explicit seams used by tests and callers without a real game world.
     * <p>
     * The bandage animation is assumed to remain performing until its completion callback or until
     * the attempt is interrupted.
     *
     * @param safety decides whether the citizen is currently safe
     * @param shelterFinder searches for a shelter target for a sequential attempt index
     * @param projection returns the current citizen projection token, or null when lost
     * @param animation starts the bandage animation and invokes the completion callback on
     *                  natural expiry
     * @throws NullPointerException if any seam is null
     */
    Recovery(Safety safety, ShelterFinder shelterFinder, Projection projection,
             Animation animation) {
        this(safety, shelterFinder, projection, animation, id -> true);
    }

    /**
     * Creates recovery with explicit seams including the animation performing check.
     *
     * @param safety decides whether the citizen is currently safe
     * @param shelterFinder searches for a shelter target for a sequential attempt index
     * @param projection returns the current citizen projection token, or null when lost
     * @param animation starts the bandage animation and invokes the completion callback on
     *                  natural expiry
     * @param performing returns true while the citizen still has a performing animation
     * @throws NullPointerException if any seam is null
     */
    Recovery(Safety safety, ShelterFinder shelterFinder, Projection projection,
             Animation animation, Predicate<UUID> performing) {
        this.safety = Objects.requireNonNull(safety, "safety");
        this.shelterFinder = Objects.requireNonNull(shelterFinder, "shelterFinder");
        this.projection = Objects.requireNonNull(projection, "projection");
        this.animation = Objects.requireNonNull(animation, "animation");
        this.performing = Objects.requireNonNull(performing, "performing");
    }

    /**
     * Records a new hit and interrupts any in-flight bandage attempt of the citizen.
     * <p>
     * A new hit restarts the quiet window, interrupts an in-flight bandage attempt and preserves
     * the active shelter route, retry delay, failure budget and any active heal cooldown.
     *
     * @param id identifier of the hurt citizen, ignored when null
     * @param now current time in milliseconds
     */
    synchronized void hurt(UUID id, long now) {
        if (id == null) {
            return;
        }
        State state = state(id);
        state.lastThreatAt = now;
        abortTreatment(id, state, "hit");
    }

    /**
     * Cancels the current recovery episode of the citizen without stopping independent activities.
     * <p>
     * The in-flight bandage attempt and any own shelter route are interrupted, while the heal
     * cooldown and quiet timing are preserved so a cancellation cannot bypass them.
     *
     * @param id identifier of the citizen, ignored when null or not tracked
     */
    synchronized void cancel(UUID id) {
        if (id == null) {
            return;
        }
        State state = states.get(id);
        if (state == null) {
            return;
        }
        abortTreatment(id, state, "cancelled");
        resetShelterProgress(state);
    }

    /**
     * Removes all runtime recovery state of the citizen, including any active cooldown.
     *
     * @param id identifier of the citizen, ignored when null
     */
    synchronized void forget(UUID id) {
        if (id != null) {
            states.remove(id);
        }
    }

    /**
     * Removes all runtime recovery state for every citizen.
     */
    synchronized void clear() {
        states.clear();
    }

    /**
     * Checks whether the citizen currently has a bandage attempt in progress or awaiting its
     * completion check.
     *
     * @param id identifier of the citizen, may be null
     * @return true when a bandage attempt is currently tracked for the citizen
     */
    synchronized boolean treating(UUID id) {
        if (id == null) {
            return false;
        }
        State state = states.get(id);
        return state != null && state.treatment != null;
    }

    /**
     * Discards recovery state for citizens that are no longer active using monotonic time.
     * <p>
     * Inactive citizens lose their active treatment and shelter route, but an unexpired heal
     * cooldown is preserved until it expires.
     *
     * @param active predicate returning true for citizens that should keep their state
     * @throws NullPointerException if active is null
     */
    synchronized void prune(Predicate<UUID> active) {
        prune(active, nowMillis());
    }

    /**
     * Discards recovery state for citizens that are no longer active at the given time.
     * <p>
     * Inactive citizens have their treatment and shelter route invalidated. Their state is kept
     * only while an unexpired heal cooldown still needs to be enforced; otherwise it is removed.
     *
     * @param active predicate returning true for citizens that should keep their state
     * @param now current time in milliseconds
     * @throws NullPointerException if active is null
     */
    synchronized void prune(Predicate<UUID> active, long now) {
        Objects.requireNonNull(active, "active");
        Iterator<Map.Entry<UUID, State>> iterator = states.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, State> entry = iterator.next();
            if (active.test(entry.getKey())) {
                continue;
            }
            State state = entry.getValue();
            clearEpisode(entry.getKey(), state);
            if (state.cooldownUntil == NO_DEADLINE || now >= state.cooldownUntil) {
                iterator.remove();
            }
        }
    }

    /**
     * Produces one bounded recovery decision for an autonomy candidate.
     * <p>
     * Healthy, non-mortal or disabled citizens return an idle decision without any shelter scan.
     * Danger aborts treatment and never starts a shelter detour. A hurt mortal citizen at or below
     * the health threshold seeks shelter when unsafe and returns a shelter target only when a path
     * is available and no own shelter route is already moving. Failed shelter attempts and their
     * increasing backoff return idle decisions so normal routines remain available, with shelter
     * retries spaced by at least one second and bounded by a finite failure budget. Once safe and
     * quiet after hits and danger, a bandage animation is started at most once per attempt. The heal is
     * granted only on a decision after that same animation completed naturally, its duration
     * elapsed, the same projection and position remain current, and safety and cooldown checks
     * still pass. A missing performing animation or safety failure interrupts an active attempt
     * and restarts the quiet window. Interrupted or superseded attempts never heal.
     *
     * @param npc citizen being evaluated, may be null
     * @param settings healing settings, may be null
     * @param now current time in milliseconds
     * @param danger whether danger is currently perceived near the citizen
     * @param moving whether the citizen is already en route to a shelter
     * @param pathAvailable whether a movement path can currently be started
     * @return recovery decision for the service, never null
     */
    synchronized Decision decide(Citizen npc, SurvivalRules.Healing settings, long now,
                                 boolean danger, boolean moving, boolean pathAvailable) {
        if (npc == null || settings == null) {
            return IDLE;
        }
        UUID id = npc.id();
        State existing = states.get(id);
        if (!settings.enabled()) {
            if (existing != null) {
                clearEpisode(id, existing);
            }
            return IDLE;
        }
        if (!npc.mortal() || npc.health() > settings.threshold()) {
            if (existing != null) {
                clearEpisode(id, existing);
                expireCooldown(existing, now);
            }
            return IDLE;
        }
        State state = existing == null ? state(id) : existing;
        state.name = npc.name();
        state.health = npc.health();
        if (danger) {
            state.lastThreatAt = now;
            abortTreatment(id, state, "danger");
            return BUSY;
        }
        if (state.treatment != null) {
            Attempt attempt = state.treatment;
            if (!attempt.completed && !performing.test(id)) {
                abortTreatment(id, state, "animation interrupted");
                state.lastThreatAt = now;
                return BUSY;
            }
            if (!samePosition(npc, attempt)) {
                abortTreatment(id, state, "position changed");
                return BUSY;
            }
            if (!sameProjection(id, attempt)) {
                abortTreatment(id, state, "projection changed");
                return BUSY;
            }
        }
        if (!safety.safe(npc, settings.safeRadius())) {
            if (state.treatment != null) {
                state.lastThreatAt = now;
                abortTreatment(id, state, "left shelter");
            }
            return shelter(state, npc, settings, now, moving, pathAvailable);
        }
        resetShelterProgress(state);
        if (moving) {
            return BUSY;
        }
        if (!quietElapsed(state, now, settings.delayMillis())) {
            abortTreatment(id, state, "quiet window restarted");
            return BUSY;
        }
        if (coolingDown(state, now)) {
            abortTreatment(id, state, "healing cooldown");
            return BUSY;
        }
        if (state.treatment != null) {
            Attempt attempt = state.treatment;
            if (!attempt.completed || now < attempt.readyAt) {
                return BUSY;
            }
            state.treatment = null;
            int healed = Math.max(0, settings.amount());
            if (healed > 0) {
                state.cooldownUntil = addDeadline(now,
                        Math.max(0L, (long) settings.cooldownMillis()));
            }
            LOGGER.debug("Citizen {} ({}) at {} HP completed bandage treatment, healed {} HP",
                    state.name, id, npc.health(), healed);
            return new Decision(true, null, healed);
        }
        Object currentProjection = projection.current(id);
        if (currentProjection == null) {
            return BUSY;
        }
        long durationMillis = (long) settings.durationMillis();
        long readyAt = addDeadline(now, Math.max(0L, durationMillis));
        Attempt attempt = new Attempt(currentProjection, npc.x(), npc.y(), npc.z(), readyAt);
        state.treatment = attempt;
        boolean started;
        try {
            started = animation.play(id, CitizenActivity.BANDAGE, durationMillis, now,
                    () -> completed(id, state, attempt));
        } catch (RuntimeException e) {
            if (state.treatment == attempt) {
                state.treatment = null;
            }
            throw e;
        }
        if (!started) {
            if (state.treatment == attempt) {
                state.treatment = null;
            }
            return BUSY;
        }
        LOGGER.debug("Citizen {} ({}) at {} HP started bandage treatment at ({}, {}, {})",
                state.name, id, npc.health(), npc.x(), npc.y(), npc.z());
        return BUSY;
    }

    private Decision shelter(State state, Citizen npc, SurvivalRules.Healing settings, long now,
                             boolean moving, boolean pathAvailable) {
        if (moving) {
            return BUSY;
        }
        if (state.routeActive) {
            state.routeActive = false;
            advanceShelterAttempt(state, npc, now, settings.delayMillis());
            logShelterFailure(state, npc, "route ended without safe arrival", now);
            return IDLE;
        }
        if (state.shelterFailures >= MAX_SHELTER_FAILURES) {
            if (!state.exhausted) {
                markExhausted(state, npc, now);
            } else if (canRetryExhausted(state, npc, settings, now)) {
                resetShelterProgress(state);
            } else {
                return IDLE;
            }
        }
        if (now < state.shelterReadyAt) {
            return IDLE;
        }
        if (!pathAvailable) {
            return BUSY;
        }
        int attempt = state.shelterAttempt;
        Routines.Target target = shelterFinder.find(npc, settings.shelterRadius(), attempt);
        if (target != null) {
            state.routeActive = true;
            logTarget(state, npc, target, now);
            return new Decision(true, target, 0);
        }
        advanceShelterAttempt(state, npc, now, settings.delayMillis());
        logShelterFailure(state, npc, "no reachable shelter for attempt " + attempt, now);
        return IDLE;
    }

    private static void advanceShelterAttempt(State state, Citizen npc, long now,
                                              int delayMillis) {
        state.shelterAttempt++;
        if (state.shelterAttempt >= MAX_SHELTER_ATTEMPTS) {
            state.shelterAttempt = 0;
        }
        if (state.shelterFailures < MAX_SHELTER_FAILURES) {
            state.shelterFailures++;
        }
        if (state.shelterFailures >= MAX_SHELTER_FAILURES) {
            markExhausted(state, npc, now);
        }
        long base = Math.max(MIN_SHELTER_RETRY_MILLIS, (long) delayMillis);
        int shift = Math.min(Math.max(0, state.shelterFailures - 1) / MAX_SHELTER_ATTEMPTS,
                MAX_SHELTER_BACKOFF_SHIFT);
        long retryMillis = Math.min(MAX_SHELTER_RETRY_MILLIS, base << shift);
        if (retryMillis < base) {
            retryMillis = base;
        }
        state.shelterReadyAt = addDeadline(now, retryMillis);
    }

    private static void markExhausted(State state, Citizen npc, long now) {
        LOGGER.debug("Citizen {} ({}) shelter retry limit reached after {} failures at ({}, {}, {})",
                npc.name(), npc.id(), state.shelterFailures, npc.x(), npc.y(), npc.z());
        state.exhausted = true;
        state.exhaustedAt = now;
        state.exhaustedX = tile(npc.x());
        state.exhaustedY = tile(npc.y());
        state.exhaustedZ = npc.z();
    }

    private static boolean canRetryExhausted(State state, Citizen npc,
                                            SurvivalRules.Healing settings, long now) {
        if (npc.z() != state.exhaustedZ) {
            return true;
        }
        int dx = tile(npc.x()) - state.exhaustedX;
        int dy = tile(npc.y()) - state.exhaustedY;
        int distance = Math.max(1, settings.shelterRadius() / 2);
        if (dx * dx + dy * dy >= distance * distance) {
            return true;
        }
        return state.exhaustedAt != NO_DEADLINE
                && now >= addDeadline(state.exhaustedAt, SHELTER_EXHAUSTED_COOLDOWN_MILLIS);
    }

    private static void resetShelterProgress(State state) {
        state.routeActive = false;
        state.shelterAttempt = 0;
        state.shelterFailures = 0;
        state.shelterReadyAt = NO_DEADLINE;
        state.exhausted = false;
        state.exhaustedAt = NO_DEADLINE;
        state.exhaustedX = 0;
        state.exhaustedY = 0;
        state.exhaustedZ = 0;
    }

    private static int tile(float coordinate) {
        return (int) Math.floor(coordinate);
    }

    private static void logTarget(State state, Citizen npc, Routines.Target target, long now) {
        if (!shouldLog(state.lastTargetLogAt, now)) {
            return;
        }
        state.lastTargetLogAt = now;
        LOGGER.debug("Citizen {} ({}) at {} HP selected shelter target ({}, {}) approach={}",
                npc.name(), npc.id(), npc.health(), target.x(), target.y(), target.approach());
    }

    private static void logShelterFailure(State state, Citizen npc, String reason, long now) {
        if (!shouldLog(state.lastFailureLogAt, now)) {
            return;
        }
        state.lastFailureLogAt = now;
        LOGGER.debug("Citizen {} ({}) at {} HP shelter unavailable: {} (attempt={}, failures={})",
                npc.name(), npc.id(), npc.health(), reason, state.shelterAttempt,
                state.shelterFailures);
    }

    private static boolean shouldLog(long lastLogAt, long now) {
        return lastLogAt == NO_DEADLINE || now < lastLogAt
                || now - lastLogAt >= SHELTER_LOG_THROTTLE_MILLIS;
    }

    private synchronized void completed(UUID id, State state, Attempt attempt) {
        if (states.get(id) != state || state.treatment != attempt) {
            return;
        }
        attempt.completed = true;
        LOGGER.debug("Citizen {} ({}) at {} HP completed bandage animation",
                state.name, id, state.health);
    }

    private boolean sameProjection(UUID id, Attempt attempt) {
        Object current = projection.current(id);
        return current != null && current == attempt.projection;
    }

    private static boolean samePosition(Citizen npc, Attempt attempt) {
        return Float.compare(npc.x(), attempt.x) == 0
                && Float.compare(npc.y(), attempt.y) == 0
                && npc.z() == attempt.z;
    }

    private static boolean quietElapsed(State state, long now, int delayMillis) {
        if (state.lastThreatAt == NO_DEADLINE || delayMillis <= 0) {
            return true;
        }
        return now >= addDeadline(state.lastThreatAt, (long) delayMillis);
    }

    private static boolean coolingDown(State state, long now) {
        if (state.cooldownUntil == NO_DEADLINE) {
            return false;
        }
        if (now >= state.cooldownUntil) {
            state.cooldownUntil = NO_DEADLINE;
            return false;
        }
        return true;
    }

    private static void expireCooldown(State state, long now) {
        if (state.cooldownUntil != NO_DEADLINE && now >= state.cooldownUntil) {
            state.cooldownUntil = NO_DEADLINE;
        }
    }

    private void clearEpisode(UUID id, State state) {
        abortTreatment(id, state, "episode cleared");
        resetShelterProgress(state);
        state.lastThreatAt = NO_DEADLINE;
    }

    private static void abortTreatment(UUID id, State state, String reason) {
        if (state.treatment == null) {
            return;
        }
        state.treatment = null;
        LOGGER.debug("Citizen {} ({}) at {} HP aborted bandage treatment: {}",
                state.name, id, state.health, reason);
    }

    private static long nowMillis() {
        return System.nanoTime() / 1_000_000L;
    }

    private State state(UUID id) {
        State state = states.get(id);
        if (state == null) {
            state = new State();
            states.put(id, state);
        }
        return state;
    }

    private static long addDeadline(long now, long delay) {
        if (delay <= 0L) {
            return now;
        }
        long deadline = now + delay;
        return deadline < now ? Long.MAX_VALUE : deadline;
    }

    /**
     * Decision returned for one recovery evaluation.
     *
     * @param busy whether the service should keep the citizen's routine interrupted
     * @param target shelter destination to route the citizen to, or null when none is required
     * @param healed positive health delta for the service to apply, or zero when no heal is
     *               granted
     */
    record Decision(boolean busy, Routines.Target target, int healed) {
    }

    /**
     * Injectable check deciding whether a citizen is currently safe.
     */
    @FunctionalInterface
    interface Safety {

        /**
         * Checks whether the citizen is currently in a safe loaded room.
         *
         * @param npc citizen being checked
         * @param safeRadius safety radius in tiles
         * @return true when the citizen is currently safe
         */
        boolean safe(Citizen npc, int safeRadius);
    }

    /**
     * Injectable shelter search seam used for sequential nearest shelter attempts.
     */
    @FunctionalInterface
    interface ShelterFinder {

        /**
         * Finds the shelter destination for the given attempt index.
         *
         * @param npc citizen seeking shelter
         * @param radius shelter search radius in tiles
         * @param attempt sequential attempt index between zero and two inclusive
         * @return shelter destination, or null when no destination exists for this attempt
         */
        Routines.Target find(Citizen npc, int radius, int attempt);
    }

    /**
     * Injectable citizen projection seam used to detect lost or replaced projections.
     */
    @FunctionalInterface
    interface Projection {

        /**
         * Returns the current projection token of the citizen.
         *
         * @param id citizen identifier
         * @return current projection token, or null when the projection is lost
         */
        Object current(UUID id);
    }

    /**
     * Injectable bandage animation seam.
     */
    @FunctionalInterface
    interface Animation {

        /**
         * Starts the bandage animation for a citizen.
         *
         * @param id citizen identifier
         * @param activity animation activity to play
         * @param durationMillis animation duration in milliseconds
         * @param now current time in milliseconds
         * @param completed callback invoked only when the animation expires naturally
         * @return true when the animation was started, false when it could not be sent
         */
        boolean play(UUID id, CitizenActivity activity, long durationMillis, long now,
                     Runnable completed);
    }

    /**
     * Per-citizen bounded recovery state.
     */
    private static final class State {
        private String name = "unknown";
        private int health = -1;
        private long lastThreatAt = NO_DEADLINE;
        private long cooldownUntil = NO_DEADLINE;
        private long lastTargetLogAt = NO_DEADLINE;
        private long lastFailureLogAt = NO_DEADLINE;
        private int shelterAttempt;
        private int shelterFailures;
        private long shelterReadyAt = NO_DEADLINE;
        private boolean routeActive;
        private boolean exhausted;
        private long exhaustedAt = NO_DEADLINE;
        private int exhaustedX;
        private int exhaustedY;
        private int exhaustedZ;
        private Attempt treatment;
    }

    /**
     * One bandage attempt with its captured identity, position and readiness time.
     */
    private static final class Attempt {
        private final Object projection;
        private final float x;
        private final float y;
        private final int z;
        private final long readyAt;
        private boolean completed;

        private Attempt(Object projection, float x, float y, int z, long readyAt) {
            this.projection = projection;
            this.x = x;
            this.y = y;
            this.z = z;
            this.readyAt = readyAt;
        }
    }
}
