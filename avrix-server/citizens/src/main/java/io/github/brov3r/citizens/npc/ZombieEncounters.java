package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.network.Replication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.LosUtil;
import zombie.network.NetworkVariables;
import zombie.network.PacketTypes;
import zombie.network.ServerMap;
import zombie.network.packets.INetworkPacket;
import zombie.network.packets.character.ZombieControlPacket;
import zombie.network.packets.character.ZombiePacket;
import zombie.network.packets.character.ZombieSynchronizationPacket;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Bounded game-thread coordination of zombie targets and attack validation for replicated citizens.
 */
final class ZombieEncounters {

    private static final Logger LOGGER = LoggerFactory.getLogger(ZombieEncounters.class);

    private final LinkedHashMap<Short, Assignment> assignments = new LinkedHashMap<>();
    private final LinkedHashMap<Short, AttackRecord> attacks = new LinkedHashMap<>();
    private final LinkedHashMap<Short, Observation> observations = new LinkedHashMap<>();
    private int cursor;

    /**
     * Creates an empty encounter coordinator.
     */
    ZombieEncounters() {
    }

    /**
     * Refreshes a bounded round-robin subset of active zombie-visible citizens.
     *
     * @param replication citizen replication service providing active ids, players, and visibility
     * @param index citizen index providing current zombie visibility state
     * @param now current time in milliseconds
     */
    synchronized void refresh(Replication replication, CitizenIndex index, long now) {
        purge(now);
        if (replication == null || index == null) {
            return;
        }
        List<UUID> activeIds = replication.activeIds();
        if (activeIds == null || activeIds.isEmpty()) {
            cursor = 0;
            return;
        }
        IsoCell cell = IsoWorld.instance.currentCell;
        if (cell == null) {
            return;
        }
        int size = activeIds.size();
        int start = Math.floorMod(cursor, size);
        int scanned = 0;
        int citizens = 0;
        int sent = 0;
        RefreshState state = new RefreshState();
        while (scanned < size
                && scanned < ZombieEncounterRules.MAX_IDS_SCANNED_PER_REFRESH
                && citizens < ZombieEncounterRules.MAX_CITIZENS_PER_REFRESH
                && sent < ZombieEncounterRules.MAX_TARGETS_PER_REFRESH) {
            UUID id = activeIds.get((start + scanned) % size);
            scanned++;
            Citizen citizen = index.get(id);
            if (citizen == null || !citizen.zombieVisible()) {
                continue;
            }
            IsoPlayer player = replication.player(id);
            if (player == null) {
                continue;
            }
            short playerId = player.getOnlineID();
            if (playerId < 0) {
                continue;
            }
            citizens++;
            int remaining = ZombieEncounterRules.MAX_TARGETS_PER_REFRESH - sent;
            sent += assignZombies(replication, cell, citizen, player, playerId, now, state, remaining);
        }
        cursor = scanned >= size ? (start + 1) % size : (start + scanned) % size;
    }

    /**
     * Records a fresh incoming owner target snapshot and renews the owner fast-sync lease.
     *
     * <p>The snapshot is retained for idle pursuit recovery only while it targets a zombie-visible
     * citizen within the bounded relevant distance. Immortal citizens renew the lease and snapshot
     * but never receive damage from this path.
     *
     * @param zombie zombie whose packet snapshot was just applied
     * @param targetId nonnegative target identifier from the applied packet
     * @param citizen resolved citizen targeted by the packet, already verified by the caller
     * @param now current time in milliseconds
     */
    synchronized void observe(IsoZombie zombie, short targetId, Citizen citizen, long now) {
        if (zombie == null || citizen == null || targetId < 0 || !citizen.zombieVisible()) {
            return;
        }
        short zombieId = zombie.getOnlineID();
        ServerMap map = ServerMap.instance;
        boolean validId = ZombieEncounterRules.isValidZombieId(zombieId)
                && map != null && map.zombieMap.get(zombieId) == zombie;
        UdpConnection owner = zombie.getOwner();
        boolean validOwner = owner != null && owner.isFullyConnected();
        if (!validId || !validOwner || !zombie.isAlive() || zombie.isDead()) {
            return;
        }
        if (!ZombieEncounterRules.withinRelevantDistance(zombie.getX(), zombie.getY(), zombie.getZ(),
                citizen.x(), citizen.y(), citizen.z())) {
            return;
        }
        AttackRecord attack = attacks.get(zombieId);
        if (attack != null) {
            attack.observe(zombie.getID(), owner.getConnectedGUID(), citizen.id(), targetId,
                    zombie.realState, zombie.getX(), zombie.getY(), now);
        }
        Observation previous = observations.get(zombieId);
        if (previous == null || !previous.matches(zombie.getID(), owner.getConnectedGUID(), targetId, citizen.id())
                || previous.state != zombie.realState) {
            LOGGER.debug("Owner reported zombie {} targeting {}: state={}, position=({}, {}), npc=({}, {})",
                    zombieId, citizen.name(), zombie.realState, zombie.getX(), zombie.getY(),
                    citizen.x(), citizen.y());
        }
        putObservation(zombieId, new Observation(zombie.getID(), owner.getConnectedGUID(),
                targetId, citizen.id(), now, zombie.realState));
        ZombieFastSync.grant(owner, now);
    }

    /**
     * Validates one Attack snapshot and throttles repeated damage events per zombie.
     *
     * @param zombie zombie whose snapshot has just been applied
     * @param targetId online identifier of the attacked citizen projection
     * @param citizen resolved citizen target, already verified by the caller
     * @param now current time in milliseconds
     * @return true when the snapshot is a fresh, valid attack that may deal damage
     */
    synchronized boolean attacked(IsoZombie zombie, short targetId, Citizen citizen, long now) {
        if (zombie == null || citizen == null || targetId < 0) {
            return false;
        }
        short zombieId = zombie.getOnlineID();
        ServerMap map = ServerMap.instance;
        boolean validId = ZombieEncounterRules.isValidZombieId(zombieId)
                && map != null && map.zombieMap.get(zombieId) == zombie;
        UdpConnection owner = zombie.getOwner();
        boolean validOwner = owner != null && owner.isFullyConnected();
        boolean alive = zombie.isAlive();
        boolean dead = zombie.isDead();
        boolean sameFloor = ZombieEncounterRules.sameFloor(zombie.getZ(), citizen.z());
        boolean special = zombie.isCrawling() || zombie.isFakeDead();
        boolean inRange = ZombieEncounterRules.withinAttackRange(zombie.getX(), zombie.getY(),
                citizen.x(), citizen.y(), special);
        if (!validId || !validOwner || !alive || dead || !sameFloor || !inRange
                || zombie.isNoTeeth()) {
            return false;
        }
        boolean attackState = zombie.realState == NetworkVariables.ZombieState.Attack;
        boolean mortal = citizen.mortal();
        boolean zombieVisible = citizen.zombieVisible();
        if (!attackState || !mortal || !zombieVisible) {
            return false;
        }
        if (ZombieAttackEpisodes.isAcceptedEpisode(zombie, targetId, now)) {
            return false;
        }
        int instanceId = zombie.getID();
        AttackRecord previous = attacks.get(zombieId);
        boolean hasPrevious = previous != null && previous.zombieInstanceId == instanceId;
        boolean freshAttack = ZombieEncounterRules.allowAttack(now, hasPrevious,
                hasPrevious ? previous.acceptedAt : 0L,
                hasPrevious ? previous.zombieInstanceId : -1, instanceId);
        if (!freshAttack) {
            return false;
        }
        boolean clearPath = clearPathForCitizen(zombie, citizen);
        if (!ZombieEncounterRules.canDamageCitizen(attackState, alive, dead, sameFloor, inRange,
                clearPath, validId, validOwner, freshAttack, mortal, zombieVisible)) {
            return false;
        }
        putAttack(zombieId, new AttackRecord(instanceId, owner.getConnectedGUID(), citizen.id(),
                targetId, zombie.getX(), zombie.getY(), now));
        ZombieAttackEpisodes.recordAccepted(zombie, targetId, citizen.id(), now);
        LOGGER.debug("Accepted zombie attack: zombieId={}, npc={}", zombieId, citizen.name());
        return true;
    }

    /**
     * Removes all tracked state associated with one citizen identifier.
     *
     * @param id citizen identifier to forget, may be null
     */
    synchronized void forget(UUID id) {
        if (id == null) {
            return;
        }
        Iterator<Map.Entry<Short, Assignment>> assignmentIterator = assignments.entrySet().iterator();
        while (assignmentIterator.hasNext()) {
            if (id.equals(assignmentIterator.next().getValue().citizenId)) {
                assignmentIterator.remove();
            }
        }
        Iterator<Map.Entry<Short, AttackRecord>> attackIterator = attacks.entrySet().iterator();
        while (attackIterator.hasNext()) {
            if (id.equals(attackIterator.next().getValue().citizenId)) {
                attackIterator.remove();
            }
        }
        Iterator<Map.Entry<Short, Observation>> observationIterator = observations.entrySet().iterator();
        while (observationIterator.hasNext()) {
            if (id.equals(observationIterator.next().getValue().citizenId)) {
                observationIterator.remove();
            }
        }
        ZombieAttackEpisodes.forgetCitizen(id);
    }

    private int assignZombies(Replication replication, IsoCell cell, Citizen citizen, IsoPlayer player,
                              short playerId, long now, RefreshState state, int budget) {
        if (budget <= 0) {
            return 0;
        }
        int centerX = tile(citizen.x());
        int centerY = tile(citizen.y());
        int centerZ = citizen.z();
        IsoGridSquare targetSquare = cell.getGridSquare(centerX, centerY, centerZ);
        if (targetSquare == null) {
            return 0;
        }
        int limit = Math.min(budget, ZombieEncounterRules.MAX_TARGETS_PER_CITIZEN);
        List<Candidate> candidates = new ArrayList<>();
        Set<Short> seen = new HashSet<>();
        int radius = ZombieEncounterRules.SEARCH_RADIUS + ZombieEncounterRules.SEARCH_MARGIN;
        for (int ox = -radius; ox <= radius; ox++) {
            for (int oy = -radius; oy <= radius; oy++) {
                IsoGridSquare square = cell.getGridSquare(centerX + ox, centerY + oy, centerZ);
                if (square == null) {
                    continue;
                }
                List<IsoMovingObject> moving = square.getMovingObjects();
                for (int i = 0; i < moving.size(); i++) {
                    IsoMovingObject object = moving.get(i);
                    if (!(object instanceof IsoZombie zombie)) {
                        continue;
                    }
                    short zombieId = zombie.getOnlineID();
                    if (!seen.add(zombieId)) {
                        continue;
                    }
                    Candidate candidate = createCandidate(replication, cell, citizen, player, playerId,
                            zombie, targetSquare, centerZ, now, state);
                    if (candidate != null) {
                        candidates.add(candidate);
                    }
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::distanceSquared)
                .thenComparingInt(candidate -> candidate.zombieId));
        int sent = 0;
        for (Candidate candidate : candidates) {
            if (sent >= limit) {
                break;
            }
            if (state.claimed.contains(candidate.zombieId)) {
                continue;
            }
            if (attemptCandidate(candidate, citizen, player, now, state)) {
                state.claimed.add(candidate.zombieId);
                sent++;
            }
        }
        return sent;
    }

    private Candidate createCandidate(Replication replication, IsoCell cell, Citizen citizen,
                                      IsoPlayer player, short playerId, IsoZombie zombie,
                                      IsoGridSquare targetSquare, int targetZ, long now,
                                      RefreshState state) {
        short zombieId = zombie.getOnlineID();
        if (state.claimed.contains(zombieId)) {
            return null;
        }
        ServerMap map = ServerMap.instance;
        boolean validId = ZombieEncounterRules.isValidZombieId(zombieId)
                && map != null && map.zombieMap.get(zombieId) == zombie;
        UdpConnection owner = zombie.getOwner();
        boolean validOwner = owner != null && owner.isFullyConnected();
        int instanceId = zombie.getID();
        Assignment prior = knownAssignment(zombieId, instanceId, now);
        boolean alreadyControlled = prior != null
                && ZombieEncounterRules.isAssignmentActive(now, prior.sentAt);
        long ownerGuid = validOwner ? owner.getConnectedGUID() : -1L;
        AttackRecord attack = attacks.get(zombieId);
        boolean stalled = attack != null && validOwner && zombie.zombiePacket != null
                && zombie.zombiePacket.target == playerId
                && (zombie.getTarget() == null || zombie.getTarget() == player)
                && !zombie.isCrawling() && !state.restoreUsed
                && attack.stalled(instanceId, ownerGuid, citizen, playerId, zombie.realState, now)
                && (prior == null || (ZombieEncounterRules.allowRestore(now, prior.lastPostRestoreAt)
                && ZombieEncounterRules.allowRestoreFailureRetry(now, prior.lastRestoreFailureAt)));
        boolean busy = (!stalled && zombie.isAttacking()) || zombie.isProne() || zombie.isClimbing();
        boolean realTarget = zombie.getTarget() != null;
        boolean packetHasTarget = zombie.zombiePacket != null
                && zombie.zombiePacket.id == zombieId
                && zombie.zombiePacket.target != -1;
        boolean idleOnCitizen = zombie.getTarget() == player && packetHasTarget
                && zombie.zombiePacket.target == playerId && zombie.realState == NetworkVariables.ZombieState.Idle;
        boolean occupied = realTarget && !stalled && !idleOnCitizen;
        boolean restoreOnly = stalled;
        if (!stalled && !occupied && packetHasTarget) {
            if (!validOwner) {
                return null;
            }
            boolean packetTargetsPlayer = zombie.realState == NetworkVariables.ZombieState.Idle
                    && zombie.zombiePacket.target == playerId;
            boolean matchingPrior = packetTargetsPlayer
                    && prior != null
                    && prior.matches(ownerGuid, citizen.id(), playerId);
            boolean matchingObservation = packetTargetsPlayer
                    && hasValidObservation(zombieId, instanceId, ownerGuid, playerId,
                            citizen.id(), now);
            if (matchingPrior || matchingObservation) {
                restoreOnly = true;
            } else {
                occupied = true;
            }
        }
        boolean matchingPrior = prior != null
                && prior.matches(ownerGuid, citizen.id(), playerId);
        boolean earlyFirstRestore = false;
        if (matchingPrior && prior.lastRestoreAt == 0L && prior.lastRestoreFailureAt == 0L
                && ZombieEncounterRules.isAssignmentActive(now, prior.sentAt)) {
            ZombiePacket snapshot = zombie.zombiePacket;
            boolean freeTarget = (!realTarget || idleOnCitizen) && !occupied && snapshot != null
                    && ZombiePursuit.targetAllowsRestore(snapshot.target, playerId);
            boolean freshStationaryIdle = zombie.realState == NetworkVariables.ZombieState.Idle
                    && snapshot != null
                    && snapshot.realState == NetworkVariables.ZombieState.Idle
                    && ZombiePursuit.isRecentStationaryObservation(snapshot.id, zombieId,
                            snapshot.health, snapshot.predictionType, zombie.lastRemoteUpdate,
                            snapshot.realX, snapshot.realY, snapshot.realZ,
                            zombie.getX(), zombie.getY(), zombie.getZ());
            boolean freshStationaryFree = validOwner && freeTarget && freshStationaryIdle;
            earlyFirstRestore = ZombieEncounterRules.allowEarlyFirstRestore(now, prior.sentAt,
                    prior.lastRestoreAt, prior.lastRestoreFailureAt, matchingPrior,
                    freshStationaryFree);
        }
        boolean activeControlBlock = alreadyControlled && !earlyFirstRestore && !stalled;
        if (!ZombieEncounterRules.canAssignZombie(zombie.isAlive(), zombie.isDead(), zombie.isFakeDead(),
                occupied, busy, validId, validOwner, activeControlBlock)) {
            return null;
        }
        if (!ZombieEncounterRules.sameFloor(zombie.getZ(), targetZ)) {
            return null;
        }
        if (!ZombieEncounterRules.withinSearchRadius(zombie.getX(), zombie.getY(),
                citizen.x(), citizen.y())) {
            return null;
        }
        if (replication.visiblePlayer(playerId, owner) != player) {
            return null;
        }
        IsoGridSquare zombieSquare = actualSquare(cell, zombie);
        if (!clearPath(cell, zombieSquare, targetSquare)) {
            return null;
        }
        double dx = (double) zombie.getX() - citizen.x();
        double dy = (double) zombie.getY() - citizen.y();
        return new Candidate(zombie, owner, zombieId, instanceId, ownerGuid, playerId,
                dx * dx + dy * dy, restoreOnly, earlyFirstRestore, stalled);
    }

    private boolean attemptCandidate(Candidate candidate, Citizen citizen, IsoPlayer player,
                                     long now, RefreshState state) {
        IsoZombie zombie = candidate.zombie;
        UdpConnection owner = candidate.owner;
        short zombieId = candidate.zombieId;
        int instanceId = candidate.zombieInstanceId;
        long ownerGuid = candidate.ownerGuid;
        short targetId = candidate.targetId;
        Assignment prior = knownAssignment(zombieId, instanceId, now);
        boolean matchingPrior = prior != null && prior.matches(ownerGuid, citizen.id(), targetId);
        boolean observedRecovery = candidate.restoreOnly
                && hasValidObservation(zombieId, instanceId, ownerGuid, targetId, citizen.id(), now);
        boolean activePrior = matchingPrior
                && ZombieEncounterRules.isAssignmentActive(now, prior.sentAt);
        boolean earlyActive = candidate.earlyRestore && activePrior;
        boolean retry = (!activePrior && (matchingPrior || observedRecovery)) || earlyActive;
        long lastRestoreAt = prior == null ? 0L : prior.lastRestoreAt;
        long lastPostRestoreAt = prior == null ? 0L : prior.lastPostRestoreAt;
        long lastRestoreFailureAt = prior == null ? 0L : prior.lastRestoreFailureAt;
        long lastControlLogAt = matchingPrior && prior != null ? prior.lastControlLogAt : 0L;
        boolean restoreSlotUsed = state.restoreUsed;
        boolean suppressEarlyControl = earlyActive && restoreSlotUsed;

        boolean idleRetry = retry && zombie.realState == NetworkVariables.ZombieState.Idle
                && ZombieEncounterRules.allowRestore(now, lastRestoreAt);
        boolean canRestore = !restoreSlotUsed && (candidate.stalled || idleRetry)
                && ZombieEncounterRules.allowRestoreFailureRetry(now, lastRestoreFailureAt);
        boolean restored = false;
        boolean restoreFailed = false;
        if (canRestore) {
            state.restoreUsed = true;
            restored = restorePursuit(owner, zombie, player, zombieId, candidate.stalled);
            if (restored) {
                lastRestoreAt = now;
                if (candidate.stalled) {
                    lastPostRestoreAt = now;
                }
                lastRestoreFailureAt = 0L;
                LOGGER.debug("Sent zombie pursuit snapshot: zombieId={}, npc={}, state={}, afterAttack={}",
                        zombieId, citizen.name(), zombie.realState, candidate.stalled);
            } else {
                lastRestoreFailureAt = now;
                restoreFailed = true;
            }
        }

        boolean controlSent = false;
        if (!restored && !candidate.restoreOnly && !suppressEarlyControl) {
            controlSent = sendControl(owner, zombie, player, zombieId);
            if (controlSent) {
                if (retry) {
                    lastControlLogAt = logRepeatedControl(zombieId, citizen, now, lastControlLogAt);
                } else {
                    LOGGER.debug("Sent first zombie control: zombieId={}, npc={}",
                            zombieId, citizen.name());
                    lastControlLogAt = now;
                }
                requestNeighborSync(owner, state);
            }
        }

        if (restored || controlSent) {
            ZombieFastSync.grant(owner, now);
            putAssignment(zombieId, new Assignment(instanceId, ownerGuid, targetId, citizen.id(),
                    now, lastRestoreAt, lastRestoreFailureAt, lastControlLogAt, lastPostRestoreAt));
        } else if (restoreFailed) {
            putAssignment(zombieId, new Assignment(instanceId, ownerGuid, targetId, citizen.id(),
                    now - ZombieEncounterRules.CONTROL_ASSIGNMENT_MILLIS,
                    lastRestoreAt, lastRestoreFailureAt, lastControlLogAt, lastPostRestoreAt));
        }
        return restored || controlSent;
    }

    private boolean hasValidObservation(short zombieId, int instanceId, long ownerGuid,
                                        short targetId, UUID citizenId, long now) {
        Observation observation = observations.get(zombieId);
        if (observation == null) {
            return false;
        }
        if (!ZombieEncounterRules.isObservationLive(now, observation.observedAt)) {
            observations.remove(zombieId);
            return false;
        }
        return observation.state == NetworkVariables.ZombieState.Idle
                && observation.matches(instanceId, ownerGuid, targetId, citizenId);
    }

    private Assignment knownAssignment(short zombieId, int instanceId, long now) {
        Assignment assignment = assignments.get(zombieId);
        if (assignment == null) {
            return null;
        }
        if (assignment.zombieInstanceId != instanceId
                || !ZombieEncounterRules.isAssignmentTracked(now, assignment.sentAt)) {
            assignments.remove(zombieId);
            return null;
        }
        return assignment;
    }

    private boolean restorePursuit(UdpConnection owner, IsoZombie zombie, IsoPlayer player, short zombieId,
                                   boolean afterAttack) {
        try {
            return ZombiePursuit.restore(owner, zombie, player, afterAttack);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to restore zombie pursuit for zombie {} to connection {}",
                    zombieId, owner.getConnectedGUID(), e);
            return false;
        }
    }

    private boolean sendControl(UdpConnection owner, IsoZombie zombie, IsoPlayer player, short zombieId) {
        try {
            ZombieControlPacket packet = new ZombieControlPacket();
            packet.setData(zombie, player);
            sendOrdered(owner, PacketTypes.PacketType.ZombieControl, packet);
            return true;
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to send zombie control for zombie {} to connection {}",
                    zombieId, owner.getConnectedGUID(), e);
            return false;
        }
    }

    private void requestNeighborSync(UdpConnection owner, RefreshState state) {
        long ownerGuid = owner.getConnectedGUID();
        if (state.syncedOwners.contains(ownerGuid) || owner.isNeighborPlayer()
                || !owner.isFullyConnected()) {
            return;
        }
        state.syncedOwners.add(ownerGuid);
        try {
            // A lone client polls zombie simulation every 4000 ms unless told a neighbor player
            // exists; one empty reliable packet requests vanilla nearby-player cadence without
            // changing shared connection state or starting a timer.
            ZombieSynchronizationPacket packet = new ZombieSynchronizationPacket();
            packet.hasNeighborPlayer = true;
            sendOrdered(owner, PacketTypes.PacketType.ZombieSynchronizationReliable, packet);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to send zombie synchronization cadence request to connection {}",
                    ownerGuid, e);
        }
    }

    private static long logRepeatedControl(short zombieId, Citizen citizen, long now, long lastLogged) {
        if (!ZombieEncounterRules.allowControlLog(now, lastLogged)) {
            return lastLogged;
        }
        LOGGER.debug("Retried zombie control: zombieId={}, npc={}", zombieId, citizen.name());
        return now;
    }

    private void putAssignment(short zombieId, Assignment assignment) {
        if (!assignments.containsKey(zombieId)
                && assignments.size() >= ZombieEncounterRules.MAX_TRACKED_ZOMBIES) {
            assignments.sequencedKeySet().removeFirst();
        }
        assignments.put(zombieId, assignment);
    }

    private void putAttack(short zombieId, AttackRecord attack) {
        if (!attacks.containsKey(zombieId) && attacks.size() >= ZombieEncounterRules.MAX_TRACKED_ZOMBIES) {
            attacks.sequencedKeySet().removeFirst();
        }
        attacks.put(zombieId, attack);
    }

    private void putObservation(short zombieId, Observation observation) {
        if (!observations.containsKey(zombieId)
                && observations.size() >= ZombieEncounterRules.MAX_TRACKED_ZOMBIES) {
            observations.sequencedKeySet().removeFirst();
        }
        observations.put(zombieId, observation);
    }

    private void purge(long now) {
        Iterator<Map.Entry<Short, Assignment>> assignmentIterator = assignments.entrySet().iterator();
        while (assignmentIterator.hasNext()) {
            if (!ZombieEncounterRules.isAssignmentTracked(now, assignmentIterator.next().getValue().sentAt)) {
                assignmentIterator.remove();
            }
        }
        Iterator<Map.Entry<Short, AttackRecord>> attackIterator = attacks.entrySet().iterator();
        while (attackIterator.hasNext()) {
            if (!ZombieEncounterRules.isStateLive(now, attackIterator.next().getValue().acceptedAt)) {
                attackIterator.remove();
            }
        }
        Iterator<Map.Entry<Short, Observation>> observationIterator = observations.entrySet().iterator();
        while (observationIterator.hasNext()) {
            if (!ZombieEncounterRules.isObservationLive(now, observationIterator.next().getValue().observedAt)) {
                observationIterator.remove();
            }
        }
    }

    private static IsoGridSquare actualSquare(IsoCell cell, IsoZombie zombie) {
        if (cell == null || zombie == null) {
            return null;
        }
        float x = zombie.getX();
        float y = zombie.getY();
        float z = zombie.getZ();
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
            return null;
        }
        return cell.getGridSquare(tile(x), tile(y), tile(z));
    }

    private static boolean clearPathForCitizen(IsoZombie zombie, Citizen citizen) {
        IsoCell cell = IsoWorld.instance.currentCell;
        if (cell == null) {
            return false;
        }
        IsoGridSquare from = actualSquare(cell, zombie);
        IsoGridSquare to = cell.getGridSquare(tile(citizen.x()), tile(citizen.y()), citizen.z());
        return clearPath(cell, from, to);
    }

    private static boolean clearPath(IsoCell cell, IsoGridSquare from, IsoGridSquare to) {
        if (cell == null || from == null || to == null || from.getZ() != to.getZ()) {
            return false;
        }
        int dx = to.getX() - from.getX();
        int dy = to.getY() - from.getY();
        if (dx == 0 && dy == 0) {
            return true;
        }
        if (Math.abs(dx) <= 1 && Math.abs(dy) <= 1
                && (from.isSomethingTo(to) || from.isBlockedTo(to))) {
            return false;
        }
        LosUtil.TestResults result = LosUtil.lineClear(cell,
                from.getX(), from.getY(), from.getZ(),
                to.getX(), to.getY(), to.getZ(), false);
        if (result != LosUtil.TestResults.Clear) {
            return false;
        }
        return !LosUtil.lineClearCollide(to.getX(), to.getY(), to.getZ(),
                from.getX(), from.getY(), from.getZ(), false);
    }

    static void sendOrdered(UdpConnection connection, PacketTypes.PacketType type,
                            INetworkPacket packet) {
        ByteBufferWriter writer = connection.startPacket();
        try {
            type.doPacket(writer);
            packet.write(writer);
            connection.endPacket();
        } catch (RuntimeException | Error failure) {
            connection.cancelPacket();
            throw failure;
        }
    }

    private static int tile(float coordinate) {
        return (int) Math.floor(coordinate);
    }

    private static final class RefreshState {
        private final Set<Short> claimed = new HashSet<>();
        private final Set<Long> syncedOwners = new HashSet<>();
        private boolean restoreUsed;
    }

    private record Candidate(IsoZombie zombie, UdpConnection owner, short zombieId, int zombieInstanceId,
                             long ownerGuid, short targetId, double distanceSquared, boolean restoreOnly,
                             boolean earlyRestore, boolean stalled) {
    }

    private record Assignment(int zombieInstanceId, long ownerGuid, short targetId, UUID citizenId,
                              long sentAt, long lastRestoreAt, long lastRestoreFailureAt,
                              long lastControlLogAt, long lastPostRestoreAt) {

        private boolean matches(long ownerGuid, UUID citizenId, short targetId) {
            return this.ownerGuid == ownerGuid
                    && this.citizenId.equals(citizenId)
                    && this.targetId == targetId;
        }
    }

    static final class AttackRecord {
        private static final long STALL_MILLIS = 750L;
        private final int zombieInstanceId;
        private final long ownerGuid;
        private final UUID citizenId;
        private final short targetId;
        private final float startX;
        private final float startY;
        private final long acceptedAt;
        private long observedAt;
        private NetworkVariables.ZombieState state = NetworkVariables.ZombieState.Attack;
        private boolean ended;

        AttackRecord(int instance, long owner, UUID citizen, short target, float x, float y, long now) {
            zombieInstanceId = instance;
            ownerGuid = owner;
            citizenId = citizen;
            targetId = target;
            startX = x;
            startY = y;
            acceptedAt = now;
            observedAt = now;
        }

        void observe(int instance, long owner, UUID citizen, short target, NetworkVariables.ZombieState next,
                     float x, float y, long now) {
            if (ended) {
                return;
            }
            double distance = Math.hypot(x - startX, y - startY);
            ended = !matches(instance, owner, citizen, target) || !ZombiePursuit.postAttackState(next)
                    || now < observedAt || !Float.isFinite(x) || !Float.isFinite(y)
                    || distance > ZombiePursuit.POSITION_EPSILON;
            if (ended || state != next) {
                LOGGER.debug("Zombie instance {} after strike on {}: {} -> {}, elapsed={} ms, moved={}",
                        instance, citizenId, state, next, now - acceptedAt, distance);
            }
            observedAt = now;
            state = next;
        }

        boolean stalled(int instance, long owner, Citizen citizen, short target,
                        NetworkVariables.ZombieState current, long now) {
            return !ended && matches(instance, owner, citizen.id(), target) && state == current
                    && ZombieEncounterRules.isStateLive(now, acceptedAt)
                    && observedAt - acceptedAt >= STALL_MILLIS
                    && now >= observedAt && now - observedAt <= STALL_MILLIS
                    && !ZombieEncounterRules.withinAttackRange(startX, startY, citizen.x(), citizen.y(), true);
        }

        private boolean matches(int instance, long owner, UUID citizen, short target) {
            return instance == zombieInstanceId && owner == ownerGuid && target == targetId
                    && citizenId.equals(citizen);
        }
    }

    private record Observation(int zombieInstanceId, long ownerGuid, short targetId, UUID citizenId,
                               long observedAt, NetworkVariables.ZombieState state) {

        private boolean matches(int zombieInstanceId, long ownerGuid, short targetId, UUID citizenId) {
            return this.zombieInstanceId == zombieInstanceId
                    && this.ownerGuid == ownerGuid
                    && this.targetId == targetId
                    && this.citizenId.equals(citizenId);
        }
    }
}
