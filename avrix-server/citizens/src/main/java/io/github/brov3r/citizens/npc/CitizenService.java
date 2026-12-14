package io.github.brov3r.citizens.npc;

import com.avrix.api.events.EventManager;
import io.github.brov3r.citizens.api.CitizensEvents;
import io.github.brov3r.citizens.api.RoutineRegistry;
import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.movement.Navigator;
import io.github.brov3r.citizens.network.CitizenCorpse;
import io.github.brov3r.citizens.network.Replication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.GameTime;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.raknet.UdpConnection;
import zombie.inventory.types.HandWeapon;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Coordinates citizen commands, navigation, replication and persistence.
 * <p>
 * All public methods are synchronized so callers can safely invoke commands and the game-thread
 * tick from different threads. Commands never teleport citizens: movement and facing changes are
 * applied incrementally by {@link #tick()}.
 */
public final class CitizenService {

    private static final Logger LOGGER = LoggerFactory.getLogger(CitizenService.class);

    private static final long REFRESH_INTERVAL_MILLIS = 250L;
    private static final long SAVE_INTERVAL_MILLIS = 2000L;
    private static final long ATTACKER_COOLDOWN_MILLIS = 250L;
    private static final int ZOMBIE_DAMAGE = 20;
    private static final int PLAYER_DAMAGE = 25;
    private static final int PAGE_SIZE = 8;
    private static final double MAX_COMMAND_DISTANCE = 40.0;
    private static final float MAX_TICK_SECONDS = 0.1f;
    private static final int MAX_EVENTS_PER_DRAIN = 64;

    private final CitizenStore store;
    private final CitizenIndex index;
    private final Replication replication;
    private final Predicate<UUID> talking;
    private final Autonomy autonomy;
    private final ZombieEncounters zombieEncounters = new ZombieEncounters();
    private final Map<UUID, Navigator> navigations = new HashMap<>();
    private final Set<UUID> approaching = new HashSet<>();
    private final Set<UUID> autonomous = new LinkedHashSet<>();
    private final Map<UUID, Citizen> dirty = new LinkedHashMap<>();
    private final Set<UUID> pendingDeletes = new LinkedHashSet<>();
    private final Map<UUID, String> pendingDeleteNames = new HashMap<>();
    private final Map<UUID, CombatMemory> combatMemories = new HashMap<>();
    private final Map<UUID, Map<AttackerKey, Long>> attackCooldowns = new HashMap<>();
    private final Map<UUID, Citizen> pendingCorpses = new LinkedHashMap<>();
    private final Deque<Citizen> readyCorpses = new ArrayDeque<>();
    private final Deque<CitizenEvent> eventQueue = new ArrayDeque<>();
    private Consumer<Citizen> corpseSink = CitizenCorpse::spawn;

    private boolean closed;
    private boolean drainingEvents;
    private boolean refreshPending = true;
    private boolean flushRequested;
    private PendingBatch inFlight;
    private long lastRefreshMillis;
    private long lastTickMillis;
    private long lastSaveMillis;
    private long retryAtMillis = Long.MIN_VALUE;

    /**
     * Creates a service for the given store and preloaded citizens.
     *
     * @param store  persistence store that owns the citizen scope, not closed by this service
     * @param loaded citizens already loaded from the store, inserted into the index once
     * @throws NullPointerException if {@code store} or {@code loaded} is null
     */
    public CitizenService(CitizenStore store, List<Citizen> loaded) {
        this(store, loaded, null, null, id -> false);
    }

    /**
     * Creates a service for the given store with autonomy, population and dialogue integration.
     *
     * @param store   persistence store that owns the citizen scope, not closed by this service
     * @param loaded  citizens already loaded from the store, inserted into the index once
     * @param root    configuration root containing autonomy and population settings, may be null
     * @param registry shared routine registry, may be null when autonomy is not configured
     * @param talking dialogue state probe invoked outside the service monitor, may be null
     * @throws NullPointerException if {@code store} or {@code loaded} is null
     */
    public CitizenService(CitizenStore store, List<Citizen> loaded, ConfigurationNode root,
                          RoutineRegistry registry, Predicate<UUID> talking) {
        this.store = Objects.requireNonNull(store, "store");
        Objects.requireNonNull(loaded, "loaded");
        this.talking = talking == null ? id -> false : talking;
        this.index = new CitizenIndex();
        for (Citizen citizen : loaded) {
            index.put(citizen);
        }
        this.autonomy = root == null || registry == null ? null : new Autonomy(root, registry);
        this.replication = new Replication(index,
                autonomy == null ? citizen -> true : autonomy::firstShowAllowed);
        long now = nowMillis();
        this.lastRefreshMillis = now;
        this.lastTickMillis = now;
        this.lastSaveMillis = now;
    }

    /**
     * Advances service state by one game tick.
     * <p>
     * Refreshes replication at most every 250 ms, advances only active navigations with a delta
     * clamped to 0.1 seconds, and persists dirty poses periodically. Lost observers cancel their
     * navigation and persist the last pose instead of moving dormant citizens.
     */
    public void tick() {
        long now;
        float seconds;
        Autonomy.Plan plan = null;
        List<UUID> dialogueChecks = List.of();
        synchronized (this) {
            if (closed) {
                return;
            }
            now = nowMillis();
            long elapsedMillis = now - lastTickMillis;
            lastTickMillis = now;
            seconds = (float) Math.min(MAX_TICK_SECONDS, Math.max(0L, elapsedMillis) / 1000.0);

            if (refreshPending || now - lastRefreshMillis >= REFRESH_INTERVAL_MILLIS) {
                replication.refresh(now);
                try {
                    zombieEncounters.refresh(replication, index, now);
                } catch (RuntimeException e) {
                    LOGGER.error("Failed to refresh zombie encounters", e);
                }
                lastRefreshMillis = now;
                refreshPending = false;
            }

            pollInFlight(now);
            expireCombatMemories(now);
            pruneAttackCooldowns(now);
            tickNavigations(now, seconds);
            if (autonomy != null && !autonomous.isEmpty()) {
                stopIneligibleAutonomous(now);
            }
            LinkedHashSet<UUID> checks = null;
            if (autonomy != null && !autonomous.isEmpty()) {
                checks = new LinkedHashSet<>(autonomous);
            }
            if (autonomy != null && autonomy.enabled() && autonomy.due(now)) {
                plan = autonomy.planCycle(replication.activeIds(), now, autonomous.size());
                if (plan != null && !plan.candidates().isEmpty()) {
                    if (checks == null) {
                        checks = new LinkedHashSet<>();
                    }
                    checks.addAll(plan.candidates());
                }
            }
            if (checks != null) {
                dialogueChecks = List.copyOf(checks);
            }
        }

        Set<UUID> talkingIds = Set.of();
        if (!dialogueChecks.isEmpty()) {
            Set<UUID> found = new HashSet<>();
            for (UUID id : dialogueChecks) {
                try {
                    if (talking.test(id)) {
                        found.add(id);
                    }
                } catch (RuntimeException e) {
                    LOGGER.warn("Failed to check dialogue state for citizen {}", id, e);
                }
            }
            talkingIds = found;
        }

        synchronized (this) {
            if (closed) {
                return;
            }
            if (autonomy != null) {
                if (!autonomous.isEmpty()) {
                    stopDialoguingAutonomous(now, talkingIds);
                }
                if (plan != null && autonomy.claim(plan)) {
                    runAutomation(plan, talkingIds, now);
                }
            }
            if (now - lastSaveMillis >= SAVE_INTERVAL_MILLIS) {
                lastSaveMillis = now;
                if (hasPendingChanges()) {
                    flushRequested = true;
                }
            }
            attemptFlush(now);
            replication.finishDeaths(now);
            deliverReadyCorpses();
            drainEvents();
        }
    }

    /**
     * Reserves replication state for the given connection.
     *
     * @param connection player connection to reserve replication state for
     */
    public synchronized void reserve(UdpConnection connection) {
        if (closed) {
            return;
        }
        replication.reserve(connection, nowMillis());
    }

    /**
     * Forwards a replication request for one online identifier.
     *
     * @param id         online identifier requested by the client
     * @param connection connection that sent the request
     */
    public synchronized void request(short id, UdpConnection connection) {
        if (closed) {
            return;
        }
        replication.request(id, connection);
    }

    /**
     * Resolves the visible player for an online identifier through replication.
     *
     * @param id         online identifier requested by the client
     * @param connection connection that sent the request
     * @return visible player, or null when unavailable or the service is closed
     */
    public synchronized IsoPlayer visiblePlayer(short id, UdpConnection connection) {
        if (closed) {
            return null;
        }
        return replication.visiblePlayer(id, connection);
    }

    /**
     * Finds the citizen visible to a connection under the given temporary online identifier.
     *
     * @param id     temporary online identifier of the citizen
     * @param viewer connection whose visibility scope is checked
     * @return visible citizen snapshot, or null when the service is closed, the viewer is null, or
     *         no active citizen is visible under the identifier
     */
    public synchronized Citizen findVisibleByOnlineId(short id, UdpConnection viewer) {
        if (closed || viewer == null || id < 0) {
            return null;
        }
        IsoPlayer player = replication.visiblePlayer(id, viewer);
        if (player == null) {
            return null;
        }
        UUID citizenId = replication.visibleId(player, viewer);
        if (citizenId == null) {
            return null;
        }
        return index.get(citizenId);
    }

    /**
     * Checks whether a citizen is currently visible to the given connection.
     *
     * @param id         unique identifier of the citizen, may be null
     * @param connection connection whose visibility scope is checked, may be null
     * @return true when the citizen has an active player view visible to the connection
     */
    public synchronized boolean visible(UUID id, UdpConnection connection) {
        if (closed || id == null || connection == null) {
            return false;
        }
        IsoPlayer player = replication.player(id);
        if (player == null) {
            return false;
        }
        return id.equals(replication.visibleId(player, connection));
    }

    /**
     * Creates a citizen next to the sender with zombie visibility and mortality disabled.
     *
     * @param sender   player creating the citizen, must be on the map
     * @param name     unique citizen display name
     * @param female   whether the citizen uses the female body model
     * @param clothing clothing identifiers of the new citizen
     * @param hand     held item identifier, or an empty string when empty-handed
     * @return success message, or a clear English error when the command is rejected
     */
    public synchronized String create(IsoPlayer sender, String name, boolean female,
                                       List<String> clothing, String hand) {
        return create(sender, name, female, clothing, hand, false, false, List.of());
    }

    /**
     * Creates a citizen next to the sender with mortality disabled and empty loot.
     *
     * @param sender        player creating the citizen, must be on the map
     * @param name          unique citizen display name
     * @param female        whether the citizen uses the female body model
     * @param clothing      clothing identifiers of the new citizen
     * @param hand          held item identifier, or an empty string when empty-handed
     * @param zombieVisible whether zombies are attracted to the citizen
     * @return success message, or a clear English error when the command is rejected
     */
    public synchronized String create(IsoPlayer sender, String name, boolean female,
                                       List<String> clothing, String hand, boolean zombieVisible) {
        return create(sender, name, female, clothing, hand, zombieVisible, false, List.of());
    }

    /**
     * Creates a citizen next to the sender and queues its immediate persistence.
     *
     * @param sender        player creating the citizen, must be on the map
     * @param name          unique citizen display name
     * @param female        whether the citizen uses the female body model
     * @param clothing      clothing identifiers of the new citizen
     * @param hand          held item identifier, or an empty string when empty-handed
     * @param zombieVisible whether zombies are attracted to the citizen
     * @param mortal        whether the citizen can take lethal damage
     * @param loot          item identifiers stored in the citizen loot list
     * @return success message, or a clear English error when the command is rejected
     */
    public synchronized String create(IsoPlayer sender, String name, boolean female,
                                       List<String> clothing, String hand, boolean zombieVisible,
                                       boolean mortal, List<String> loot) {
        if (closed) {
            return "Citizen service is closed.";
        }
        if (sender == null || sender.getSquare() == null) {
            return "Sender is not on the map.";
        }
        if (name == null) {
            return "Citizen name is required.";
        }
        if (!Citizen.validName(name)) {
            return "Invalid citizen name: " + name;
        }
        if (index.named(name) != null) {
            return "Citizen already exists: " + name;
        }
        if (clothing == null) {
            return "Clothing list is required.";
        }
        for (String item : clothing) {
            if (item == null) {
                return "Clothing entries must not be null.";
            }
        }
        if (hand == null) {
            return "Hand item is required.";
        }
        if (loot == null) {
            return "Loot list is required.";
        }
        for (String item : loot) {
            if (item == null) {
                return "Loot entries must not be null.";
            }
        }

        Citizen origin;
        try {
            origin = new Citizen(UUID.randomUUID(), name, female, clothing, hand,
                    sender.getX(), sender.getY(), (int) Math.floor(sender.getZ()), 0f,
                    Gait.WALK, zombieVisible, mortal, Citizen.MAX_HEALTH, loot);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to build citizen origin for {}", name, e);
            return "Invalid citizen data: " + e.getMessage();
        }

        Citizen spawned;
        try {
            // Citizens are not server moving objects, so reject tiles already used by indexed NPCs.
            spawned = Navigator.spawn(origin, this::isSpawnTileFree);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to spawn citizen {}", name, e);
            return "Failed to spawn citizen " + name + ".";
        }
        if (spawned == null) {
            return "No free adjacent position to spawn citizen " + name + ".";
        }

        try {
            Replication.validate(spawned);
        } catch (IllegalArgumentException e) {
            return "Invalid citizen: " + e.getMessage();
        }

        index.put(spawned);
        markDirty(spawned);
        refreshPending = true;
        requestFlush(nowMillis());
        queueEvent(CitizensEvents.CREATED, spawned);
        drainEvents();
        return "Created citizen " + spawned.name() + " at " + formatLocation(spawned) + ".";
    }

    /**
     * Places a citizen at its supplied position as externally managed data.
     * <p>
     * Unlike the creation command, this method trusts the caller with the position and does not
     * search for an adjacent free tile, so positions on unloaded map squares are accepted. Items
     * are validated through {@link Replication#validate(Citizen)} and persistence is requested on
     * the same path as citizen commands.
     *
     * @param citizen citizen to place, may be null
     * @return true when the citizen was stored, false when the service is closed, the citizen is
     *         null, its identifier or name duplicates an indexed or pending death or deletion
     *         citizen, or its items are invalid
     */
    public synchronized boolean spawn(Citizen citizen) {
        if (closed || citizen == null) {
            return false;
        }
        if (index.get(citizen.id()) != null || index.named(citizen.name()) != null) {
            return false;
        }
        if (isPendingCitizen(citizen) || isTemporary(citizen.id())) {
            return false;
        }
        try {
            Replication.validate(citizen);
        } catch (IllegalArgumentException e) {
            LOGGER.warn("Rejected spawn of citizen {} ({}) with invalid items",
                    citizen.name(), citizen.id(), e);
            return false;
        }
        index.put(citizen);
        markDirty(citizen);
        refreshPending = true;
        requestFlush(nowMillis());
        queueEvent(CitizensEvents.CREATED, citizen);
        drainEvents();
        return true;
    }

    /**
     * Finds a citizen by identifier.
     *
     * @param id unique identifier of the citizen, may be null
     * @return matching citizen snapshot, or null when absent, id is null, or the service is closed
     */
    public synchronized Citizen get(UUID id) {
        if (closed || id == null) {
            return null;
        }
        return index.get(id);
    }

    /**
     * Lists citizens inside the axis-aligned square centered on the given coordinates.
     * <p>
     * The z coordinate is ignored and the returned list is immutable.
     *
     * @param x center x coordinate of the query square, must be finite
     * @param y center y coordinate of the query square, must be finite
     * @param radius half-size of the square in tiles; negative values return an empty list
     * @return immutable list of matching citizens, or an empty list when the service is closed
     * @throws IllegalArgumentException if x or y is not finite
     */
    public synchronized List<Citizen> nearby(float x, float y, int radius) {
        if (closed) {
            return List.of();
        }
        return index.nearby(x, y, radius);
    }

    /**
     * Finds a citizen by display name ignoring case.
     *
     * @param name display name to look up, may be null
     * @return matching citizen, or null when absent or the service is closed
     */
    public synchronized Citizen find(String name) {
        if (closed) {
            return null;
        }
        return index.named(name);
    }

    /**
     * Describes a citizen profile, location and current status.
     *
     * @param name display name of the citizen
     * @return profile, location and status description, or a clear English error
     */
    public synchronized String info(String name) {
        if (closed) {
            return "Citizen service is closed.";
        }
        Citizen citizen = index.named(name);
        if (citizen == null) {
            return "Citizen not found: " + name;
        }
        String status = replication.active(citizen.id()) ? "active" : "dormant";
        Navigator navigation = navigations.get(citizen.id());
        String activity;
        if (navigation == null) {
            activity = "idle";
        } else if (navigation.blocked()) {
            activity = "blocked";
        } else if (navigation.done()) {
            activity = "finishing";
        } else {
            activity = "navigating";
        }
        long now = nowMillis();
        CombatMemory memory = combatMemories.get(citizen.id());
        CombatMemory.Reaction reaction = CombatMemory.Reaction.IDLE;
        String source = "none";
        String target = "none";
        if (memory != null) {
            if (memory.expired(now)) {
                combatMemories.remove(citizen.id());
            } else {
                CombatMemory.Reaction current = memory.reaction(citizen, now);
                if (current != null) {
                    reaction = current;
                }
                CombatMemory.Source currentSource = memory.source();
                if (currentSource != null) {
                    source = currentSource.name();
                }
                target = String.valueOf(memory.targetId());
            }
        }
        return String.format(Locale.ROOT,
                "Citizen %s (id=%s): %s, gait=%s, zombies=%s, mortal=%s, health=%d, loot=%s, "
                        + "clothing=%s, hand=%s, location=%s, angle=%.3f, status=%s, "
                        + "navigation=%s, reaction=%s, source=%s, targetId=%s",
                citizen.name(), citizen.id(), citizen.female() ? "female" : "male",
                citizen.gait(), citizen.zombieVisible(), citizen.mortal(), citizen.health(),
                citizen.loot(), citizen.clothing(), citizen.hand(), formatLocation(citizen),
                citizen.angle(), status, activity, reaction, source, target);
    }

    /**
     * Lists citizens sorted by name using one-based small pages.
     *
     * @param page one-based page number
     * @return count header and page entries, an explicit {@code Citizens: 0} when empty, or a
     *         clear English error
     */
    public synchronized String list(int page) {
        if (closed) {
            return "Citizen service is closed.";
        }
        if (page < 1) {
            return "Page must be 1 or greater.";
        }
        List<Citizen> sorted = new ArrayList<>(index.all());
        sorted.sort(Comparator.comparing((Citizen citizen) -> citizen.name().toLowerCase(Locale.ROOT))
                .thenComparing(Citizen::name));
        int total = sorted.size();
        if (total == 0) {
            return "Citizens: 0";
        }
        int pages = (total + PAGE_SIZE - 1) / PAGE_SIZE;
        if (page > pages) {
            return "Page " + page + " is out of range. Citizens: " + total + " (pages: " + pages + ").";
        }
        StringBuilder builder = new StringBuilder();
        builder.append("Citizens: ").append(total)
                .append(" (page ").append(page).append('/').append(pages).append(')');
        int from = (page - 1) * PAGE_SIZE;
        int to = Math.min(total, from + PAGE_SIZE);
        for (int i = from; i < to; i++) {
            Citizen citizen = sorted.get(i);
            builder.append('\n').append(i + 1).append(". ").append(citizen.name())
                    .append(' ').append(formatLocation(citizen));
        }
        return builder.toString();
    }

    /**
     * Orders an active citizen on the sender's floor to walk toward the sender.
     *
     * @param sender player issuing the command, must be on the map
     * @param name   display name of the citizen
     * @return acknowledgement message, or a clear English error when the command is rejected
     */
    public synchronized String come(IsoPlayer sender, String name) {
        if (closed) {
            return "Citizen service is closed.";
        }
        if (sender == null || sender.getSquare() == null) {
            return "Sender is not on the map.";
        }
        Citizen citizen = index.named(name);
        if (citizen == null) {
            return "Citizen not found: " + name;
        }
        if (isClimbing(citizen.id())) {
            return "Citizen " + citizen.name()
                    + " is climbing and cannot come until the climb finishes.";
        }
        if (!replication.active(citizen.id())) {
            return "Citizen " + citizen.name() + " is not active.";
        }
        int senderFloor = (int) Math.floor(sender.getZ());
        if (citizen.z() != senderFloor) {
            return "Citizen " + citizen.name() + " is not on your floor.";
        }
        double dx = citizen.x() - sender.getX();
        double dy = citizen.y() - sender.getY();
        if (dx * dx + dy * dy > MAX_COMMAND_DISTANCE * MAX_COMMAND_DISTANCE) {
            return "Citizen " + citizen.name() + " is too far away; maximum range is "
                    + (int) MAX_COMMAND_DISTANCE + ".";
        }
        int targetX = (int) Math.floor(sender.getX());
        int targetY = (int) Math.floor(sender.getY());
        if (beginCome(citizen, targetX, targetY) == null) {
            return "Failed to start navigation for citizen " + citizen.name() + ".";
        }
        return "Citizen " + citizen.name() + " is coming to (" + targetX + ", " + targetY + ").";
    }

    /**
     * Starts approach navigation toward an adjacent cardinal tile of the target tile.
     * <p>
     * The target tile itself is never entered; the citizen stops on an open adjacent cardinal
     * tile on its current vertical level. Only active citizens can be ordered to move, and
     * navigation is rejected while a fence or window crossing is in progress.
     *
     * @param id unique identifier of the citizen
     * @param x x coordinate of the target tile on the citizen's level
     * @param y y coordinate of the target tile on the citizen's level
     * @return true when navigation was started, false when the service is closed, the citizen is
     *         missing or inactive, the citizen is climbing, or navigation could not be started
     */
    public synchronized boolean moveTo(UUID id, int x, int y) {
        if (closed || id == null) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (citizen == null) {
            return false;
        }
        if (isClimbing(id) || !replication.active(id)) {
            return false;
        }
        return beginCome(citizen, x, y) != null;
    }

    /**
     * Changes a citizen facing gradually when active or updates the saved angle when dormant.
     *
     * @param name  display name of the citizen
     * @param angle target facing direction in radians, must be finite
     * @return acknowledgement message, or a clear English error when the command is rejected
     */
    public synchronized String face(String name, float angle) {
        if (closed) {
            return "Citizen service is closed.";
        }
        Citizen citizen = index.named(name);
        if (citizen == null) {
            return "Citizen not found: " + name;
        }
        if (!Float.isFinite(angle)) {
            return "Angle must be finite.";
        }
        if (isClimbing(citizen.id())) {
            return "Citizen " + citizen.name()
                    + " is climbing and cannot change facing until the climb finishes.";
        }
        if (replication.active(citizen.id())) {
            try {
                Navigator navigator = Navigator.face(angle);
                if (navigator == null) {
                    return "Failed to start facing change for citizen " + citizen.name() + ".";
                }
                UUID id = citizen.id();
                boolean wasAuto = autonomous.remove(id);
                cancelPassage(navigations.get(id), id, "replacement");
                navigations.put(id, navigator);
                approaching.remove(id);
                if (wasAuto && autonomy != null) {
                    autonomy.deactivate(id, nowMillis());
                }
            } catch (RuntimeException e) {
                LOGGER.error("Failed to start facing change for citizen {}", citizen.name(), e);
                return "Failed to start facing change for citizen " + citizen.name() + ".";
            }
            return "Citizen " + citizen.name() + " is turning to angle " + angle + ".";
        }
        Citizen updated = citizen.at(citizen.x(), citizen.y(), citizen.z(), angle);
        if (!updated.equals(citizen)) {
            index.put(updated);
            markDirty(updated);
        }
        return "Citizen " + citizen.name() + " facing set to " + angle + ".";
    }

    /**
     * Changes the gait of a citizen.
     * <p>
     * An active idle citizen receives an immediate stationary motion update so pose changes such
     * as sneaking are refreshed; an active navigation continues with the new pace on the next tick.
     *
     * @param name display name of the citizen
     * @param gait new gait to apply
     * @return acknowledgement message, or a clear English error when the command is rejected
     */
    public synchronized String move(String name, Gait gait) {
        if (closed) {
            return "Citizen service is closed.";
        }
        Citizen citizen = index.named(name);
        if (citizen == null) {
            return "Citizen not found: " + name;
        }
        if (gait == null) {
            return "Gait is required.";
        }
        if (isClimbing(citizen.id())) {
            return "Citizen " + citizen.name()
                    + " is climbing and cannot change gait until the climb finishes.";
        }
        Citizen updated = citizen.withGait(gait);
        index.put(updated);
        markDirty(updated);
        long now = nowMillis();
        try {
            if (replication.active(updated.id()) && !navigations.containsKey(updated.id())) {
                replication.motion(updated, 0f, now);
            }
        } catch (RuntimeException e) {
            LOGGER.error("Failed to refresh motion for citizen {}", updated.name(), e);
            return "Citizen " + updated.name() + " gait updated, but motion refresh failed.";
        } finally {
            requestFlush(now);
        }
        return "Citizen " + updated.name() + " gait set to " + gait + ".";
    }

    /**
     * Changes whether zombies are attracted to a citizen.
     * <p>
     * An active idle citizen receives an immediate stationary motion update; an active navigation
     * carries the new visibility on the next tick without disruption.
     *
     * @param name    display name of the citizen
     * @param enabled whether zombies are attracted to the citizen
     * @return acknowledgement message, or a clear English error when the command is rejected
     */
    public synchronized String zombies(String name, boolean enabled) {
        if (closed) {
            return "Citizen service is closed.";
        }
        Citizen citizen = index.named(name);
        if (citizen == null) {
            return "Citizen not found: " + name;
        }
        Citizen updated = citizen.withZombieVisible(enabled);
        index.put(updated);
        zombieEncounters.forget(updated.id());
        if (!enabled) {
            CombatMemory memory = combatMemories.get(updated.id());
            if (memory != null && memory.source() == CombatMemory.Source.ZOMBIE) {
                combatMemories.remove(updated.id());
            }
        }
        markDirty(updated);
        long now = nowMillis();
        try {
            if (replication.active(updated.id()) && !navigations.containsKey(updated.id())) {
                replication.motion(updated, 0f, now);
            }
        } catch (RuntimeException e) {
            LOGGER.error("Failed to refresh motion for citizen {}", updated.name(), e);
            return "Citizen " + updated.name()
                    + " zombie visibility updated, but motion refresh failed.";
        } finally {
            requestFlush(now);
        }
        return "Citizen " + updated.name() + " zombie visibility "
                + (enabled ? "enabled" : "disabled") + ".";
    }

    /**
     * Changes whether a citizen can take lethal damage.
     *
     * @param name    display name of the citizen
     * @param enabled whether the citizen is mortal
     * @return acknowledgement message, or a clear English error when the command is rejected
     */
    public synchronized String mortal(String name, boolean enabled) {
        if (closed) {
            return "Citizen service is closed.";
        }
        Citizen citizen = index.named(name);
        if (citizen == null) {
            return "Citizen not found: " + name;
        }
        if (enabled && isTemporary(citizen.id())) {
            return "Temporary citizen " + citizen.name() + " cannot be made mortal.";
        }
        Citizen updated = citizen.withMortal(enabled);
        index.put(updated);
        if (!enabled) {
            combatMemories.remove(updated.id());
        }
        markDirty(updated);
        requestFlush(nowMillis());
        return "Citizen " + updated.name() + " mortality "
                + (enabled ? "enabled" : "disabled") + ".";
    }

    /**
     * Applies confirmed damage from a zombie attack targeting a visible citizen.
     *
     * @param zombie   attacking zombie verified by the caller as freshly owned
     * @param targetId temporary online identifier targeted by the attack
     */
    public synchronized void zombieAttack(IsoZombie zombie, short targetId) {
        if (closed || zombie == null) {
            return;
        }
        UdpConnection owner = zombie.getOwner();
        IsoPlayer target = replication.visiblePlayer(targetId, owner);
        if (target == null) {
            return;
        }
        UUID id = replication.visibleId(target, owner);
        if (id == null) {
            return;
        }
        Citizen citizen = index.get(id);
        if (citizen == null || !citizen.mortal() || !citizen.zombieVisible()) {
            return;
        }
        long now = nowMillis();
        if (!zombieEncounters.attacked(zombie, targetId, citizen, now)) {
            return;
        }
        damage(id, CombatMemory.Source.ZOMBIE, zombie.getOnlineID(),
                zombie.getX(), zombie.getY(), (int) Math.floor(zombie.getZ()), now,
                isRangedWeapon(target));
    }

    /**
     * Records a zombie targeting observation for a visible, zombie-visible citizen.
     *
     * @param zombie   zombie whose targeting state was observed
     * @param targetId temporary online identifier of the observed citizen target
     */
    public synchronized void zombieObservation(IsoZombie zombie, short targetId) {
        if (closed || zombie == null || targetId < 0) {
            return;
        }
        UdpConnection owner = zombie.getOwner();
        IsoPlayer target = replication.visiblePlayer(targetId, owner);
        if (target == null) {
            return;
        }
        UUID id = replication.visibleId(target, owner);
        if (id == null) {
            return;
        }
        Citizen citizen = index.get(id);
        if (citizen == null || !citizen.zombieVisible()) {
            return;
        }
        zombieEncounters.observe(zombie, targetId, citizen, nowMillis());
    }

    /**
     * Applies confirmed player damage to a visible citizen.
     *
     * @param attacker   player that hit the citizen
     * @param target     detached citizen player that was hit
     * @param connection connection that owns the attacking player
     */
    public synchronized void playerHit(IsoPlayer attacker, IsoPlayer target, UdpConnection connection) {
        if (closed || attacker == null || target == null || connection == null) {
            return;
        }
        UUID id = replication.visibleId(target, connection);
        if (id == null) {
            return;
        }
        Citizen citizen = index.get(id);
        if (citizen == null || !citizen.mortal()) {
            return;
        }
        long now = nowMillis();
        damage(id, CombatMemory.Source.PLAYER, attacker.getOnlineID(),
                attacker.getX(), attacker.getY(), (int) Math.floor(attacker.getZ()), now,
                isRangedWeapon(target));
    }

    /**
     * Stops navigation of a citizen and sends its stationary pose.
     *
     * @param name display name of the citizen
     * @return acknowledgement message, or a clear English error when the command is rejected
     */
    public synchronized String stop(String name) {
        if (closed) {
            return "Citizen service is closed.";
        }
        Citizen citizen = index.named(name);
        if (citizen == null) {
            return "Citizen not found: " + name;
        }
        UUID id = citizen.id();
        if (isClimbing(id)) {
            return "Citizen " + citizen.name()
                    + " is climbing and cannot stop until the climb finishes.";
        }
        approaching.remove(id);
        autonomous.remove(id);
        Navigator previous = navigations.remove(id);
        cancelPassage(previous, id, "stop");
        long now = nowMillis();
        if (autonomy != null) {
            autonomy.pause(id, now);
            autonomy.deactivate(id, now);
        }
        try {
            replication.motion(citizen, 0f, now);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to stop motion for citizen {}", citizen.name(), e);
            return "Failed to stop citizen " + citizen.name() + ".";
        } finally {
            requestFlush(now);
        }
        return "Citizen " + citizen.name() + " stopped.";
    }

    /**
     * Removes a citizen from the world, stops its navigation and queues its deletion.
     *
     * @param name display name of the citizen
     * @return acknowledgement message, or a clear English error when the command is rejected
     */
    public synchronized String remove(String name) {
        if (closed) {
            return "Citizen service is closed.";
        }
        Citizen citizen = index.named(name);
        if (citizen == null) {
            return "Citizen not found: " + name;
        }
        removeCitizen(citizen);
        drainEvents();
        return "Removed citizen " + citizen.name() + ".";
    }

    /**
     * Removes a citizen by identifier using the same removal and persistence path as the command.
     *
     * @param id unique identifier of the citizen, may be null
     * @return true when the citizen was removed, false when the service is closed, id is null, or
     *         no indexed citizen has this identifier
     */
    public synchronized boolean dismiss(UUID id) {
        if (closed || id == null) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (citizen == null) {
            return false;
        }
        removeCitizen(citizen);
        drainEvents();
        return true;
    }

    private void removeCitizen(Citizen citizen) {
        UUID id = citizen.id();
        boolean temporary = isTemporary(id);
        long now = nowMillis();
        index.remove(id);
        approaching.remove(id);
        autonomous.remove(id);
        Navigator navigation = navigations.remove(id);
        cancelPassage(navigation, id, "removal");
        dirty.remove(id);
        zombieEncounters.forget(id);
        combatMemories.remove(id);
        attackCooldowns.remove(id);
        if (autonomy != null) {
            autonomy.forget(id);
        }
        if (temporary) {
            try {
                replication.remove(id, now);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to remove temporary citizen {} from replication",
                        citizen.name(), e);
            }
            return;
        }
        pendingDeletes.add(id);
        pendingDeleteNames.put(id, normalizeName(citizen.name()));
        try {
            replication.remove(id, now);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to remove citizen {} from replication", citizen.name(), e);
        } finally {
            requestFlush(now);
        }
        queueEvent(CitizensEvents.REMOVED, citizen);
    }

    synchronized void damage(UUID id, CombatMemory.Source source, short onlineId,
                             float x, float y, int z, long nowMillis, boolean ranged) {
        if (closed || id == null || source == null) {
            return;
        }
        Citizen citizen = index.get(id);
        if (citizen == null || !citizen.mortal()) {
            return;
        }
        if (source == CombatMemory.Source.ZOMBIE && !citizen.zombieVisible()) {
            return;
        }
        Map<AttackerKey, Long> cooldowns = attackCooldowns.computeIfAbsent(id,
                ignored -> new HashMap<>());
        AttackerKey key = new AttackerKey(source, onlineId);
        Long previous = cooldowns.get(key);
        if (previous != null && nowMillis - previous < ATTACKER_COOLDOWN_MILLIS) {
            return;
        }
        cooldowns.put(key, nowMillis);

        CombatMemory memory = combatMemories.get(id);
        if (memory != null && memory.expired(nowMillis)) {
            combatMemories.remove(id);
            memory = null;
        }
        if (memory == null) {
            memory = new CombatMemory();
            combatMemories.put(id, memory);
        }
        memory.remember(source, onlineId, x, y, z, nowMillis, ranged);

        int amount = source == CombatMemory.Source.ZOMBIE ? ZOMBIE_DAMAGE : PLAYER_DAMAGE;
        int remaining = citizen.health() - amount;
        if (remaining > 0) {
            Citizen hurt = citizen.withHealth(remaining);
            index.put(hurt);
            markDirty(hurt);
            requestFlush(nowMillis());
            queueEvent(CitizensEvents.DAMAGED, hurt);
            drainEvents();
            return;
        }
        LOGGER.debug("Citizen {} ({}) died at {} from {} source",
                citizen.name(), citizen.id(), formatLocation(citizen), source);
        die(id, citizen);
        drainEvents();
    }

    private void die(UUID id, Citizen citizen) {
        if (isTemporary(id)) {
            removeCitizen(citizen);
            return;
        }
        index.remove(id);
        approaching.remove(id);
        autonomous.remove(id);
        Navigator navigation = navigations.remove(id);
        cancelPassage(navigation, id, "death");
        dirty.remove(id);
        pendingDeletes.add(id);
        pendingDeleteNames.put(id, normalizeName(citizen.name()));
        pendingCorpses.put(id, citizen);
        combatMemories.remove(id);
        attackCooldowns.remove(id);
        zombieEncounters.forget(id);
        if (autonomy != null) {
            autonomy.forget(id);
        }
        try {
            replication.beginDeath(id, nowMillis());
        } catch (RuntimeException e) {
            LOGGER.error("Failed to begin death for citizen {} ({})", citizen.name(), id, e);
        } finally {
            requestFlush(nowMillis());
        }
        queueEvent(CitizensEvents.DIED, citizen);
    }

    /**
     * Shuts the service down idempotently, enqueuing all final pending changes and closing
     * replication without blocking the caller.
     */
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        long now = nowMillis();
        try {
            for (Map.Entry<UUID, Navigator> entry : navigations.entrySet()) {
                cancelPassage(entry.getValue(), entry.getKey(), "close");
            }
            navigations.clear();
            pollInFlight(now);
            Map<UUID, Citizen> upserts = new LinkedHashMap<>();
            Set<UUID> deletes = new LinkedHashSet<>();
            if (inFlight != null) {
                inFlight.future().whenComplete((ignored, error) -> {
                    if (error != null) {
                        Throwable cause = error.getCause() != null ? error.getCause() : error;
                        LOGGER.error("Failed to persist citizen changes", cause);
                    }
                });
                upserts.putAll(inFlight.upserts());
                deletes.addAll(inFlight.deletes());
            }
            upserts.putAll(dirty);
            deletes.addAll(pendingDeletes);
            for (UUID id : pendingDeletes) {
                if (!dirty.containsKey(id)) {
                    upserts.remove(id);
                }
            }
            if (!upserts.isEmpty() || !deletes.isEmpty()) {
                enqueue(upserts, deletes, true, now);
            }
            inFlight = null;
            dirty.clear();
            pendingDeletes.clear();
            pendingDeleteNames.clear();
            pendingCorpses.clear();
            readyCorpses.clear();
            approaching.clear();
            autonomous.clear();
            eventQueue.clear();
            flushRequested = false;
        } finally {
            try {
                replication.close();
            } catch (RuntimeException e) {
                LOGGER.error("Failed to close citizen replication", e);
            }
        }
    }

    private void tickNavigations(long now, float seconds) {
        if (navigations.isEmpty()) {
            autonomous.clear();
            return;
        }
        boolean flushAfterTick = false;
        List<AutoOutcome> outcomes = new ArrayList<>();
        Iterator<Map.Entry<UUID, Navigator>> iterator = navigations.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Navigator> entry = iterator.next();
            UUID id = entry.getKey();
            Navigator navigator = entry.getValue();
            Citizen current = index.get(id);
            if (current == null) {
                approaching.remove(id);
                autonomous.remove(id);
                cancelPassage(navigator, id, "missing citizen");
                iterator.remove();
                continue;
            }
            boolean auto = autonomous.contains(id);
            boolean inactive = !replication.active(id);
            // Allow the active climb crossing to finish before stopping the automatic route.
            if (inactive && (!auto || navigator.climbing() == null)) {
                if (auto) {
                    autonomous.remove(id);
                    cancelPassage(navigator, id, "deactivation");
                    iterator.remove();
                    markDirty(current);
                    if (autonomy != null) {
                        autonomy.deactivate(id, now);
                    }
                    flushAfterTick = true;
                    continue;
                } else {
                    approaching.remove(id);
                    cancelPassage(navigator, id, "deactivation");
                    iterator.remove();
                    markDirty(current);
                    flushAfterTick = true;
                    continue;
                }
            }
            try {
                Gait gait = navigator.gait(current);
                Citizen next = navigator.advance(current, seconds, replication.player(id));
                if (next == null) {
                    throw new IllegalStateException("Navigator returned a null pose");
                }
                if (!next.equals(current)) {
                    index.put(next);
                    markDirty(next);
                }
                replication.motion(next, navigator.predictionDistance(), now, navigator.climbing(),
                        navigator.movementAngle(), gait);
                if (navigator.blocked()) {
                    LOGGER.warn("Citizen {} navigation blocked at {}: {}",
                            current.name(), formatLocation(next), navigator.blockedReason());
                    cancelPassage(navigator, id, "blocked");
                    iterator.remove();
                    if (auto) {
                        autonomous.remove(id);
                        outcomes.add(new AutoOutcome(id, false));
                    } else if (approaching.remove(id)) {
                        queueEvent(CitizensEvents.PATH_FAILED, next);
                    }
                    flushAfterTick = true;
                } else if (navigator.done()) {
                    iterator.remove();
                    if (auto) {
                        autonomous.remove(id);
                        outcomes.add(new AutoOutcome(id, true));
                    } else if (approaching.remove(id)) {
                        queueEvent(CitizensEvents.ARRIVED, next);
                    }
                    flushAfterTick = true;
                } else if (inactive && auto && navigator.climbing() == null) {
                    autonomous.remove(id);
                    cancelPassage(navigator, id, "deactivation");
                    iterator.remove();
                    if (autonomy != null) {
                        autonomy.deactivate(id, now);
                    }
                    flushAfterTick = true;
                }
            } catch (RuntimeException e) {
                LOGGER.error("Citizen {} navigation failed and was stopped", current.name(), e);
                iterator.remove();
                boolean autoError = autonomous.remove(id);
                boolean wasApproaching = approaching.remove(id);
                cancelPassage(navigator, id, "navigation failure");
                Citizen failureSnapshot = current;
                try {
                    Citizen idle = index.get(id);
                    if (idle == null) {
                        throw new IllegalStateException("Citizen pose is missing");
                    }
                    failureSnapshot = idle;
                    replication.motion(idle, 0f, now);
                } catch (RuntimeException motionError) {
                    LOGGER.error("Failed to send idle motion for citizen {}", current.name(),
                            motionError);
                }
                if (autoError) {
                    outcomes.add(new AutoOutcome(id, false));
                } else if (wasApproaching) {
                    queueEvent(CitizensEvents.PATH_FAILED, failureSnapshot);
                }
                flushAfterTick = true;
            }
        }
        if (flushAfterTick) {
            flushRequested = true;
        }
        for (AutoOutcome outcome : outcomes) {
            if (closed) {
                break;
            }
            if (autonomy != null) {
                autonomy.finished(outcome.id(), outcome.arrived(), now);
            }
        }
    }

    private void stopIneligibleAutonomous(long now) {
        if (autonomy == null || autonomous.isEmpty()) {
            return;
        }
        for (UUID id : new ArrayList<>(autonomous)) {
            if (closed) {
                return;
            }
            if (!autonomous.contains(id)) {
                continue;
            }
            Citizen citizen = index.get(id);
            if (citizen == null) {
                autonomous.remove(id);
                continue;
            }
            Navigator navigator = navigations.get(id);
            if (navigator == null) {
                autonomous.remove(id);
                continue;
            }
            if (navigator.climbing() != null) {
                continue;
            }
            if (!replication.active(id) || !autonomy.eligible(citizen)) {
                stopAutonomous(id, "automation ineligible", now, true);
            }
        }
    }

    private void stopDialoguingAutonomous(long now, Set<UUID> talkingIds) {
        if (talkingIds.isEmpty() || autonomous.isEmpty()) {
            return;
        }
        for (UUID id : new ArrayList<>(autonomous)) {
            if (closed) {
                return;
            }
            if (autonomous.contains(id) && talkingIds.contains(id)) {
                stopAutonomous(id, "dialogue", now, true);
            }
        }
    }

    private void stopAutonomous(UUID id, String reason, long now, boolean deactivate) {
        if (!autonomous.contains(id)) {
            return;
        }
        Navigator navigator = navigations.get(id);
        if (navigator != null && navigator.climbing() != null) {
            return;
        }
        autonomous.remove(id);
        approaching.remove(id);
        if (navigator != null) {
            navigations.remove(id, navigator);
            cancelPassage(navigator, id, reason);
        }
        Citizen citizen = index.get(id);
        if (citizen != null && replication.active(id)) {
            try {
                replication.motion(citizen, 0f, now);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to stop autonomous motion for citizen {}", citizen.name(), e);
            }
        }
        if (deactivate && autonomy != null) {
            autonomy.deactivate(id, now);
        }
        requestFlush(now);
    }

    private void runAutomation(Autonomy.Plan plan, Set<UUID> talkingIds, long now) {
        if (autonomy == null) {
            return;
        }
        if (autonomy.populationEnabled()) {
            expirePopulation(now);
            proposePopulation(now);
        }
        if (plan.candidates().isEmpty() || autonomy.maxPaths() <= 0) {
            return;
        }
        int minute = -1;
        for (UUID id : plan.candidates()) {
            if (closed) {
                return;
            }
            if (id == null || talkingIds.contains(id)) {
                continue;
            }
            if (autonomous.size() >= autonomy.maxPaths()) {
                break;
            }
            if (autonomy.paused(id, now) || autonomy.backedOff(id, now)) {
                continue;
            }
            if (!replication.active(id) || autonomous.contains(id) || navigations.containsKey(id)) {
                continue;
            }
            Citizen citizen = index.get(id);
            if (citizen == null) {
                continue;
            }
            boolean temporary = autonomy.temporary(id);
            if (temporary) {
                if (!autonomy.populationEnabled()) {
                    continue;
                }
            } else if (!autonomy.routinesEnabled()) {
                continue;
            }
            if (!autonomy.eligible(citizen)) {
                continue;
            }
            Routines.Target target;
            if (temporary) {
                target = autonomy.populationTarget(citizen, now);
            } else {
                if (minute < 0) {
                    minute = Autonomy.minuteOfDay(GameTime.getInstance().getTimeOfDay());
                }
                target = autonomy.routineTarget(citizen, minute, now);
            }
            if (target == null) {
                continue;
            }
            if (talkingIds.contains(id) || autonomy.paused(id, now)
                    || autonomy.backedOff(id, now) || !replication.active(id)
                    || navigations.containsKey(id)) {
                autonomy.finished(id, false, now);
                continue;
            }
            Citizen latest = index.get(id);
            if (latest == null) {
                continue;
            }
            if (autonomy.temporary(id) != temporary || !autonomy.eligible(latest)) {
                autonomy.finished(id, false, now);
                continue;
            }
            if (autonomous.size() >= autonomy.maxPaths()) {
                autonomy.finished(id, false, now);
                continue;
            }
            if (!Autonomy.loadedAt(target.x(), target.y(), latest.z())) {
                autonomy.finished(id, false, now);
                continue;
            }
            if (!startAutonomous(latest, target)) {
                autonomy.finished(id, false, now);
            }
        }
    }

    private boolean startAutonomous(Citizen citizen, Routines.Target target) {
        Navigator navigator;
        try {
            navigator = Navigator.come(citizen, target.x(), target.y());
        } catch (RuntimeException e) {
            LOGGER.error("Failed to start autonomous navigation for citizen {}", citizen.name(), e);
            return false;
        }
        if (navigator == null) {
            return false;
        }
        UUID id = citizen.id();
        cancelPassage(navigations.get(id), id, "replacement");
        navigations.put(id, navigator);
        approaching.remove(id);
        autonomous.add(id);
        return true;
    }

    private void expirePopulation(long now) {
        List<UUID> expired = autonomy.expired(now, index);
        if (expired.isEmpty()) {
            return;
        }
        for (UUID id : expired) {
            if (closed) {
                return;
            }
            if (id == null) {
                continue;
            }
            Citizen citizen = index.get(id);
            if (citizen == null) {
                if (autonomy != null) {
                    autonomy.forget(id);
                }
                continue;
            }
            if (!autonomy.temporary(id)) {
                continue;
            }
            removeCitizen(citizen);
        }
    }

    private void proposePopulation(long now) {
        List<Citizen> group = autonomy.propose(now, index);
        if (group.isEmpty() || !validTemporaryGroup(group)) {
            return;
        }
        List<Citizen> inserted = new ArrayList<>(group.size());
        try {
            for (Citizen citizen : group) {
                if (index.get(citizen.id()) != null || index.named(citizen.name()) != null) {
                    rollbackTemporary(inserted);
                    return;
                }
                index.put(citizen);
                inserted.add(citizen);
            }
            autonomy.accepted(group, now);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to insert a proposed temporary population group", e);
            rollbackTemporary(inserted);
            return;
        }
        refreshPending = true;
    }

    private void rollbackTemporary(List<Citizen> inserted) {
        for (Citizen citizen : new ArrayList<>(inserted)) {
            index.remove(citizen.id());
            if (autonomy != null) {
                autonomy.forget(citizen.id());
            }
        }
    }

    private boolean validTemporaryGroup(List<Citizen> group) {
        if (group.size() > 4) {
            return false;
        }
        Set<UUID> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (Citizen citizen : group) {
            if (citizen == null || citizen.id() == null || citizen.name() == null
                    || !Citizen.validName(citizen.name()) || citizen.mortal()) {
                return false;
            }
            UUID id = citizen.id();
            String name = normalizeName(citizen.name());
            if (!ids.add(id) || !names.add(name)) {
                return false;
            }
            if (index.get(id) != null || index.named(citizen.name()) != null
                    || isPendingCitizen(citizen) || autonomy.temporary(id)) {
                return false;
            }
            try {
                Replication.validate(citizen);
            } catch (RuntimeException e) {
                LOGGER.debug("Rejected temporary citizen {} ({}) with invalid items",
                        citizen.name(), id, e);
                return false;
            }
            if (!autonomy.hidden(citizen)) {
                return false;
            }
        }
        return true;
    }

    private Navigator beginCome(Citizen citizen, int targetX, int targetY) {
        try {
            Navigator navigator = Navigator.come(citizen, targetX, targetY);
            if (navigator == null) {
                return null;
            }
            UUID id = citizen.id();
            boolean wasAuto = autonomous.remove(id);
            cancelPassage(navigations.get(id), id, "replacement");
            navigations.put(id, navigator);
            approaching.add(id);
            if (wasAuto && autonomy != null) {
                autonomy.deactivate(id, nowMillis());
            }
            return navigator;
        } catch (RuntimeException e) {
            LOGGER.error("Failed to start navigation for citizen {}", citizen.name(), e);
            return null;
        }
    }

    private boolean isPendingCitizen(Citizen candidate) {
        UUID id = candidate.id();
        if (pendingDeletes.contains(id) || pendingCorpses.containsKey(id)) {
            return true;
        }
        String name = normalizeName(candidate.name());
        if (pendingDeleteNames.containsValue(name)) {
            return true;
        }
        for (Citizen corpse : readyCorpses) {
            if (corpse.id().equals(id) || normalizeName(corpse.name()).equals(name)) {
                return true;
            }
        }
        return false;
    }

    private void queueEvent(String eventName, Citizen citizen) {
        eventQueue.addLast(new CitizenEvent(eventName, citizen));
    }

    private void drainEvents() {
        if (drainingEvents || eventQueue.isEmpty()) {
            return;
        }
        drainingEvents = true;
        try {
            int published = 0;
            while (!eventQueue.isEmpty() && published < MAX_EVENTS_PER_DRAIN) {
                CitizenEvent event = eventQueue.removeFirst();
                try {
                    EventManager.publish(event.name(), event.citizen());
                } catch (RuntimeException e) {
                    LOGGER.error("Failed to publish {} event for citizen {} ({})",
                            event.name(), event.citizen().name(), event.citizen().id(), e);
                }
                published++;
            }
            if (!eventQueue.isEmpty()) {
                LOGGER.warn("Deferred {} citizen event(s) after reaching the publish limit",
                        eventQueue.size());
            }
        } finally {
            drainingEvents = false;
        }
    }

    private static String normalizeName(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private void markDirty(Citizen citizen) {
        if (isTemporary(citizen.id())) {
            return;
        }
        dirty.put(citizen.id(), citizen);
    }

    private boolean isTemporary(UUID id) {
        return autonomy != null && autonomy.temporary(id);
    }

    private boolean isClimbing(UUID id) {
        Navigator navigator = navigations.get(id);
        return navigator != null && navigator.climbing() != null;
    }

    private static boolean isRangedWeapon(IsoPlayer player) {
        if (player.getPrimaryHandItem() instanceof HandWeapon weapon && weapon.isRanged()) {
            return true;
        }
        return player.getSecondaryHandItem() instanceof HandWeapon secondary && secondary.isRanged();
    }

    private void expireCombatMemories(long now) {
        if (combatMemories.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, CombatMemory>> iterator = combatMemories.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, CombatMemory> entry = iterator.next();
            UUID id = entry.getKey();
            if (entry.getValue().expired(now) || index.get(id) == null
                    || !replication.active(id)) {
                iterator.remove();
            }
        }
    }

    private void pruneAttackCooldowns(long now) {
        if (attackCooldowns.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, Map<AttackerKey, Long>>> targets =
                attackCooldowns.entrySet().iterator();
        while (targets.hasNext()) {
            Map.Entry<UUID, Map<AttackerKey, Long>> target = targets.next();
            Iterator<Map.Entry<AttackerKey, Long>> attackers =
                    target.getValue().entrySet().iterator();
            while (attackers.hasNext()) {
                Map.Entry<AttackerKey, Long> attacker = attackers.next();
                if (now - attacker.getValue() >= ATTACKER_COOLDOWN_MILLIS) {
                    attackers.remove();
                }
            }
            if (target.getValue().isEmpty()) {
                targets.remove();
            }
        }
    }

    private int deliverReadyCorpses() {
        int delivered = 0;
        int pending = readyCorpses.size();
        for (int i = 0; i < pending; i++) {
            Citizen corpse = readyCorpses.removeFirst();
            if (replication.falling(corpse.id())) {
                readyCorpses.addLast(corpse);
                continue;
            }
            try {
                corpseSink.accept(corpse);
                delivered++;
                LOGGER.debug("Published corpse for citizen {} ({}) at {}",
                        corpse.name(), corpse.id(), formatLocation(corpse));
            } catch (RuntimeException e) {
                LOGGER.error("Failed to spawn corpse for citizen {}", corpse.name(), e);
            }
        }
        return delivered;
    }

    private void cancelPassage(Navigator navigator, UUID id, String reason) {
        if (navigator == null) {
            return;
        }
        try {
            navigator.cancelPassage();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to cancel navigation passage for citizen {} ({})", id, reason, e);
        }
    }

    synchronized void setCorpseSink(Consumer<Citizen> sink) {
        corpseSink = Objects.requireNonNull(sink, "sink");
    }

    synchronized int pollCorpses(long nowMillis) {
        pollInFlight(nowMillis);
        attemptFlush(nowMillis);
        replication.finishDeaths(nowMillis);
        return deliverReadyCorpses();
    }

    private boolean isSpawnTileFree(Citizen candidate) {
        int floorX = (int) Math.floor(candidate.x());
        int floorY = (int) Math.floor(candidate.y());
        for (Citizen existing : index.nearby(candidate.x(), candidate.y(), 1)) {
            if (existing.z() == candidate.z()
                    && (int) Math.floor(existing.x()) == floorX
                    && (int) Math.floor(existing.y()) == floorY) {
                return false;
            }
        }
        return true;
    }

    private boolean hasPendingChanges() {
        return !dirty.isEmpty() || !pendingDeletes.isEmpty();
    }

    private void requestFlush(long now) {
        flushRequested = true;
        pollInFlight(now);
        attemptFlush(now);
    }

    private void pollInFlight(long now) {
        if (inFlight == null || !inFlight.future().isDone()) {
            return;
        }
        PendingBatch batch = inFlight;
        inFlight = null;
        try {
            batch.future().join();
        } catch (RuntimeException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            LOGGER.error("Failed to persist citizen changes", cause);
            flushRequested = true;
            retryAtMillis = now + SAVE_INTERVAL_MILLIS;
            return;
        }
        for (Map.Entry<UUID, Citizen> entry : batch.upserts().entrySet()) {
            dirty.remove(entry.getKey(), entry.getValue());
        }
        for (UUID id : batch.deletes()) {
            pendingDeletes.remove(id);
            pendingDeleteNames.remove(id);
            Citizen corpse = pendingCorpses.remove(id);
            if (corpse != null) {
                readyCorpses.addLast(corpse);
            }
        }
    }

    private void attemptFlush(long now) {
        if (!flushRequested) {
            return;
        }
        if (!hasPendingChanges()) {
            flushRequested = false;
            return;
        }
        if (inFlight != null) {
            return;
        }
        if (now < retryAtMillis) {
            return;
        }
        Map<UUID, Citizen> upserts = new LinkedHashMap<>(dirty);
        Set<UUID> deletes = new LinkedHashSet<>(pendingDeletes);
        flushRequested = false;
        enqueue(upserts, deletes, false, now);
    }

    private void enqueue(Map<UUID, Citizen> upserts, Set<UUID> deletes, boolean closing, long now) {
        CompletableFuture<Void> future;
        try {
            future = store.apply(upserts.values(), deletes);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to queue citizen persistence", e);
            if (!closing) {
                flushRequested = true;
                retryAtMillis = now + SAVE_INTERVAL_MILLIS;
            }
            return;
        }
        if (closing) {
            future.whenComplete((ignored, error) -> {
                if (error != null) {
                    Throwable cause = error.getCause() != null ? error.getCause() : error;
                    LOGGER.error("Failed to persist citizen changes on close", cause);
                }
            });
            return;
        }
        inFlight = new PendingBatch(future, Map.copyOf(upserts), Set.copyOf(deletes));
        retryAtMillis = Long.MIN_VALUE;
    }

    private record PendingBatch(CompletableFuture<Void> future,
                                Map<UUID, Citizen> upserts,
                                Set<UUID> deletes) {
    }

    private record AttackerKey(CombatMemory.Source source, short onlineId) {
    }

    private record CitizenEvent(String name, Citizen citizen) {
    }

    private record AutoOutcome(UUID id, boolean arrived) {
    }

    private static long nowMillis() {
        return System.nanoTime() / 1_000_000L;
    }

    private static String formatLocation(Citizen citizen) {
        return String.format(Locale.ROOT, "(%.2f, %.2f, %d)",
                citizen.x(), citizen.y(), citizen.z());
    }
}
