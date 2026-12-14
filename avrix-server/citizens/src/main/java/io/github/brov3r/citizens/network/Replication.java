package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.movement.Climb;
import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.npc.Citizen;
import io.github.brov3r.citizens.npc.CitizenIndex;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.ServerMap;
import zombie.network.ServerOptions;
import zombie.network.packets.VariableSyncPacket;
import zombie.network.packets.actions.StatePacket;

/**
 * Replicates indexed citizens to connected clients with per-connection visibility and recovery.
 *
 * <p>Only active actors are kept in memory. Each active citizen owns one shared player view and
 * one temporary network identifier, while observers are reconciled against fully connected
 * clients that have a ready map square at the citizen position.
 */
public final class Replication {
    private static final Logger LOGGER = LoggerFactory.getLogger(Replication.class);

    /**
     * Number of player slots a connection can own, including split-screen slots.
     */
    private static final int PLAYER_SLOTS = 4;

    /**
     * Maximum Chebyshev distance in tiles for a new observer to activate a citizen.
     */
    private static final int ENTER_RADIUS = 40;

    /**
     * Maximum Chebyshev distance in tiles for an existing observer to keep a citizen active.
     */
    private static final int LEAVE_RADIUS = 44;

    /**
     * Interval in milliseconds between stationary heartbeat updates for each observer.
     */
    private static final long HEARTBEAT_MILLIS = 1200L;

    /**
     * Minimum interval in milliseconds between snapshot resends to one observer.
     */
    private static final long SNAPSHOT_RATE_MILLIS = 250L;

    /**
     * Initial delay in milliseconds before retrying a failed citizen activation.
     */
    private static final long INITIAL_RETRY_MILLIS = 1000L;

    /**
     * Maximum delay in milliseconds between failed citizen activation retries.
     */
    private static final long MAX_RETRY_MILLIS = 30000L;

    /**
     * Maximum number of new player view creation attempts performed during one refresh pass.
     */
    private static final int MAX_NEW_VIEWS_PER_REFRESH = 8;

    /**
     * Duration in milliseconds a lethal death keeps its falling presentation before timeout.
     */
    static final long DEATH_FALL_MILLIS = 1050L;

    /**
     * Vanilla player variable that drives the knocked-down falling animation.
     */
    private static final String KNOCKED_DOWN_VARIABLE = "bKnockedDown";

    private final CitizenIndex index;
    private final Predicate<Citizen> firstShowAllowed;
    private final OnlineIds onlineIds = new OnlineIds();
    private final Map<UUID, Actor> actors = new LinkedHashMap<>();
    private final Map<Short, Actor> actorsByNetworkId = new HashMap<>();
    private final Map<UUID, Falling> fallingActors = new LinkedHashMap<>();
    private final Map<UUID, RetryState> retries = new HashMap<>();

    /**
     * Creates a replication service backed by the given citizen index.
     *
     * @param index citizen index queried for nearby citizens
     * @throws NullPointerException if index is null
     */
    public Replication(CitizenIndex index) {
        this(index, citizen -> true);
    }

    /**
     * Creates a replication service with a first-show guard for temporary citizens.
     *
     * @param index             citizen index queried for nearby citizens
     * @param firstShowAllowed  predicate returning true when a citizen may be shown to clients for
     *                          the first time; false defers the first show without activating it
     * @throws NullPointerException if index or firstShowAllowed is null
     */
    public Replication(CitizenIndex index, Predicate<Citizen> firstShowAllowed) {
        this.index = Objects.requireNonNull(index, "index");
        this.firstShowAllowed = Objects.requireNonNull(firstShowAllowed, "firstShowAllowed");
    }

    /**
     * Reconciles active actors and observers with the current server state.
     *
     * <p>Existing actors always receive observer updates and heartbeats, and obsolete actors are
     * removed during the pass. New player view creation attempts are bounded per pass; remaining
     * candidates are deferred to later passes without logging.
     *
     * @param nowMillis current time in milliseconds
     */
    public void refresh(long nowMillis) {
        Map<UUID, Set<UdpConnection>> candidates = collectCandidates();
        Set<UUID> idsToProcess = new LinkedHashSet<>(actors.keySet());
        idsToProcess.addAll(candidates.keySet());
        int viewAttempts = 0;
        for (UUID id : idsToProcess) {
            if (fallingActors.containsKey(id)) {
                continue;
            }
            Set<UdpConnection> desired = candidates.get(id);
            if (desired == null) {
                desired = Set.of();
            }
            Actor existing = actors.get(id);
            Actor actor;
            boolean created = false;
            if (existing == null) {
                if (desired.isEmpty() || !canAttempt(id, nowMillis)
                        || viewAttempts >= MAX_NEW_VIEWS_PER_REFRESH) {
                    continue;
                }
                Citizen citizen = index.get(id);
                if (citizen == null || !isFirstShowAllowed(citizen)) {
                    continue;
                }
                viewAttempts++;
                Actor createdActor = createActor(citizen, nowMillis);
                if (createdActor == null) {
                    continue;
                }
                actor = createdActor;
                created = true;
            } else {
                Citizen latest = index.get(id);
                if (latest != null) {
                    existing.current = latest;
                }
                actor = existing;
            }
            final Actor target = actor;
            target.joinFailed = false;
            target.audience.sync(desired,
                    connection -> join(target, connection, nowMillis),
                    connection -> leave(target, connection));
            if (target.audience.isEmpty()) {
                deactivate(target, nowMillis);
                if (target.joinFailed) {
                    scheduleRetry(id, nowMillis, "no observer attached", null);
                }
                continue;
            }
            if (created) {
                actors.put(id, target);
                actorsByNetworkId.put(target.networkId, target);
                retries.remove(id);
            }
            maintainActor(target, nowMillis);
            if (target.audience.isEmpty()) {
                deactivate(target, nowMillis);
            }
        }
        retries.keySet().retainAll(candidates.keySet());
    }

    /**
     * Applies a movement or facing change without climb state to an active citizen.
     *
     * @param citizen updated citizen state, including the final stop
     * @param remaining prediction distance in world tiles
     * @param nowMillis current time in milliseconds
     * @throws NullPointerException if citizen is null
     */
    public void motion(Citizen citizen, float remaining, long nowMillis) {
        Objects.requireNonNull(citizen, "citizen");
        motion(citizen, remaining, nowMillis, null, citizen.angle(), citizen.gait().resolve(0f));
    }

    /**
     * Applies a movement, facing, pose, gait, or climb change to an active citizen and sends it immediately.
     *
     * @param citizen updated citizen state, including the final stop
     * @param remaining prediction distance in world tiles
     * @param nowMillis current time in milliseconds
     * @param climb active climb state, or null when the citizen is not crossing a climb
     * @param movementAngle movement direction in radians sent in the movement packet
     * @param gait resolved gait for this update, replaced by {@link Gait#WALK} while climbing
     * @throws NullPointerException if citizen is null
     */
    public void motion(Citizen citizen, float remaining, long nowMillis, Climb climb, float movementAngle, Gait gait) {
        Objects.requireNonNull(citizen, "citizen");
        Actor actor = actors.get(citizen.id());
        if (actor == null) {
            return;
        }
        actor.current = citizen;
        Climb previousClimb = actor.previousClimb;
        boolean climbChanged = !Objects.equals(previousClimb, climb);
        Gait activeGait = climb != null ? Gait.WALK : gait;
        try {
            actor.view.update(citizen, remaining, movementAngle, activeGait);
        } catch (RuntimeException e) {
            removeActorWithHide(actor, nowMillis);
            scheduleRetry(citizen.id(), nowMillis, "movement update failed", e);
            return;
        }
        actor.previousClimb = climb;
        try {
            StatePacket climbPacket = createClimbPacket(actor, citizen.id(), previousClimb, climb, climbChanged);
            for (UdpConnection connection : actor.audience.snapshot()) {
                if (!isConnected(connection)) {
                    actor.audience.drop(connection);
                    actor.lastSent.remove(connection);
                    continue;
                }
                try {
                    actor.view.send(connection);
                    actor.lastSent.put(connection, nowMillis);
                } catch (RuntimeException e) {
                    LOGGER.warn("Failed to send movement of citizen {} to connection {}",
                            citizen.id(), connection.getConnectedGUID(), e);
                    continue;
                }
                if (climbPacket != null) {
                    try {
                        PlayerView.sendOrdered(connection, PacketTypes.PacketType.State, climbPacket);
                    } catch (RuntimeException e) {
                        LOGGER.warn("Failed to send climb state of citizen {} to connection {}",
                                citizen.id(), connection.getConnectedGUID(), e);
                    }
                }
            }
        } finally {
            if (climbChanged && climb != null && climb.window()) {
                ClimbPacket.releaseWindow(actor.view.player());
            }
        }
        if (actor.audience.isEmpty()) {
            deactivate(actor, nowMillis);
        }
    }

    /**
     * Starts the falling presentation for a lethally killed citizen and detaches it from normal actors.
     *
     * <p>The actor is removed from active lookup immediately and its network identifier stays
     * reserved while the falling presentation is active. When the citizen has no active audience,
     * is climbing, or the falling pose cannot be sent to any connected observer, the citizen is
     * hidden immediately instead. Failed sends to individual observers are skipped while the others
     * continue, and all observers still receive the timeout. This method only updates client
     * presentation and never kills the client or creates a corpse.</p>
     *
     * @param id citizen identifier, ignored when null or no active actor exists
     * @param nowMillis current time in milliseconds
     */
    public void beginDeath(UUID id, long nowMillis) {
        if (id == null) {
            return;
        }
        Actor actor = actors.remove(id);
        if (actor == null) {
            if (!fallingActors.containsKey(id)) {
                retries.remove(id);
            }
            return;
        }
        actorsByNetworkId.remove(actor.networkId, actor);
        retries.remove(id);
        boolean climbing = actor.previousClimb != null;
        if (!canPresentFall(!actor.audience.isEmpty(), climbing)
                || !presentFall(actor, nowMillis)) {
            removeActorWithHide(actor, nowMillis);
            return;
        }
        fallingActors.put(id, new Falling(actor, fallDeadline(nowMillis)));
    }

    /**
     * Completes timed falling deaths whose presentation duration has expired.
     *
     * <p>For each expired death the timeout packet is emitted to every currently connected
     * observer, then the player view is closed and the reserved network identifier is released.</p>
     *
     * @param nowMillis current time in milliseconds
     */
    public void finishDeaths(long nowMillis) {
        if (fallingActors.isEmpty()) {
            return;
        }
        Iterator<Falling> iterator = fallingActors.values().iterator();
        while (iterator.hasNext()) {
            Falling falling = iterator.next();
            if (fallExpired(falling.deadlineMillis, nowMillis)) {
                iterator.remove();
                removeActorWithHide(falling.actor, nowMillis);
            }
        }
    }

    /**
     * Checks whether the citizen with the given identifier is in its falling death presentation.
     *
     * @param id citizen identifier, may be null
     * @return true if the citizen is currently presented as falling, false otherwise
     */
    public boolean falling(UUID id) {
        return id != null && fallingActors.containsKey(id);
    }

    /**
     * Checks whether the citizen with the given identifier currently has an active actor.
     *
     * @param id citizen identifier, may be null
     * @return true if the citizen is actively replicated, false otherwise
     */
    public boolean active(UUID id) {
        return id != null && actors.containsKey(id);
    }

    /**
     * Returns a snapshot of the identifiers of all active citizens for bounded scans.
     *
     * @return immutable snapshot of active citizen identifiers
     */
    public List<UUID> activeIds() {
        return List.copyOf(actors.keySet());
    }

    /**
     * Returns the detached player currently projected for an active citizen.
     *
     * @param id citizen identifier, may be null
     * @return detached player of the active citizen, or null when the citizen is not active
     */
    public IsoPlayer player(UUID id) {
        if (id == null) {
            return null;
        }
        Actor actor = actors.get(id);
        return actor == null ? null : actor.view.player();
    }

    /**
     * Resolves the citizen identifier visible to a connection for the exact detached player instance.
     *
     * @param player detached citizen player instance, may be null
     * @param connection server connection requesting the citizen, may be null
     * @return identifier of the visible active citizen, or null when the player is not visible
     */
    public UUID visibleId(IsoPlayer player, UdpConnection connection) {
        if (player == null || connection == null) {
            return null;
        }
        short id = player.getOnlineID();
        if (visiblePlayer(id, connection) != player) {
            return null;
        }
        Actor actor = actorsByNetworkId.get(id);
        return actor == null ? null : actor.id;
    }

    /**
     * Returns the detached player of an active citizen visible to the given connection.
     *
     * <p>The result is available only for an active observer of a connected, relevant connection,
     * and when the identifier is neither a real player nor reserved for a real player slot.
     *
     * @param id temporary network identifier of the citizen
     * @param connection server connection requesting the citizen, may be null
     * @return detached citizen player when visible, or null otherwise
     */
    public IsoPlayer visiblePlayer(short id, UdpConnection connection) {
        if (connection == null) {
            return null;
        }
        Actor actor = actorsByNetworkId.get(id);
        if (actor == null || isOccupied(id) || !isActiveObserver(actor, connection)) {
            return null;
        }
        return actor.view.player();
    }

    /**
     * Removes an active or falling citizen, hides it from connected observers, and releases its identifier.
     *
     * @param id citizen identifier, ignored when null or not present
     * @param nowMillis current time in milliseconds
     */
    public void remove(UUID id, long nowMillis) {
        if (id == null) {
            return;
        }
        Actor actor = actors.get(id);
        if (actor != null) {
            removeActorWithHide(actor, nowMillis);
        }
        Falling falling = fallingActors.remove(id);
        if (falling != null) {
            removeActorWithHide(falling.actor, nowMillis);
        }
        retries.remove(id);
    }

    /**
     * Evicts active citizens whose network identifiers belong to a newly reserved player slot.
     *
     * <p>The reserved slot is located by matching the incoming connection in the server slot
     * table, so the eviction happens before the real player occupies the slot.
     *
     * @param connection incoming client connection, ignored when null or not yet in a slot
     * @param nowMillis current time in milliseconds
     */
    public void reserve(UdpConnection connection, long nowMillis) {
        if (connection == null) {
            return;
        }
        UdpConnection[] slots = GameServer.SlotToConnection;
        Set<Integer> reservedSlots = new HashSet<>();
        for (int slot = 0; slot < slots.length; slot++) {
            if (slots[slot] == connection) {
                reservedSlots.add(slot);
            }
        }
        if (reservedSlots.isEmpty()) {
            return;
        }
        Set<UUID> evicted = new LinkedHashSet<>();
        for (Actor actor : actors.values()) {
            if (reservedSlots.contains(actor.networkId / 4)) {
                evicted.add(actor.id);
            }
        }
        for (Falling falling : fallingActors.values()) {
            if (reservedSlots.contains(falling.actor.networkId / 4)) {
                evicted.add(falling.actor.id);
            }
        }
        for (UUID id : evicted) {
            remove(id, nowMillis);
        }
    }

    /**
     * Resends a citizen snapshot to a relevant connection when the observer rate limit allows it.
     *
     * @param id network identifier of an active citizen
     * @param connection requesting client connection, ignored when null or disconnected
     */
    public void request(short id, UdpConnection connection) {
        if (connection == null) {
            return;
        }
        Actor actor = actorsByNetworkId.get(id);
        if (actor == null || !isActiveObserver(actor, connection)) {
            return;
        }
        long nowMillis = nowMillis();
        if (!actor.audience.trySnapshot(connection, nowMillis)) {
            return;
        }
        try {
            actor.view.show(connection);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to resend citizen {} to connection {}",
                    actor.id, connection.getConnectedGUID(), e);
            return;
        }
        actor.lastSent.put(connection, nowMillis);
        try {
            actor.view.send(connection);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to send movement of citizen {} to connection {}",
                    actor.id, connection.getConnectedGUID(), e);
        }
    }

    /**
     * Removes every active or falling citizen, hides it from connected observers, and releases all identifiers.
     */
    public void close() {
        long nowMillis = nowMillis();
        for (Actor actor : new ArrayList<>(actors.values())) {
            removeActorWithHide(actor, nowMillis);
        }
        Iterator<Falling> iterator = fallingActors.values().iterator();
        while (iterator.hasNext()) {
            Falling falling = iterator.next();
            iterator.remove();
            removeActorWithHide(falling.actor, nowMillis);
        }
        actors.clear();
        actorsByNetworkId.clear();
        retries.clear();
    }

    /**
     * Validates the citizen profile and appearance for replication.
     *
     * @param citizen citizen to validate
     * @throws IllegalArgumentException if the citizen cannot be represented by a player view
     */
    public static void validate(Citizen citizen) {
        PlayerView.validate(citizen);
    }

    private Map<UUID, Set<UdpConnection>> collectCandidates() {
        Map<UUID, Set<UdpConnection>> candidates = new LinkedHashMap<>();
        UdpEngine engine = GameServer.udpEngine;
        if (engine == null) {
            return candidates;
        }
        List<UdpConnection> connections = new ArrayList<>(engine.connections);
        for (UdpConnection connection : connections) {
            if (!isActiveConnection(engine, connection)) {
                continue;
            }
            for (int slot = 0; slot < PLAYER_SLOTS; slot++) {
                IsoPlayer player = connection.getPlayerAt(slot);
                if (player == null) {
                    continue;
                }
                float x = player.getX();
                float y = player.getY();
                if (!Float.isFinite(x) || !Float.isFinite(y)) {
                    continue;
                }
                List<Citizen> nearby = index.nearby(x, y, LEAVE_RADIUS);
                for (Citizen citizen : nearby) {
                    if (fallingActors.containsKey(citizen.id())) {
                        continue;
                    }
                    if (!withinAudienceRange(citizen, x, y, connection)) {
                        continue;
                    }
                    if (!connection.isRelevantTo(citizen.x(), citizen.y())) {
                        continue;
                    }
                    if (!hasReadySquare(citizen)) {
                        continue;
                    }
                    candidates.computeIfAbsent(citizen.id(), key -> new LinkedHashSet<>()).add(connection);
                }
            }
        }
        return candidates;
    }

    private boolean withinAudienceRange(Citizen citizen, float x, float y, UdpConnection connection) {
        Actor actor = actors.get(citizen.id());
        boolean alreadyObserver = actor != null && actor.audience.contains(connection);
        int radius = alreadyObserver ? LEAVE_RADIUS : ENTER_RADIUS;
        double dx = Math.abs((double) citizen.x() - x);
        double dy = Math.abs((double) citizen.y() - y);
        return dx <= radius && dy <= radius;
    }

    private static boolean hasReadySquare(Citizen citizen) {
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return false;
        }
        int floorX = (int) Math.floor((double) citizen.x());
        int floorY = (int) Math.floor((double) citizen.y());
        return map.getGridSquare(floorX, floorY, citizen.z()) != null;
    }

    private static boolean isActiveConnection(UdpEngine engine, UdpConnection connection) {
        if (connection == null || !connection.isFullyConnected()) {
            return false;
        }
        return engine != null && engine.getActiveConnection(connection.getConnectedGUID()) == connection;
    }

    private static boolean isConnected(UdpConnection connection) {
        if (connection == null) {
            return false;
        }
        return isActiveConnection(GameServer.udpEngine, connection);
    }

    private static boolean isActiveObserver(Actor actor, UdpConnection connection) {
        if (connection == null || !actor.audience.contains(connection) || !isConnected(connection)) {
            return false;
        }
        return connection.isRelevantTo(actor.current.x(), actor.current.y());
    }

    private static StatePacket createClimbPacket(Actor actor, UUID citizenId, Climb previousClimb,
            Climb climb, boolean changed) {
        if (!changed) {
            return null;
        }
        try {
            if (climb != null) {
                return ClimbPacket.enter(actor.view.player(), climb);
            }
            if (previousClimb != null && previousClimb.high()) {
                return ClimbPacket.exit(actor.view.player(), previousClimb);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to build climb state packet for citizen {}", citizenId, e);
        }
        return null;
    }

    private Actor createActor(Citizen citizen, long nowMillis) {
        short networkId;
        try {
            int playerLimit = ServerOptions.getInstance().getMaxPlayers();
            networkId = onlineIds.acquire(playerLimit, Replication::isOccupied, nowMillis);
        } catch (RuntimeException e) {
            scheduleRetry(citizen.id(), nowMillis, "identifier allocation failed", e);
            return null;
        }
        if (networkId < 0) {
            scheduleRetry(citizen.id(), nowMillis, "no free network identifier", null);
            return null;
        }
        PlayerView view;
        try {
            view = new PlayerView(citizen, networkId);
        } catch (RuntimeException e) {
            onlineIds.release(networkId, nowMillis);
            scheduleRetry(citizen.id(), nowMillis, "player view initialization failed", e);
            return null;
        }
        return new Actor(citizen, networkId, view);
    }

    private static boolean isOccupied(int candidate) {
        if (GameServer.IDToPlayerMap.containsKey((short) candidate)) {
            return true;
        }
        int slot = candidate / 4;
        UdpConnection[] slots = GameServer.SlotToConnection;
        return slot >= 0 && slot < slots.length && slots[slot] != null;
    }

    private boolean join(Actor actor, UdpConnection connection, long nowMillis) {
        if (!isConnected(connection)) {
            return false;
        }
        if (!actor.shown) {
            Citizen latest = index.get(actor.id);
            if (latest != null) {
                actor.current = latest;
            }
            if (shouldDeferFirstShow(actor.shown, isFirstShowAllowed(actor.current))) {
                return false;
            }
        }
        try {
            actor.view.show(connection);
        } catch (RuntimeException e) {
            actor.joinFailed = true;
            LOGGER.warn("Failed to spawn citizen {} on connection {}",
                    actor.id, connection.getConnectedGUID(), e);
            return false;
        }
        actor.shown = true;
        actor.lastSent.put(connection, nowMillis);
        try {
            actor.view.send(connection);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to send initial movement of citizen {} to connection {}",
                    actor.id, connection.getConnectedGUID(), e);
        }
        return true;
    }

    private void leave(Actor actor, UdpConnection connection) {
        actor.lastSent.remove(connection);
        if (!isConnected(connection)) {
            return;
        }
        try {
            actor.view.hide(connection);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to hide citizen {} from connection {}",
                    actor.id, connection.getConnectedGUID(), e);
        }
    }

    private void maintainActor(Actor actor, long nowMillis) {
        for (UdpConnection connection : actor.audience.snapshot()) {
            if (!isConnected(connection)) {
                actor.audience.drop(connection);
                actor.lastSent.remove(connection);
                continue;
            }
            Long lastSent = actor.lastSent.get(connection);
            if (lastSent == null || nowMillis - lastSent >= HEARTBEAT_MILLIS) {
                try {
                    actor.view.send(connection);
                    actor.lastSent.put(connection, nowMillis);
                } catch (RuntimeException e) {
                    LOGGER.warn("Failed to send heartbeat for citizen {} to connection {}",
                            actor.id, connection.getConnectedGUID(), e);
                }
            }
        }
    }

    private void deactivate(Actor actor, long nowMillis) {
        actors.remove(actor.id, actor);
        actorsByNetworkId.remove(actor.networkId, actor);
        actor.audience.clear();
        actor.lastSent.clear();
        closeView(actor);
        onlineIds.release(actor.networkId, nowMillis);
    }

    private void removeActorWithHide(Actor actor, long nowMillis) {
        for (UdpConnection connection : actor.audience.snapshot()) {
            leave(actor, connection);
        }
        deactivate(actor, nowMillis);
    }

    private boolean presentFall(Actor actor, long nowMillis) {
        Citizen finalState = actor.current.withZombieVisible(false);
        VariableSyncPacket knockedDown = new VariableSyncPacket();
        try {
            actor.view.update(finalState, 0f, finalState.angle(), Gait.WALK);
            knockedDown.setData(actor.view.player(), KNOCKED_DOWN_VARIABLE, true);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to prepare falling pose for dead citizen {}", actor.id, e);
            return false;
        }
        actor.current = finalState;
        boolean sent = false;
        for (UdpConnection connection : actor.audience.snapshot()) {
            if (!isConnected(connection)) {
                actor.audience.drop(connection);
                actor.lastSent.remove(connection);
                continue;
            }
            try {
                actor.view.send(connection);
                PlayerView.sendOrdered(connection, PacketTypes.PacketType.VariableSync, knockedDown);
                actor.lastSent.put(connection, nowMillis);
                sent = true;
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to send falling death of citizen {} to connection {}",
                        actor.id, connection.getConnectedGUID(), e);
            }
        }
        return sent;
    }

    static boolean canPresentFall(boolean activeAudience, boolean climbing) {
        return activeAudience && !climbing;
    }

    static long fallDeadline(long nowMillis) {
        return nowMillis + DEATH_FALL_MILLIS;
    }

    static boolean fallExpired(long deadlineMillis, long nowMillis) {
        return nowMillis >= deadlineMillis;
    }

    private static void closeView(Actor actor) {
        try {
            actor.view.close();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to close player view of citizen {}", actor.id, e);
        }
    }

    private boolean isFirstShowAllowed(Citizen citizen) {
        if (citizen == null) {
            return true;
        }
        try {
            return firstShowAllowed.test(citizen);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to evaluate first-show state for citizen {}",
                    citizen.id(), e);
            return true;
        }
    }

    static boolean shouldDeferFirstShow(boolean alreadyShown, boolean firstShowAllowed) {
        return !alreadyShown && !firstShowAllowed;
    }

    private static long nowMillis() {
        return System.nanoTime() / 1_000_000L;
    }

    private boolean canAttempt(UUID id, long nowMillis) {
        RetryState retry = retries.get(id);
        return retry == null || nowMillis >= retry.nextMillis;
    }

    private void scheduleRetry(UUID id, long nowMillis, String reason, Throwable error) {
        RetryState previous = retries.get(id);
        long delay = previous == null
                ? INITIAL_RETRY_MILLIS
                : Math.min(previous.delayMillis * 2, MAX_RETRY_MILLIS);
        retries.put(id, new RetryState(nowMillis + delay, delay));
        if (error != null) {
            LOGGER.warn("Citizen {} activation failed ({}); retrying in {} ms", id, reason, delay, error);
        } else {
            LOGGER.warn("Citizen {} activation failed ({}); retrying in {} ms", id, reason, delay);
        }
    }

    private static final class Actor {
        private final UUID id;
        private final short networkId;
        private Citizen current;
        private final PlayerView view;
        private final Audience<UdpConnection> audience;
        private final Map<UdpConnection, Long> lastSent = new HashMap<>();
        private Climb previousClimb;
        private boolean joinFailed;
        private boolean shown;

        private Actor(Citizen citizen, short networkId, PlayerView view) {
            this.id = citizen.id();
            this.networkId = networkId;
            this.current = citizen;
            this.view = view;
            this.audience = new Audience<>(SNAPSHOT_RATE_MILLIS);
        }
    }

    private static final class Falling {
        private final Actor actor;
        private final long deadlineMillis;

        private Falling(Actor actor, long deadlineMillis) {
            this.actor = actor;
            this.deadlineMillis = deadlineMillis;
        }
    }

    private static final class RetryState {
        private final long nextMillis;
        private final long delayMillis;

        private RetryState(long nextMillis, long delayMillis) {
            this.nextMillis = nextMillis;
            this.delayMillis = delayMillis;
        }
    }
}
