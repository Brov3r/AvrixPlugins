package io.github.brov3r.citizens.npc;

import com.avrix.api.utils.VisibilityUtils;
import com.avrix.api.utils.WorldDistanceUtils;
import io.github.brov3r.citizens.network.Replication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.raknet.UdpConnection;
import zombie.network.ServerMap;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Abstract in-game RPG combat actions, target policy, guard posts and transient attacker memory.
 * <p>
 * Confirmed attackers are retained through weak references together with their active connection
 * ancestry and online identifiers rather than through bare identifiers. Automatic behavior picks
 * at most one target in priority order: the latest active confirmed aggressor, a protected leader's
 * attacker, or a zombie inside the active guard area. Every strike is validated for active
 * identity, mortality, floor, range, cooldown and line of sight before a single abstract effect is
 * applied. Autonomous hits require a suitable loadout and a clear line of fire.
 */
final class CombatActions {

    private static final Logger LOGGER = LoggerFactory.getLogger(CombatActions.class);

    private static final long AGGRESSOR_TTL_MILLIS = 10_000L;
    private static final long SCAN_INTERVAL_MILLIS = 1000L;
    static final float MELEE_RANGE = 2.0f;
    private static final int MIN_GUARD_RADIUS = 1;
    private static final int MAX_GUARD_RADIUS = 8;
    private static final int MAX_GROUP_MEMBERS = 8;

    private final Replication replication;
    private final CitizenIndex index;
    private final Followers followers;
    private final LeaderDefense leaders;
    private final CitizenHit hit;
    private final SurvivorArms arms;
    private final CombatEffects effects = new CombatEffects();
    private final Map<UUID, State> states = new HashMap<>();
    private final Set<UUID> inFlight = new HashSet<>();

    /**
     * Optional effect callback that applies one confirmed strike to another citizen.
     */
    @FunctionalInterface
    interface CitizenHit {

        /**
         * Applies damage to an active mortal citizen target.
         *
         * @param source attacking citizen
         * @param target targeted active mortal citizen
         * @param damage positive abstract RPG damage amount
         * @param now current time in milliseconds
         * @return true when the hit was applied
         */
        boolean apply(Citizen source, Citizen target, int damage, long now);
    }

    /**
     * Creates combat actions backed by the given services.
     *
     * @param replication citizen replication service resolving active citizens and projections
     * @param index indexed citizens resolving current profiles and positions
     * @param followers follower subscriptions for leader protection
     * @param leaders leader aggressor tracker, or null when leader protection is unavailable
     * @param hit callback applying one confirmed strike to another citizen
     * @throws NullPointerException if replication, index, followers or hit is null
     */
    CombatActions(Replication replication, CitizenIndex index, Followers followers,
                  LeaderDefense leaders, CitizenHit hit) {
        this(replication, index, followers, leaders, hit, new SurvivorArms(replication, index, 2));
    }

    CombatActions(Replication replication, CitizenIndex index, Followers followers,
                  LeaderDefense leaders, CitizenHit hit, SurvivorArms arms) {
        this.arms = arms;
        this.replication = Objects.requireNonNull(replication, "replication");
        this.index = Objects.requireNonNull(index, "index");
        this.followers = Objects.requireNonNull(followers, "followers");
        this.leaders = leaders;
        this.hit = Objects.requireNonNull(hit, "hit");
    }

    /**
     * Records one confirmed player or zombie attack against a citizen.
     * <p>
     * The exact attacker instance, online identifier, zombie generation or active connection GUID
     * is retained weakly and revalidated before later use. Unsupported attacker types, missing
     * citizens and invalid or inactive identities are ignored.
     *
     * @param id identifier of the attacked citizen, ignored when null or unknown
     * @param attacker confirmed player or zombie attacker, ignored when null or unsupported
     * @param now current time in milliseconds
     */
    synchronized void attacked(UUID id, IsoGameCharacter attacker, long now) {
        if (id == null || attacker == null || index.get(id) == null) {
            return;
        }
        if (attacker instanceof IsoPlayer player) {
            PlayerIdentity identity = PlayerIdentity.capture(player);
            if (identity == null) {
                return;
            }
            float x = player.getX();
            float y = player.getY();
            float rawZ = player.getZ();
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(rawZ)) {
                return;
            }
            int z = floor(rawZ);
            State state = state(id);
            state.aggressor = new Aggressor(AggressorKind.PLAYER, now, identity, null, null,
                    x, y, z);
            state.playerThreat = new PlayerThreat(identity, now);
            return;
        }
        if (attacker instanceof IsoZombie zombie) {
            ZombieIdentity identity = ZombieIdentity.capture(zombie);
            if (identity == null) {
                return;
            }
            float x = zombie.getX();
            float y = zombie.getY();
            float rawZ = zombie.getZ();
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(rawZ)) {
                return;
            }
            State state = state(id);
            state.aggressor = new Aggressor(AggressorKind.ZOMBIE, now, null, identity, null,
                    x, y, floor(rawZ));
        }
    }

    /**
     * Records one confirmed attack by another citizen against a citizen.
     *
     * @param id identifier of the attacked citizen, ignored when null or unknown
     * @param attacker identifier of the attacking citizen, ignored when null, self or unknown
     * @param now current time in milliseconds
     */
    synchronized void attackedByCitizen(UUID id, UUID attacker, long now) {
        recordCitizenAggressor(id, attacker, now);
    }

    /**
     * Checks whether a citizen is currently in danger for treatment purposes.
     * <p>
     * The check only evaluates remembered threats without touching the world: proximity of a
     * fresh resolved player attacker and recent non-player aggressors is checked within the
     * combat aggressor TTL.
     *
     * @param npc citizen being evaluated, may be null
     * @param radius danger radius in tiles, negative values are rejected
     * @param now current time in milliseconds
     * @return true when a remembered threat is within the radius on the same floor
     */
    synchronized boolean danger(Citizen npc, int radius, long now) {
        if (npc == null || radius < 0) {
            return false;
        }
        UUID id = npc.id();
        State state = states.get(id);
        if (state != null) {
            if (state.playerThreat != null
                    && isFresh(state.playerThreat.recordedAt(), now)
                    && playerThreatNear(npc, state.playerThreat, radius)) {
                return true;
            }
            Aggressor aggressor = state.aggressor;
            if (aggressor != null && aggressor.kind() != AggressorKind.PLAYER
                    && isFresh(aggressor.recordedAt(), now)
                    && aggressorNear(npc, aggressor, radius)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Attempts at most one automatic strike for a citizen using the configured priority.
     * <p>
     * A citizen at or below its retreat health threshold does not strike. The priority order is
     * the latest fresh confirmed aggressor, follower defense for a protected leader, and finally
     * the active guard area. Leader defense and guard share one bounded zombie scan per second,
     * with leader-targeting zombies always attempted before guard candidates.
     *
     * @param npc active citizen attempting the strike, may be null
     * @param rules effective combat rules, may be null or disabled
     * @param now current time in milliseconds
     * @return true only when one strike was successfully applied
     */
    synchronized boolean automatic(Citizen npc, SurvivalRules.Combat rules, long now) {
        return automatic(npc, rules, now, List.of());
    }

    /**
     * Attempts at most one automatic strike including mutual aid for a bounded group of allies.
     * <p>
     * The priority order is the latest fresh confirmed aggressor, a confirmed zombie aggressor
     * of a fresh group member, follower defense for a protected leader, and the active guard
     * area. Group members are inspected through their recorded confirmed aggressors only, at most
     * {@link #MAX_GROUP_MEMBERS} entries per call, without scanning the world or other citizens,
     * and group defense is skipped when self-defense is disabled.
     *
     * @param npc active citizen attempting the strike, may be null
     * @param rules effective combat rules, may be null or disabled
     * @param now current time in milliseconds
     * @param group identifiers of allied group members, may be null or empty
     * @return true only when one strike was successfully applied
     */
    synchronized boolean automatic(Citizen npc, SurvivalRules.Combat rules, long now,
                                   List<UUID> group) {
        if (npc == null || rules == null) {
            return false;
        }
        if (!rules.enabled() || retreats(npc, rules)) {
            return false;
        }
        if (!baseAllowed(npc, rules, now)) {
            return false;
        }
        UUID id = npc.id();
        List<UUID> members = group == null ? List.of() : group;
        boolean groupAid = rules.selfDefense() && !members.isEmpty();
        State state = states.get(id);
        if (state == null && rules.guardRadius() == 0
                && !(rules.protectLeader() && followers.contains(id))
                && !groupAid) {
            return false;
        }
        if (state == null) {
            state = state(id);
        }
        if (state.anchor == null && rules.guardRadius() > 0) {
            state.anchor = new Anchor(npc.x(), npc.y(), npc.z());
        }
        if (rules.selfDefense()) {
            Attempt attempt = latestAggressorStrike(npc, rules, now);
            if (attempt != Attempt.REJECTED) {
                if (attempt == Attempt.SUCCESS) {
                    LOGGER.debug("Citizen {} ({}) auto-attacked a confirmed aggressor in self-defense",
                            npc.name(), id);
                }
                return attempt == Attempt.SUCCESS;
            }
        }
        if (groupAid) {
            Attempt attempt = groupDefenseStrike(npc, rules, now, members);
            if (attempt != Attempt.REJECTED) {
                return attempt == Attempt.SUCCESS;
            }
        }
        GuardZone zone = guardZone(npc, rules, state);
        if (rules.protectLeader()) {
            Attempt attempt = followerDefenseStrike(npc, rules, now, state, zone);
            if (attempt != Attempt.REJECTED) {
                if (attempt == Attempt.SUCCESS) {
                    LOGGER.debug("Citizen {} ({}) auto-attacked while defending its leader",
                            npc.name(), id);
                }
                return attempt == Attempt.SUCCESS;
            }
        }
        Attempt guardAttempt = guardDefenseStrike(npc, rules, now, state, zone);
        if (guardAttempt == Attempt.SUCCESS) {
            LOGGER.debug("Citizen {} ({}) auto-attacked a zombie inside its guard area",
                    npc.name(), id);
        }
        return guardAttempt == Attempt.SUCCESS;
    }

    /**
     * Attempts one explicit strike against a zombie or recently confirmed hostile player.
     *
     * @param npc active citizen performing the strike, may be null
     * @param rules effective combat rules, may be null or disabled
     * @param target zombie or confirmed aggressive player target, may be null
     * @param now current time in milliseconds
     * @return true only when one strike was successfully applied
     */
    synchronized boolean attack(Citizen npc, SurvivalRules.Combat rules, IsoGameCharacter target,
                                long now) {
        if (target == null || !baseAllowed(npc, rules, now)) {
            return false;
        }
        Attempt attempt;
        if (target instanceof IsoZombie zombie) {
            attempt = zombieStrike(npc, rules, zombie, now, false);
        } else if (target instanceof IsoPlayer player) {
            attempt = playerStrike(npc, rules, player, now, false);
        } else {
            return false;
        }
        return attempt == Attempt.SUCCESS;
    }

    /**
     * Attempts one explicit strike against another active mortal citizen.
     *
     * @param npc active citizen performing the strike, may be null
     * @param rules effective combat rules, may be null or disabled
     * @param target identifier of the targeted citizen, may be null
     * @param now current time in milliseconds
     * @return true only when one strike was successfully applied
     */
    synchronized boolean attackCitizen(Citizen npc, SurvivalRules.Combat rules, UUID target,
                                       long now) {
        if (target == null || !baseAllowed(npc, rules, now)) {
            return false;
        }
        return citizenStrike(npc, rules, target, now, false) == Attempt.SUCCESS;
    }

    /**
     * Assigns an explicit session guard area centered on a floor tile.
     *
     * @param npc citizen receiving the guard area, may be null
     * @param x center tile x coordinate
     * @param y center tile y coordinate
     * @param z guard floor, which must equal the citizen floor
     * @param radius guard radius between 1 and 8 tiles inclusive
     * @return true when the guard area was stored, false when rejected
     */
    synchronized boolean guard(Citizen npc, int x, int y, int z, int radius) {
        if (npc == null || z != npc.z() || radius < MIN_GUARD_RADIUS
                || radius > MAX_GUARD_RADIUS) {
            return false;
        }
        State state = state(npc.id());
        state.guard = new Guard(x, y, z, radius);
        return true;
    }

    /**
     * Clears an explicit guard area, returning the citizen to profile defaults.
     *
     * @param id citizen identifier, may be null
     * @return true when an explicit guard area was removed, false otherwise
     */
    synchronized boolean clearGuard(UUID id) {
        if (id == null) {
            return false;
        }
        State state = states.get(id);
        if (state == null || state.guard == null) {
            return false;
        }
        state.guard = null;
        return true;
    }

    /**
     * Removes all runtime combat state of a citizen.
     *
     * @param id citizen identifier, ignored when null
     */
    synchronized void forget(UUID id) {
        if (id != null) {
            states.remove(id);
        }
    }

    /**
     * Discards transient state of inactive citizens while preserving session guard posts and
     * the first active position anchor.
     *
     * @param active predicate returning true for citizens that should keep transient state
     * @throws NullPointerException if active is null
     */
    synchronized void prune(Predicate<UUID> active) {
        Objects.requireNonNull(active, "active");
        Iterator<Map.Entry<UUID, State>> iterator = states.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, State> entry = iterator.next();
            UUID id = entry.getKey();
            if (active.test(id) || inFlight.contains(id)) {
                continue;
            }
            State state = entry.getValue();
            state.clearTransient();
            if (state.guard == null && state.anchor == null) {
                iterator.remove();
            }
        }
    }

    /**
     * Removes all tracked combat state and clears the shared combat effect ledger.
     */
    synchronized void clear() {
        states.clear();
        try {
            effects.clear();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to clear combat effects state", e);
        }
    }

    /**
     * Checks whether the last successful strike of a citizen was ranged.
     *
     * @param id citizen identifier, may be null
     * @return true when the last successful strike was ranged, false otherwise
     */
    synchronized boolean lastRanged(UUID id) {
        if (id == null) {
            return false;
        }
        State state = states.get(id);
        return state != null && state.lastRanged;
    }

    synchronized CombatVisual takeVisual(UUID id) {
        State state = states.get(id);
        if (state == null) {
            return null;
        }
        CombatVisual visual = state.visual;
        state.visual = null;
        return visual;
    }

    synchronized boolean animating(UUID id, long now) {
        State state = states.get(id);
        return state != null && state.holdMillis > 0
                && !cooldownElapsed(true, state.lastStrikeMillis, state.holdMillis, now);
    }

    synchronized void releasePose(UUID id) {
        State state = states.get(id);
        if (state != null) {
            state.holdMillis = 0;
        }
    }

    /**
     * Selects the strike category and damage for a target distance.
     *
     * @param distance horizontal target distance in tiles
     * @param rules effective combat rules, may be null
     * @return selected strike, or null when the target is outside valid range or damage is invalid
     */
    static Strike selectStrike(float distance, SurvivalRules.Combat rules) {
        if (rules == null || !Float.isFinite(distance) || distance < 0f) {
            return null;
        }
        if (distance <= MELEE_RANGE) {
            return rules.meleeDamage() > 0
                    ? new Strike(false, rules.meleeDamage()) : null;
        }
        if (!rules.ranged() || distance > rules.range() || rules.rangedDamage() <= 0) {
            return null;
        }
        return new Strike(true, rules.rangedDamage());
    }

    /**
     * Checks whether a recorded observation is still within the ten second aggressor TTL.
     *
     * @param recordedAtMillis observation time in milliseconds
     * @param nowMillis current time in milliseconds
     * @return true when the observation has not reached the TTL
     */
    static boolean isFresh(long recordedAtMillis, long nowMillis) {
        if (nowMillis <= recordedAtMillis) {
            return true;
        }
        long elapsed = nowMillis - recordedAtMillis;
        return elapsed >= 0L && elapsed < AGGRESSOR_TTL_MILLIS;
    }

    /**
     * Checks whether a citizen is at or below the automatic retreat health threshold.
     *
     * @param npc citizen being evaluated, may be null
     * @param rules effective combat rules, may be null
     * @return true when the citizen should retreat instead of attacking automatically
     */
    static boolean retreats(Citizen npc, SurvivalRules.Combat rules) {
        return npc != null && rules != null && npc.health() <= rules.retreatHealth();
    }

    /**
     * Checks whether a strike cooldown has elapsed.
     *
     * @param hasStruck whether a previous strike was reserved
     * @param lastStrikeMillis time of the previous strike reservation
     * @param cooldownMillis cooldown in milliseconds, non-positive values allow immediate reuse
     * @param nowMillis current time in milliseconds
     * @return true when a new strike may be attempted now
     */
    static boolean cooldownElapsed(boolean hasStruck, long lastStrikeMillis, int cooldownMillis,
                                   long nowMillis) {
        if (!hasStruck || cooldownMillis <= 0) {
            return true;
        }
        if (nowMillis < lastStrikeMillis) {
            return false;
        }
        long elapsed = nowMillis - lastStrikeMillis;
        return elapsed >= 0L && elapsed >= cooldownMillis;
    }

    /**
     * Checks whether a new bounded local scan is due at the current time.
     *
     * @param scanned whether a scan was performed before
     * @param lastScanMillis time of the previous scan
     * @param nowMillis current time in milliseconds
     * @return true when no scan was performed yet or one second has elapsed
     */
    static boolean scanDue(boolean scanned, long lastScanMillis, long nowMillis) {
        if (!scanned) {
            return true;
        }
        if (nowMillis < lastScanMillis) {
            return false;
        }
        long elapsed = nowMillis - lastScanMillis;
        return elapsed >= 0L && elapsed >= SCAN_INTERVAL_MILLIS;
    }

    private Attempt latestAggressorStrike(Citizen npc, SurvivalRules.Combat rules, long now) {
        State state = states.get(npc.id());
        if (state == null || state.aggressor == null) {
            return Attempt.REJECTED;
        }
        Aggressor aggressor = state.aggressor;
        if (!isFresh(aggressor.recordedAt(), now)) {
            return Attempt.REJECTED;
        }
        switch (aggressor.kind()) {
            case PLAYER:
                if (!rules.allowPlayers()) {
                    return Attempt.REJECTED;
                }
                PlayerIdentity identity = aggressor.player();
                IsoPlayer player = identity == null ? null : identity.resolve();
                if (player == null) {
                    return Attempt.REJECTED;
                }
                return playerStrike(npc, rules, player, now, true);
            case ZOMBIE:
                ZombieIdentity zombieIdentity = aggressor.zombie();
                IsoZombie zombie = zombieIdentity == null ? null : zombieIdentity.resolve();
                if (zombie == null) {
                    return Attempt.REJECTED;
                }
                return zombieStrike(npc, rules, zombie, now, true);
            case CITIZEN:
                if (!rules.allowCitizens()) {
                    return Attempt.REJECTED;
                }
                return citizenStrike(npc, rules, aggressor.citizenId(), now, true);
            default:
                return Attempt.REJECTED;
        }
    }

    private Attempt groupDefenseStrike(Citizen npc, SurvivalRules.Combat rules, long now,
                                       List<UUID> members) {
        List<ConfirmedZombie> candidates = new ArrayList<>();
        int inspected = 0;
        int limit = Math.min(members.size(), MAX_GROUP_MEMBERS);
        for (int index = 0; index < members.size() && inspected < limit; index++) {
            UUID member = members.get(index);
            if (member == null || member.equals(npc.id())) {
                continue;
            }
            inspected++;
            State memberState = states.get(member);
            if (memberState == null || memberState.aggressor == null) {
                continue;
            }
            Aggressor aggressor = memberState.aggressor;
            if (aggressor.kind() != AggressorKind.ZOMBIE
                    || !isFresh(aggressor.recordedAt(), now)) {
                continue;
            }
            ZombieIdentity identity = aggressor.zombie();
            IsoZombie zombie = identity == null ? null : identity.resolve();
            if (zombie == null || duplicateCandidate(candidates, zombie)) {
                continue;
            }
            double distance = WorldDistanceUtils.distanceSquared2D(npc.x(), npc.y(),
                    zombie.getX(), zombie.getY());
            candidates.add(new ConfirmedZombie(zombie, member, distance));
        }
        if (candidates.isEmpty()) {
            return Attempt.REJECTED;
        }
        candidates.sort((first, second) -> Double.compare(first.distance(), second.distance()));
        for (ConfirmedZombie candidate : candidates) {
            Attempt attempt = zombieStrike(npc, rules, candidate.zombie(), now, true);
            if (attempt != Attempt.REJECTED) {
                if (attempt == Attempt.SUCCESS) {
                    LOGGER.debug("Citizen {} ({}) auto-attacked a confirmed zombie defending "
                                    + "group member {}",
                            npc.name(), npc.id(), candidate.memberId());
                }
                return attempt;
            }
        }
        return Attempt.REJECTED;
    }

    private static boolean duplicateCandidate(List<ConfirmedZombie> candidates, IsoZombie zombie) {
        for (ConfirmedZombie candidate : candidates) {
            if (candidate.zombie() == zombie) {
                return true;
            }
        }
        return false;
    }

    private Attempt followerDefenseStrike(Citizen npc, SurvivalRules.Combat rules, long now,
                                          State state, GuardZone zone) {
        IsoPlayer leader = followers.player(npc.id());
        if (!alivePlayer(leader)) {
            return Attempt.REJECTED;
        }
        if (leaders != null && rules.allowPlayers()) {
            IsoPlayer aggressor = leaders.aggressor(leader, now);
            if (aggressor != null) {
                Attempt attempt = playerStrike(npc, rules, aggressor, now, true);
                if (attempt != Attempt.REJECTED) {
                    return attempt;
                }
            }
        }
        int scanRadius = Math.min(LocalPerception.MAX_RADIUS, effectiveMaxRange(rules));
        DefenseCandidates candidates = scanDefense(npc, state, now, scanRadius, leader, zone);
        if (candidates.leader != null) {
            Attempt attempt = zombieStrike(npc, rules, candidates.leader, now, true);
            if (attempt != Attempt.REJECTED) {
                return attempt;
            }
        }
        if (candidates.guard != null && candidates.guard != candidates.leader) {
            Attempt attempt = zombieStrike(npc, rules, candidates.guard, now, true);
            if (attempt != Attempt.REJECTED) {
                return attempt;
            }
        }
        return Attempt.REJECTED;
    }

    private Attempt guardDefenseStrike(Citizen npc, SurvivalRules.Combat rules, long now,
                                       State state, GuardZone zone) {
        if (zone == null) {
            return Attempt.REJECTED;
        }
        int scanRadius = Math.min(LocalPerception.MAX_RADIUS, effectiveMaxRange(rules));
        DefenseCandidates candidates = scanDefense(npc, state, now, scanRadius, null, zone);
        if (candidates.guard == null) {
            return Attempt.REJECTED;
        }
        return zombieStrike(npc, rules, candidates.guard, now, true);
    }

    private GuardZone guardZone(Citizen npc, SurvivalRules.Combat rules, State state) {
        Guard guard = state.guard;
        float centerX;
        float centerY;
        int guardFloor;
        int radius;
        if (guard != null) {
            centerX = guard.x() + 0.5f;
            centerY = guard.y() + 0.5f;
            guardFloor = guard.z();
            radius = guard.radius();
        } else if (rules.guardRadius() > 0) {
            Anchor anchor = state.anchor;
            if (anchor == null) {
                anchor = new Anchor(npc.x(), npc.y(), npc.z());
                state.anchor = anchor;
            }
            centerX = anchor.x();
            centerY = anchor.y();
            guardFloor = anchor.z();
            radius = Math.min(rules.guardRadius(), LocalPerception.MAX_RADIUS);
        } else {
            return null;
        }
        if (guardFloor != npc.z() || radius < MIN_GUARD_RADIUS) {
            return null;
        }
        return new GuardZone(centerX, centerY, guardFloor, radius);
    }

    private DefenseCandidates scanDefense(Citizen npc, State state, long now, int radius,
                                          IsoPlayer leader, GuardZone zone) {
        DefenseCandidates candidates = new DefenseCandidates();
        if (radius <= 0 || (leader == null && zone == null)) {
            return candidates;
        }
        if (!scanDue(state.scanned, state.lastScanMillis, now)) {
            if (state.lastScanMillis != now) {
                state.deferredAt = now;
            }
            return candidates;
        }
        ServerMap map = ServerMap.instance;
        if (map == null || map.zombieMap == null) {
            return candidates;
        }
        state.scanned = true;
        state.lastScanMillis = now;
        try {
            LocalPerception.nearestZombie(npc, Math.min(radius, LocalPerception.MAX_RADIUS),
                    candidate -> {
                        if (candidate == null || !sameFloor(candidate.getZ(), npc.z())
                                || !LocalPerception.validZombie(candidate, map)) {
                            return false;
                        }
                        boolean leaderTarget = leader != null && candidate.getTarget() == leader;
                        boolean guardTarget = zone != null && insideGuard(zone, candidate);
                        if (!leaderTarget && !guardTarget) {
                            return false;
                        }
                        if (candidate.isInvulnerable()
                                || !lineOfSight(npc.x(), npc.y(), npc.z(),
                                candidate.getX(), candidate.getY(), candidate.getZ())) {
                            return false;
                        }
                        candidates.consider(candidate, leaderTarget, guardTarget, npc);
                        return true;
                    });
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to scan nearby zombies for citizen {}", npc.id(), e);
            return new DefenseCandidates();
        }
        return candidates;
    }

    private static boolean insideGuard(GuardZone zone, IsoZombie zombie) {
        return sameFloor(zombie.getZ(), zone.floor())
                && WorldDistanceUtils.isWithinRadius(zone.centerX(), zone.centerY(),
                zombie.getX(), zombie.getY(), zone.radius());
    }

    synchronized boolean engage(Citizen npc, SurvivalRules.Combat rules, IsoZombie zombie, long now) {
        return baseAllowed(npc, rules, now) && !retreats(npc, rules)
                && zombieStrike(npc, rules, zombie, now, true) == Attempt.SUCCESS;
    }

    synchronized boolean blocked(UUID id, long now) {
        State state = states.get(id);
        return state != null && state.obstructedAt == now;
    }

    synchronized boolean waitingForScan(UUID id, long now) {
        State state = states.get(id);
        return state != null && state.deferredAt == now;
    }

    private Attempt zombieStrike(Citizen npc, SurvivalRules.Combat rules, IsoZombie zombie,
                                 long now, boolean automatic) {
        if (zombie == null) {
            return Attempt.REJECTED;
        }
        ServerMap map = ServerMap.instance;
        if (!LocalPerception.validZombie(zombie, map)) {
            return Attempt.REJECTED;
        }
        float x = zombie.getX();
        float y = zombie.getY();
        float z = zombie.getZ();
        if (!Float.isFinite(x) || !Float.isFinite(y) || !sameFloor(z, npc.z())) {
            return Attempt.REJECTED;
        }
        Strike strike = selectStrike(WorldDistanceUtils.distance2D(npc.x(), npc.y(), x, y),
                rules);
        if (strike == null) {
            return Attempt.REJECTED;
        }
        if (!lineOfSight(npc.x(), npc.y(), npc.z(), x, y, z)) {
            return Attempt.REJECTED;
        }
        return executeStrike(npc, new CombatVisual(x, y, strike, zombie), rules, now, automatic, zombie,
                () -> effects.zombie(zombie, strike.damage(), now));
    }

    private Attempt playerStrike(Citizen npc, SurvivalRules.Combat rules, IsoPlayer player,
                                 long now, boolean automatic) {
        if (player == null || !rules.allowPlayers() || !alivePlayer(player)
                || Followers.activeConnection(player) == null) {
            return Attempt.REJECTED;
        }
        IsoPlayer leader = followers.player(npc.id());
        if (leader != null && player == leader) {
            return Attempt.REJECTED;
        }
        if (!isConfirmedPlayerAggressor(npc, rules, player, now)) {
            return Attempt.REJECTED;
        }
        float x = player.getX();
        float y = player.getY();
        float z = player.getZ();
        if (!Float.isFinite(x) || !Float.isFinite(y) || !sameFloor(z, npc.z())) {
            return Attempt.REJECTED;
        }
        Strike strike = selectStrike(WorldDistanceUtils.distance2D(npc.x(), npc.y(), x, y),
                rules);
        if (strike == null) {
            return Attempt.REJECTED;
        }
        if (!lineOfSight(npc.x(), npc.y(), npc.z(), x, y, z)) {
            return Attempt.REJECTED;
        }
        IsoPlayer actor = replication.player(npc.id());
        if (actor == null) {
            return Attempt.REJECTED;
        }
        return executeStrike(npc, new CombatVisual(x, y, strike, null), rules, now, automatic, player,
                () -> effects.player(actor, player, strike.damage()));
    }

    private Attempt citizenStrike(Citizen npc, SurvivalRules.Combat rules, UUID targetId,
                                  long now, boolean automatic) {
        if (!rules.allowCitizens() || targetId == null || targetId.equals(npc.id())) {
            return Attempt.REJECTED;
        }
        if (!replication.active(targetId)) {
            return Attempt.REJECTED;
        }
        Citizen target = index.get(targetId);
        if (target == null || !target.mortal() || target.z() != npc.z()) {
            return Attempt.REJECTED;
        }
        Strike strike = selectStrike(WorldDistanceUtils.distance2D(npc.x(), npc.y(),
                target.x(), target.y()), rules);
        if (strike == null) {
            return Attempt.REJECTED;
        }
        if (!lineOfSight(npc.x(), npc.y(), npc.z(), target.x(), target.y(), target.z())) {
            return Attempt.REJECTED;
        }
        return executeStrike(npc, new CombatVisual(target.x(), target.y(), strike, null), rules, now,
                automatic, targetId,
                () -> hit.apply(npc, target, strike.damage(), now));
    }

    private Attempt executeStrike(Citizen npc, CombatVisual visual, SurvivalRules.Combat rules,
                                  long now, boolean automatic, Object target, BooleanSupplier callback) {
        UUID id = npc.id();
        if (inFlight.contains(id)) {
            return Attempt.REJECTED;
        }
        State existing = states.get(id);
        if (existing != null && onCooldown(existing, rules.cooldownMillis(), now)) {
            return Attempt.REJECTED;
        }
        if (visual.strike().ranged() && !FiringLane.clear(npc, visual.x(), visual.y(), target, index)) {
            state(id).obstructedAt = now;
            arms.cancel(id, now);
            return Attempt.REJECTED;
        }
        if (automatic && !arms.prepare(npc, visual, target, now)) {
            return arms.busy(id) ? Attempt.PREPARING : Attempt.REJECTED;
        }
        State state = existing != null ? existing : state(id);
        state.hasStruck = true;
        state.lastStrikeMillis = now;
        state.holdMillis = 0;
        inFlight.add(id);
        boolean succeeded;
        try {
            succeeded = callback.getAsBoolean();
        } catch (RuntimeException e) {
            LOGGER.warn("Combat effect callback failed for citizen {}", id, e);
            succeeded = false;
        } finally {
            inFlight.remove(id);
        }
        if (automatic && visual.strike().ranged()) {
            if (succeeded) {
                arms.fired(id);
            } else {
                arms.cancel(id, now);
            }
        }
        if (succeeded) {
            if (states.get(id) == state) {
                state.lastRanged = visual.strike().ranged();
                state.visual = visual;
                state.holdMillis = CombatVisual.holdMillis(npc.health(), rules.retreatHealth(),
                        rules.cooldownMillis());
            }
            return Attempt.SUCCESS;
        }
        return Attempt.FAILED;
    }

    private boolean baseAllowed(Citizen npc, SurvivalRules.Combat rules, long now) {
        if (npc == null || npc.id() == null || rules == null || !rules.enabled()) {
            return false;
        }
        UUID id = npc.id();
        if (inFlight.contains(id) || !replication.active(id) || index.get(id) == null) {
            return false;
        }
        State state = states.get(id);
        return state == null || !onCooldown(state, rules.cooldownMillis(), now);
    }

    private static boolean onCooldown(State state, int cooldownMillis, long now) {
        return state.hasStruck
                && !cooldownElapsed(true, state.lastStrikeMillis, cooldownMillis, now);
    }

    private boolean isConfirmedPlayerAggressor(Citizen npc, SurvivalRules.Combat rules,
                                               IsoPlayer player, long now) {
        State state = states.get(npc.id());
        if (state != null && state.playerThreat != null) {
            PlayerThreat threat = state.playerThreat;
            if (isFresh(threat.recordedAt(), now) && threat.identity().matches(player)) {
                return true;
            }
        }
        if (!rules.protectLeader() || leaders == null) {
            return false;
        }
        IsoPlayer leader = followers.player(npc.id());
        if (leader == null || leader == player) {
            return false;
        }
        return leaders.aggressor(leader, now) == player;
    }

    private void recordCitizenAggressor(UUID targetId, UUID attackerId, long now) {
        if (targetId == null || attackerId == null || targetId.equals(attackerId)) {
            return;
        }
        Citizen target = index.get(targetId);
        Citizen attacker = index.get(attackerId);
        if (target == null || attacker == null) {
            return;
        }
        State state = state(targetId);
        state.aggressor = new Aggressor(AggressorKind.CITIZEN, now, null, null, attackerId,
                attacker.x(), attacker.y(), attacker.z());
    }

    private boolean playerThreatNear(Citizen npc, PlayerThreat threat, int radius) {
        if (threat == null) {
            return false;
        }
        IsoPlayer player = threat.identity().resolve();
        if (player == null) {
            return false;
        }
        float rawZ = player.getZ();
        return Float.isFinite(rawZ)
                && near(npc, player.getX(), player.getY(), floor(rawZ), radius);
    }

    private boolean aggressorNear(Citizen npc, Aggressor aggressor, int radius) {
        switch (aggressor.kind()) {
            case PLAYER:
                PlayerIdentity playerIdentity = aggressor.player();
                IsoPlayer player = playerIdentity == null ? null : playerIdentity.resolve();
                if (player != null) {
                    float rawZ = player.getZ();
                    return Float.isFinite(rawZ)
                            && near(npc, player.getX(), player.getY(), floor(rawZ), radius);
                }
                return near(npc, aggressor.x(), aggressor.y(), aggressor.z(), radius);
            case ZOMBIE:
                ZombieIdentity zombieIdentity = aggressor.zombie();
                IsoZombie zombie = zombieIdentity == null ? null : zombieIdentity.resolve();
                if (zombie != null) {
                    float rawZ = zombie.getZ();
                    return Float.isFinite(rawZ)
                            && near(npc, zombie.getX(), zombie.getY(), floor(rawZ), radius);
                }
                return near(npc, aggressor.x(), aggressor.y(), aggressor.z(), radius);
            case CITIZEN:
                UUID attackerId = aggressor.citizenId();
                Citizen attacker = attackerId == null ? null : index.get(attackerId);
                if (attacker != null) {
                    return near(npc, attacker.x(), attacker.y(), attacker.z(), radius);
                }
                return near(npc, aggressor.x(), aggressor.y(), aggressor.z(), radius);
            default:
                return false;
        }
    }

    private State state(UUID id) {
        State state = states.get(id);
        if (state == null) {
            state = new State();
            states.put(id, state);
        }
        return state;
    }

    private static int effectiveMaxRange(SurvivalRules.Combat rules) {
        if (rules == null) {
            return 0;
        }
        int melee = Math.round(MELEE_RANGE);
        if (!rules.ranged()) {
            return melee;
        }
        return Math.max(melee, Math.min(LocalPerception.MAX_RADIUS, rules.range()));
    }

    private static boolean near(Citizen npc, float x, float y, int z, int radius) {
        if (npc == null || !Float.isFinite(x) || !Float.isFinite(y) || z != npc.z()) {
            return false;
        }
        return WorldDistanceUtils.isWithinRadius(npc.x(), npc.y(), x, y, radius);
    }

    private static boolean sameFloor(float targetZ, int floor) {
        return Float.isFinite(targetZ) && floor(targetZ) == floor;
    }

    private static int floor(float z) {
        return (int) Math.floor(z);
    }

    private static boolean lineOfSight(float fromX, float fromY, float fromZ, float toX,
                                       float toY, float toZ) {
        return VisibilityUtils.hasLineOfSight(fromX, fromY, fromZ, toX, toY, toZ);
    }

    private static boolean alivePlayer(IsoPlayer player) {
        return player != null && !player.isAnimal() && !player.isDead() && player.isAlive();
    }

    /**
     * Result of one strike attempt.
     */
    private enum Attempt {
        /** The survivor is aiming or reloading, with no damage or cooldown yet. */
        PREPARING,
        /**
         * Validation rejected the strike before any effect callback.
         */
        REJECTED,
        /**
         * The effect callback was invoked and succeeded.
         */
        SUCCESS,
        /**
         * The effect callback was invoked and failed or threw.
         */
        FAILED
    }

    /**
     * Selected abstract strike category and damage.
     *
     * @param ranged whether the strike is ranged
     * @param damage positive abstract RPG damage amount
     */
    record Strike(boolean ranged, int damage) {
    }

    private enum AggressorKind {
        /** Confirmed real player attacker retained weakly with connection identity. */
        PLAYER,
        /** Confirmed zombie attacker retained weakly with online id and generation. */
        ZOMBIE,
        /** Confirmed citizen attacker referenced by citizen identifier. */
        CITIZEN
    }

    private record Aggressor(AggressorKind kind, long recordedAt, PlayerIdentity player,
                             ZombieIdentity zombie, UUID citizenId, float x, float y, int z) {
    }

    private record PlayerThreat(PlayerIdentity identity, long recordedAt) {
    }

    private record Anchor(float x, float y, int z) {
    }

    private record Guard(int x, int y, int z, int radius) {
    }

    private record GuardZone(float centerX, float centerY, int floor, int radius) {
    }

    private record ConfirmedZombie(IsoZombie zombie, UUID memberId, double distance) {
    }

    private static final class DefenseCandidates {
        private IsoZombie leader;
        private double leaderDistance = Double.POSITIVE_INFINITY;
        private IsoZombie guard;
        private double guardDistance = Double.POSITIVE_INFINITY;

        private void consider(IsoZombie candidate, boolean leaderTarget, boolean guardTarget,
                              Citizen npc) {
            double distance = WorldDistanceUtils.distanceSquared2D(npc.x(), npc.y(),
                    candidate.getX(), candidate.getY());
            if (leaderTarget && (leader == null || distance < leaderDistance)) {
                leader = candidate;
                leaderDistance = distance;
            }
            if (guardTarget && (guard == null || distance < guardDistance)) {
                guard = candidate;
                guardDistance = distance;
            }
        }
    }

    private static final class PlayerIdentity {
        private final WeakReference<IsoPlayer> player;
        private final short onlineId;
        private final long connectionGuid;

        private PlayerIdentity(WeakReference<IsoPlayer> player, short onlineId,
                               long connectionGuid) {
            this.player = player;
            this.onlineId = onlineId;
            this.connectionGuid = connectionGuid;
        }

        private static PlayerIdentity capture(IsoPlayer player) {
            if (!alivePlayer(player)) {
                return null;
            }
            UdpConnection connection = Followers.activeConnection(player);
            if (connection == null) {
                return null;
            }
            return new PlayerIdentity(new WeakReference<>(player), player.getOnlineID(),
                    connection.getConnectedGUID());
        }

        private IsoPlayer resolve() {
            IsoPlayer current = player.get();
            if (!alivePlayer(current) || current.getOnlineID() != onlineId) {
                return null;
            }
            UdpConnection connection = Followers.activeConnection(current);
            if (connection == null || connection.getConnectedGUID() != connectionGuid) {
                return null;
            }
            return current;
        }

        private boolean matches(IsoPlayer candidate) {
            return candidate != null && resolve() == candidate;
        }
    }

    private static final class ZombieIdentity {
        private final WeakReference<IsoZombie> zombie;
        private final short onlineId;
        private final int generation;

        private ZombieIdentity(WeakReference<IsoZombie> zombie, short onlineId, int generation) {
            this.zombie = zombie;
            this.onlineId = onlineId;
            this.generation = generation;
        }

        private static ZombieIdentity capture(IsoZombie zombie) {
            if (zombie == null) {
                return null;
            }
            ServerMap map = ServerMap.instance;
            if (!LocalPerception.validZombie(zombie, map)) {
                return null;
            }
            return new ZombieIdentity(new WeakReference<>(zombie), zombie.getOnlineID(),
                    zombie.getID());
        }

        private IsoZombie resolve() {
            IsoZombie current = zombie.get();
            if (current == null || current.getOnlineID() != onlineId
                    || current.getID() != generation) {
                return null;
            }
            if (!LocalPerception.validZombie(current, ServerMap.instance)) {
                return null;
            }
            return current;
        }
    }

    private static final class State {
        private long deferredAt = Long.MIN_VALUE;
        private long obstructedAt = Long.MIN_VALUE;
        private Aggressor aggressor;
        private PlayerThreat playerThreat;
        private Guard guard;
        private Anchor anchor;
        private boolean hasStruck;
        private long lastStrikeMillis;
        private boolean lastRanged;
        private CombatVisual visual;
        private int holdMillis;
        private boolean scanned;
        private long lastScanMillis;

        private void clearTransient() {
            deferredAt = Long.MIN_VALUE;
            aggressor = null;
            playerThreat = null;
            hasStruck = false;
            lastStrikeMillis = 0L;
            lastRanged = false;
            visual = null;
            holdMillis = 0;
            scanned = false;
            lastScanMillis = 0L;
        }
    }
}
