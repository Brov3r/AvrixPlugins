package io.github.brov3r.citizens.npc;

import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.utils.WorldEnvironmentUtils;
import io.github.brov3r.citizens.api.ActivityResult;
import io.github.brov3r.citizens.api.ActivityTarget;
import io.github.brov3r.citizens.api.CitizenActivity;
import io.github.brov3r.citizens.api.CitizensEvents;
import io.github.brov3r.citizens.api.RoutineRegistry;
import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.movement.Navigator;
import io.github.brov3r.citizens.network.CitizenCorpse;
import io.github.brov3r.citizens.network.Replication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.raknet.UdpConnection;
import zombie.inventory.types.HandWeapon;
import zombie.network.GameServer;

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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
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
    private static final int DEFAULT_ZOMBIE_DAMAGE = 20;
    private static final int DEFAULT_PLAYER_DAMAGE = 25;
    private static final long MIN_ACTIVITY_DURATION_MILLIS = 250L;
    private static final long MAX_ACTIVITY_DURATION_MILLIS = 600_000L;
    private static final int MIN_SURVIVAL_DAMAGE = 1;
    private static final int MAX_SURVIVAL_DAMAGE = 100;
    private static final int PAGE_SIZE = 8;
    private static final double MAX_COMMAND_DISTANCE = 40.0;
    private static final float MAX_TICK_SECONDS = 0.1f;
    private static final int MAX_EVENTS_PER_DRAIN = 64;

    private final CitizenStore store;
    private final CitizenIndex index;
    private final Replication replication;
    private final RoutineRegistry registry;
    private final Predicate<UUID> talking;
    private final BiPredicate<IsoPlayer, Citizen> greeter;
    private final Autonomy autonomy;
    private final Personalities personalities;
    private final PersonalityBehavior behavior;
    private final CitizenMemory memory;
    private final SurvivorRelations relations;
    private final Followers followers;
    private final Activities activities;
    private final Environment environment;
    private final SurvivalRules globalRules;
    private final boolean combatEnabled;
    private final CombatActions combatActions;
    private final SurvivorArms arms;
    private final Recovery recovery;
    private final LeaderDefense leaderDefense;
    private final int zombieDamage;
    private final int playerDamage;
    private final ZombieEncounters zombieEncounters = new ZombieEncounters();
    private final Map<UUID, Navigator> navigations = new HashMap<>();
    private final Set<UUID> approaching = new HashSet<>();
    private final Set<UUID> autonomous;
    private final Set<UUID> fleeing;
    private final Set<UUID> recoveryRoutes;
    private final Map<UUID, Citizen> dirty = new LinkedHashMap<>();
    private final Set<UUID> pendingDeletes = new LinkedHashSet<>();
    private final Map<UUID, String> pendingDeleteNames = new HashMap<>();
    private final Map<UUID, CombatMemory> combatMemories = new HashMap<>();
    private final Map<UUID, Long> pendingShoves = new HashMap<>();
    private final Map<UUID, Long> runningSounds = new HashMap<>();
    private final Map<UUID, CitizenActivity> simulatedActivities = new HashMap<>();
    private final Map<UUID, Watch> watches = new HashMap<>();
    private final Map<UUID, Routines.Target> interceptions = new HashMap<>();
    private final Map<UUID, Map<AttackerKey, Long>> attackCooldowns = new HashMap<>();
    private final Map<UUID, Citizen> pendingCorpses = new LinkedHashMap<>();
    private final Deque<Citizen> readyCorpses = new ArrayDeque<>();
    private final Deque<CitizenEvent> eventQueue = new ArrayDeque<>();
    private Consumer<Citizen> corpseSink;

    private boolean closed;
    private boolean drainingEvents;
    private boolean activityInProgress;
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
        this(store, loaded, null, null, id -> false, null);
    }

    /**
     * Creates a service for the given store with autonomy, population and dialogue integration.
     *
     * @param store    persistence store that owns the citizen scope, not closed by this service
     * @param loaded   citizens already loaded from the store, inserted into the index once
     * @param root     configuration root containing autonomy and population settings, may be null
     * @param registry shared routine registry, may be null when autonomy is not configured
     * @param talking  dialogue state probe invoked outside the service monitor, may be null
     * @throws NullPointerException if {@code store} or {@code loaded} is null
     */
    public CitizenService(CitizenStore store, List<Citizen> loaded, ConfigurationNode root,
                          RoutineRegistry registry, Predicate<UUID> talking) {
        this(store, loaded, root, registry, talking, null);
    }

    /**
     * Creates a service with autonomy, population, dialogue and greeting integration.
     *
     * @param store    persistence store that owns the citizen scope, not closed by this service
     * @param loaded   citizens already loaded from the store, inserted into the index once
     * @param root     configuration root containing autonomy, population and personality settings,
     *                 may be null
     * @param registry shared routine registry, may be null when autonomy is not configured
     * @param talking  dialogue state probe invoked outside the service monitor, may be null
     * @param greeter  greeting callback invoked outside the service monitor, may be null
     * @throws NullPointerException if {@code store} or {@code loaded} is null
     */
    public CitizenService(CitizenStore store, List<Citizen> loaded, ConfigurationNode root,
                          RoutineRegistry registry, Predicate<UUID> talking,
                          BiPredicate<IsoPlayer, Citizen> greeter) {
        this.store = Objects.requireNonNull(store, "store");
        Objects.requireNonNull(loaded, "loaded");
        this.registry = registry;
        this.talking = talking == null ? id -> false : talking;
        this.greeter = greeter;
        this.index = new CitizenIndex();
        for (Citizen citizen : loaded) {
            index.put(citizen);
        }
        this.autonomy = Autonomy.create(root, registry);
        this.personalities = new Personalities(root, autonomy != null);
        this.behavior = autonomy == null ? null : new PersonalityBehavior();
        this.memory = new CitizenMemory(store, root);
        this.relations = new SurvivorRelations(memory);
        this.followers = new Followers(root);
        this.activities = new Activities(root);
        CombatGear gear = CombatGear.load(root);
        this.corpseSink = citizen -> CitizenCorpse.spawn(citizen, gear.deathConditionPercent());
        this.environment = new Environment(root);
        this.zombieDamage = readDamage(root, "zombieDamage", DEFAULT_ZOMBIE_DAMAGE);
        this.playerDamage = readDamage(root, "playerDamage", DEFAULT_PLAYER_DAMAGE);
        this.autonomous = autonomy == null ? null : new LinkedHashSet<>();
        this.fleeing = autonomy == null ? null : new HashSet<>();
        Predicate<Citizen> showAllowed = autonomy != null && autonomy.populationEnabled()
                ? autonomy::firstShowAllowed
                : citizen -> true;
        this.replication = new Replication(index, showAllowed, root);
        this.arms = new SurvivorArms(replication, index, gear.spareMagazines());
        this.globalRules = personalities.rules();
        SurvivalRules.Combat globalCombat = globalRules == null ? null : globalRules.combat();
        SurvivalRules.Healing globalHealing = globalRules == null ? null : globalRules.healing();
        this.combatEnabled = globalCombat != null && globalCombat.enabled();
        boolean healingEnabled = globalHealing != null && globalHealing.enabled();
        long now = nowMillis();
        this.lastRefreshMillis = now;
        this.lastTickMillis = now;
        this.lastSaveMillis = now;
        if (autonomy != null && registry != null) {
            activities.register(registry, this);
        }
        this.leaderDefense = autonomy != null && this.combatEnabled
                && globalCombat.allowPlayers() && globalCombat.protectLeader()
                && followers.enabled()
                ? new LeaderDefense(followers)
                : null;
        this.recovery = autonomy != null && healingEnabled ? new Recovery(replication) : null;
        this.recoveryRoutes = this.recovery == null ? null : new HashSet<>();
        this.combatActions = this.combatEnabled || this.recovery != null
                ? new CombatActions(replication, index, followers, leaderDefense, this::hitCitizen, arms)
                : null;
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
        List<GreetRequest> greets = null;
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
                arms.refresh(now);
                watches.keySet().removeIf(id -> !replication.active(id));
                simulatedActivities.keySet().removeIf(id -> !replication.performing(id));
                if (autonomy != null) {
                    autonomy.deactivateInactive(replication::active, now);
                    if (combatActions != null) {
                        try {
                            combatActions.prune(replication::active);
                        } catch (RuntimeException e) {
                            LOGGER.warn("Failed to prune combat action state", e);
                        }
                    }
                    if (recovery != null) {
                        try {
                            recovery.prune(replication::active);
                        } catch (RuntimeException e) {
                            LOGGER.warn("Failed to prune recovery state", e);
                        }
                    }
                }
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
            replication.tickActivities(now);
            tickShoves(now);
            if (!followers.empty()) {
                tickFollowers(now);
            }
            tickNavigations(now, seconds);
            if (autonomy == null) {
                finishTick(now);
                return;
            }
            autonomy.sampleSounds(now);
            if (autonomous != null && !autonomous.isEmpty()) {
                stopIneligibleAutonomous(now);
            }
            LinkedHashSet<UUID> checks = null;
            if (autonomous != null && !autonomous.isEmpty()) {
                checks = new LinkedHashSet<>(autonomous);
            }
            if (autonomy.enabled() && autonomy.due(now)) {
                plan = autonomy.planCycle(replication::activeIds, replication::active, now,
                        autonomousCount(), true);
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
            if (autonomous != null && !autonomous.isEmpty()) {
                stopDialoguingAutonomous(now, talkingIds);
            }
            if (plan != null && autonomy.claim(plan)) {
                greets = new ArrayList<>();
                runAutomation(plan, talkingIds, now, greets);
            }
            finishTick(now);
        }
        if (greets != null && !greets.isEmpty()) {
            deliverGreets(greets, now);
        }
    }

    private void finishTick(long now) {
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
        Personalities.Profile profile = profile(citizen);
        SurvivalRules rules = effectiveRules(profile);
        SurvivalRules.Combat combatRules = rules == null ? null : rules.combat();
        SurvivalRules.Healing healingRules = rules == null ? null : rules.healing();
        String personality = profile == null ? "none" : profile.id();
        String healingState;
        if (recovery == null || healingRules == null || !healingRules.enabled()
                || !citizen.mortal() || !automaticEligible(citizen.id())) {
            healingState = "disabled";
        } else if (recovery.treating(citizen.id())) {
            healingState = "bandaging";
        } else if (isRecoveryRoute(citizen.id())) {
            healingState = "moving_to_shelter";
        } else if (citizen.health() <= healingRules.threshold()) {
            healingState = "wounded";
        } else {
            healingState = "idle";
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
                CombatMemory.Reaction current = combatRules == null
                        ? memory.reaction(citizen, now)
                        : memory.reaction(citizen, now, combatRules.retreatHealth());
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
                        + "navigation=%s, reaction=%s, source=%s, targetId=%s, "
                        + "personality=%s, healing=%s, fleeing=%s, temporary=%s",
                citizen.name(), citizen.id(), citizen.female() ? "female" : "male",
                citizen.gait(), citizen.zombieVisible(), citizen.mortal(), citizen.health(),
                citizen.loot(), citizen.clothing(), citizen.hand(), formatLocation(citizen),
                citizen.angle(), status, activity, reaction, source, target, personality,
                healingState, isFleeing(citizen.id()), isTemporary(citizen.id()));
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
     * Orders an active citizen to approach a target tile without opening doors or climbing.
     *
     * @param id unique identifier of the citizen, may be null
     * @param x  x coordinate of the target tile on the citizen's level
     * @param y  y coordinate of the target tile on the citizen's level
     * @return true when the approach navigation was started, false when the service is closed,
     *         id is null, the citizen is missing or inactive, the citizen is climbing, or
     *         navigation could not be started
     */
    public synchronized boolean approach(UUID id, int x, int y) {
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
        return beginNavigation(citizen, x, y, true) != null;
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
        return faceCitizen(citizen, angle).message();
    }

    /**
     * Changes a citizen facing gradually when active or updates the saved angle when dormant.
     *
     * @param id    unique identifier of the citizen, may be null
     * @param angle target facing direction in radians, must be finite
     * @return true when the facing change was accepted, false when the service is closed, id is
     *         null, the citizen is missing, the angle is not finite, or the citizen is climbing
     */
    public synchronized boolean faceById(UUID id, float angle) {
        if (closed || id == null) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (citizen == null) {
            return false;
        }
        return faceCitizen(citizen, angle).success();
    }

    private CommandOutcome faceCitizen(Citizen citizen, float angle) {
        if (!Float.isFinite(angle)) {
            return new CommandOutcome("Angle must be finite.", false);
        }
        UUID id = citizen.id();
        if (isClimbing(id)) {
            return new CommandOutcome("Citizen " + citizen.name()
                    + " is climbing and cannot change facing until the climb finishes.", false);
        }
        cancelRecovery(id);
        if (replication.active(id)) {
            try {
                Navigator navigator = Navigator.face(angle);
                if (navigator == null) {
                    return new CommandOutcome("Failed to start facing change for citizen "
                            + citizen.name() + ".", false);
                }
                boolean wasAuto = untrack(id);
                followers.remove(id);
                stopActivityInternal(id);
                cancelPassage(navigations.get(id), id, "replacement");
                navigations.put(id, navigator);
                approaching.remove(id);
                if (wasAuto && autonomy != null) {
                    autonomy.deactivate(id, nowMillis());
                }
            } catch (RuntimeException e) {
                LOGGER.error("Failed to start facing change for citizen {}", citizen.name(), e);
                return new CommandOutcome("Failed to start facing change for citizen "
                        + citizen.name() + ".", false);
            }
            return new CommandOutcome("Citizen " + citizen.name() + " is turning to angle "
                    + angle + ".", true);
        }
        Citizen updated = citizen.at(citizen.x(), citizen.y(), citizen.z(), angle);
        if (!updated.equals(citizen)) {
            index.put(updated);
            markDirty(updated);
        }
        followers.remove(id);
        return new CommandOutcome("Citizen " + citizen.name() + " facing set to " + angle + ".",
                true);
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
        return setGaitCitizen(citizen, gait).message();
    }

    /**
     * Changes the gait of a citizen by identifier.
     *
     * @param id   unique identifier of the citizen, may be null
     * @param gait new gait to apply, may be null
     * @return true when the gait was applied, false when the service is closed, an argument is
     *         null, the citizen is missing, the citizen is climbing, or motion refresh failed
     */
    public synchronized boolean setGait(UUID id, Gait gait) {
        if (closed || id == null) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (citizen == null) {
            return false;
        }
        return setGaitCitizen(citizen, gait).success();
    }

    private CommandOutcome setGaitCitizen(Citizen citizen, Gait gait) {
        if (gait == null) {
            return new CommandOutcome("Gait is required.", false);
        }
        if (isClimbing(citizen.id())) {
            return new CommandOutcome("Citizen " + citizen.name()
                    + " is climbing and cannot change gait until the climb finishes.", false);
        }
        cancelRecovery(citizen.id());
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
            return new CommandOutcome("Citizen " + updated.name()
                    + " gait updated, but motion refresh failed.", false);
        } finally {
            requestFlush(now);
        }
        return new CommandOutcome("Citizen " + updated.name() + " gait set to " + gait + ".",
                true);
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
        return setZombieVisibleCitizen(citizen, enabled).message();
    }

    /**
     * Changes whether zombies are attracted to a citizen by identifier.
     *
     * @param id      unique identifier of the citizen, may be null
     * @param visible whether zombies are attracted to the citizen
     * @return true when zombie visibility was updated, false when the service is closed, id is
     *         null, the citizen is missing, or motion refresh failed
     */
    public synchronized boolean setZombieVisible(UUID id, boolean visible) {
        if (closed || id == null) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (citizen == null) {
            return false;
        }
        return setZombieVisibleCitizen(citizen, visible).success();
    }

    private CommandOutcome setZombieVisibleCitizen(Citizen citizen, boolean enabled) {
        cancelRecovery(citizen.id());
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
            return new CommandOutcome("Citizen " + updated.name()
                    + " zombie visibility updated, but motion refresh failed.", false);
        } finally {
            requestFlush(now);
        }
        return new CommandOutcome("Citizen " + updated.name() + " zombie visibility "
                + (enabled ? "enabled" : "disabled") + ".", true);
    }

    /**
     * Changes whether a citizen can take lethal damage.
     * <p>
     * Temporary populations may be made mortal only when temporary mortality is enabled by
     * autonomy configuration; otherwise the request is rejected.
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
        return setMortalCitizen(citizen, enabled).message();
    }

    /**
     * Changes whether a citizen can take lethal damage by identifier.
     * <p>
     * Temporary populations may be made mortal only when temporary mortality is enabled by
     * autonomy configuration; otherwise the request is rejected.
     *
     * @param id     unique identifier of the citizen, may be null
     * @param mortal whether the citizen can die
     * @return true when mortality was updated, false when the service is closed, id is null,
     *         the citizen is missing, or the citizen is temporary and temporary mortality is not
     *         enabled
     */
    public synchronized boolean setMortal(UUID id, boolean mortal) {
        if (closed || id == null) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (citizen == null) {
            return false;
        }
        return setMortalCitizen(citizen, mortal).success();
    }

    private CommandOutcome setMortalCitizen(Citizen citizen, boolean enabled) {
        if (enabled && isTemporary(citizen.id()) && !temporaryMortalityAllowed()) {
            return new CommandOutcome("Temporary citizen " + citizen.name()
                    + " cannot be made mortal.", false);
        }
        cancelRecovery(citizen.id());
        Citizen updated = citizen.withMortal(enabled);
        index.put(updated);
        if (!enabled) {
            combatMemories.remove(updated.id());
        }
        markDirty(updated);
        requestFlush(nowMillis());
        return new CommandOutcome("Citizen " + updated.name() + " mortality "
                + (enabled ? "enabled" : "disabled") + ".", true);
    }

    /**
     * Replaces the appearance seed, clothing and held item of an idle citizen.
     * <p>
     * Climbing and active navigation reject the change. Non-empty outfits and held items are
     * validated before committing, permanent citizens are marked for persistence, and the
     * replicated projection is rebuilt on the next refresh.
     *
     * @param id       unique identifier of the citizen, may be null
     * @param seed     nonnegative appearance seed
     * @param clothing clothing identifiers, may be null
     * @param hand     held item identifier or an empty string, may be null
     * @return true when the appearance was updated, false when the service is closed, an argument
     *         is null or invalid, the citizen is missing, climbing, or navigating
     */
    public synchronized boolean setAppearance(UUID id, int seed, List<String> clothing,
                                              String hand) {
        if (closed || id == null || clothing == null || hand == null) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (citizen == null) {
            return false;
        }
        if (isClimbing(id) || navigations.containsKey(id) || approaching.contains(id)
                || isAutonomous(id) || isFleeing(id)) {
            return false;
        }
        Citizen updated;
        try {
            updated = citizen.withAppearance(seed, clothing, hand);
        } catch (RuntimeException e) {
            LOGGER.debug("Rejected appearance change for citizen {} ({})",
                    citizen.name(), id, e);
            return false;
        }
        if (!updated.clothing().isEmpty() || !updated.hand().isEmpty()) {
            try {
                Replication.validate(updated);
            } catch (RuntimeException e) {
                LOGGER.debug("Rejected citizen outfit for {} ({})", citizen.name(), id, e);
                return false;
            }
        }
        cancelRecovery(id);
        index.put(updated);
        if (!isTemporary(id)) {
            markDirty(updated);
            requestFlush(nowMillis());
        }
        try {
            replication.remove(id, nowMillis());
        } catch (RuntimeException e) {
            LOGGER.error("Failed to rebuild projection for citizen {}", citizen.name(), e);
        }
        refreshPending = true;
        return true;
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
        ZombieAttackSync.send(replication, zombie, target, now);
        damage(id, CombatMemory.Source.ZOMBIE, zombie.getOnlineID(),
                zombie.getX(), zombie.getY(), (int) Math.floor(zombie.getZ()), now,
                isRangedWeapon(target), zombie);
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
                isRangedWeapon(target), attacker);
    }

    @SubscribeEvent("OnZombieDead")
    private synchronized void onZombieDead(IsoZombie zombie) {
        if (closed || autonomy == null || zombie == null || !(zombie.getAttackedBy() instanceof IsoPlayer player)
                || GameServer.IDToPlayerMap.get(player.getOnlineID()) != player) {
            return;
        }
        long now = nowMillis();
        for (Citizen npc : index.nearby(zombie.getX(), zombie.getY(), 8)) {
            if (npc.z() != (int) Math.floor(zombie.getZ()) || !autonomy.usesSurvival(npc)) {
                continue;
            }
            IsoPlayer actor = replication.player(npc.id());
            CombatMemory threat = combatMemories.get(npc.id());
            boolean attacked = threat != null && !threat.expired(now)
                    && threat.source() == CombatMemory.Source.ZOMBIE && threat.targetId() == zombie.getOnlineID();
            if (actor != null && (zombie.getTarget() == actor || attacked)) {
                relations.remember(npc.id(), player.getUsername(), false, isTemporary(npc.id()));
            }
        }
    }

    /**
     * Orders an active idle citizen to perform one manual attack against a zombie.
     *
     * @param id     unique identifier of the citizen, may be null
     * @param target zombie to attack, may be null
     * @return true when the strike was accepted, false when the service is closed, combat is
     *         disabled, arguments are null, the citizen is missing, inactive, moving, climbing,
     *         performing a visual, out of range, lacks line of sight, or is cooling down
     */
    public synchronized boolean attackZombie(UUID id, IsoZombie target) {
        return manualAttack(id, target);
    }

    /**
     * Orders an active idle citizen to perform one manual attack against a player.
     *
     * @param id        unique identifier of the citizen, may be null
     * @param aggressor player to attack, may be null
     * @return true when the strike was accepted, false when the service is closed, combat is
     *         disabled, arguments are null, the citizen is missing, inactive, moving, climbing,
     *         performing a visual, out of range, lacks line of sight, or is cooling down
     */
    public synchronized boolean attackPlayer(UUID id, IsoPlayer aggressor) {
        return manualAttack(id, aggressor);
    }

    /**
     * Orders an active idle citizen to perform one manual attack against another citizen.
     *
     * @param id       unique identifier of the attacking citizen, may be null
     * @param targetId identifier of the targeted citizen, may be null
     * @return true when the strike was accepted, false when the service is closed, combat is
     *         disabled, arguments are null, either citizen is missing, the attacker is inactive,
     *         moving, climbing, performing a visual, out of range, lacks line of sight, or is
     *         cooling down
     */
    public synchronized boolean attackCitizen(UUID id, UUID targetId) {
        if (closed || id == null || targetId == null || id.equals(targetId)
                || !combatEnabled || combatActions == null
                || (autonomy != null && autonomy.members(id).contains(targetId))) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (!canManualAttack(citizen)) {
            return false;
        }
        SurvivalRules.Combat rules = combatRules(citizen);
        if (rules == null || !rules.enabled() || index.get(targetId) == null) {
            return false;
        }
        cancelRecovery(id);
        long now = nowMillis();
        boolean struck;
        try {
            struck = combatActions.attackCitizen(citizen, rules, targetId, now);
        } catch (RuntimeException e) {
            LOGGER.warn("Citizen {} failed to attack citizen {}", id, targetId, e);
            return false;
        }
        if (!struck) {
            return false;
        }
        strikeSucceeded(id, now, rules);
        drainEvents();
        return true;
    }

    /**
     * Assigns a guard area to an indexed citizen, including dormant citizens.
     *
     * @param id     unique identifier of the citizen, may be null
     * @param x      guard center tile x coordinate
     * @param y      guard center tile y coordinate
     * @param z      guard center floor level
     * @param radius guard radius in tiles
     * @return true when the guard assignment was accepted, false when the service is closed,
     *         arguments are invalid, autonomy or combat is disabled, the citizen is missing, or
     *         the guard area is rejected
     */
    public synchronized boolean guard(UUID id, int x, int y, int z, int radius) {
        if (closed || id == null || !combatEnabled || combatActions == null || autonomy == null) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (citizen == null || !automaticEligible(id)) {
            return false;
        }
        SurvivalRules.Combat rules = combatRules(citizen);
        if (rules == null || !rules.enabled()) {
            return false;
        }
        boolean guarded;
        try {
            guarded = combatActions.guard(citizen, x, y, z, radius);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to assign guard area to citizen {}", id, e);
            return false;
        }
        if (guarded) {
            cancelRecovery(id);
        }
        return guarded;
    }

    /**
     * Clears the guard area of an indexed citizen.
     *
     * @param id unique identifier of the citizen, may be null
     * @return true when a guard assignment was cleared, false when the service is closed, the
     *         argument is null, combat is disabled, the citizen is missing, or no guard was set
     */
    public synchronized boolean clearGuard(UUID id) {
        if (closed || id == null || combatActions == null || index.get(id) == null) {
            return false;
        }
        boolean cleared;
        try {
            cleared = combatActions.clearGuard(id);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to clear guard area for citizen {}", id, e);
            return false;
        }
        if (cleared) {
            cancelRecovery(id);
        }
        return cleared;
    }

    /**
     * Checks whether a citizen is currently receiving recovery treatment.
     *
     * @param id unique identifier of the citizen, may be null
     * @return true when recovery treatment is active for the citizen, false when the service is
     *         closed, recovery is disabled, the identifier is null, or no treatment is active
     */
    public synchronized boolean healing(UUID id) {
        return !closed && id != null && recovery != null && recovery.treating(id);
    }

    private boolean manualAttack(UUID id, IsoGameCharacter target) {
        if (closed || id == null || target == null || !combatEnabled || combatActions == null) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (!canManualAttack(citizen)) {
            return false;
        }
        SurvivalRules.Combat rules = combatRules(citizen);
        if (rules == null || !rules.enabled()) {
            return false;
        }
        cancelRecovery(id);
        long now = nowMillis();
        boolean struck;
        try {
            struck = combatActions.attack(citizen, rules, target, now);
        } catch (RuntimeException e) {
            LOGGER.warn("Citizen {} failed to attack", id, e);
            return false;
        }
        if (!struck) {
            return false;
        }
        strikeSucceeded(id, now, rules);
        drainEvents();
        return true;
    }

    private boolean canManualAttack(Citizen citizen) {
        if (citizen == null) {
            return false;
        }
        UUID id = citizen.id();
        long now = nowMillis();
        return replication.active(id) && !isClimbing(id)
                && !navigations.containsKey(id) && !approaching.contains(id)
                && !arms.busy(id) && !replication.performing(id) && !strikeInProgress(id, now)
                && readyToStrike(combatMemories.get(id), now);
    }

    static boolean readyToStrike(CombatMemory memory, long now) {
        // Remote players reject pressedAttack during the bite animation, even if damage already landed.
        return memory == null || memory.biteReactionRemaining(now) == 0L;
    }

    private SurvivalRules.Combat combatRules(Citizen citizen) {
        SurvivalRules rules = effectiveRules(profile(citizen));
        return rules == null ? null : rules.combat();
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
        return stopCitizen(citizen).message();
    }

    /**
     * Stops navigation of a citizen by identifier and sends its stationary pose.
     *
     * @param id unique identifier of the citizen, may be null
     * @return true when the citizen was stopped, false when the service is closed, id is null,
     *         the citizen is missing, the citizen is climbing, or motion could not be sent
     */
    public synchronized boolean stopById(UUID id) {
        if (closed || id == null) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (citizen == null) {
            return false;
        }
        return stopCitizen(citizen).success();
    }

    private CommandOutcome stopCitizen(Citizen citizen) {
        UUID id = citizen.id();
        if (isClimbing(id)) {
            return new CommandOutcome("Citizen " + citizen.name()
                    + " is climbing and cannot stop until the climb finishes.", false);
        }
        approaching.remove(id);
        untrack(id);
        followers.remove(id);
        stopActivityInternal(id);
        Navigator previous = navigations.remove(id);
        cancelPassage(previous, id, "stop");
        long now = nowMillis();
        boolean temporary = isTemporary(id);
        if (autonomy != null) {
            autonomy.deactivate(id, now);
        }
        try {
            replication.motion(citizen, 0f, now);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to stop motion for citizen {}", citizen.name(), e);
            return new CommandOutcome("Failed to stop citizen " + citizen.name() + ".", false);
        } finally {
            if (!temporary) {
                requestFlush(now);
            }
        }
        return new CommandOutcome("Citizen " + citizen.name() + " stopped.", true);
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

    /**
     * Stores a namespaced memory value for a citizen under a player key.
     *
     * @param id         identifier of the citizen, may be null
     * @param playerKey  stable case-sensitive plugin player key, may be null or invalid
     * @param key        namespaced memory key, may be null or invalid
     * @param value      memory value to store, may be null or invalid
     * @param ttlSeconds lifetime in seconds, or zero for no expiry
     * @return true when the value was stored, false when the service is closed, an argument is
     *         invalid, the citizen is unknown, or the memory cap is reached
     */
    public synchronized boolean remember(UUID id, String playerKey, String key, String value,
                                         long ttlSeconds) {
        if (closed || id == null || playerKey == null || key == null || value == null
                || index.get(id) == null) {
            return false;
        }
        return memory.remember(id, playerKey, key, value, ttlSeconds, isTemporary(id));
    }

    /**
     * Recalls a stored memory value for a citizen under a player key.
     *
     * @param id        identifier of the citizen, may be null
     * @param playerKey stable case-sensitive plugin player key, may be null
     * @param key       namespaced memory key, may be null
     * @return stored value, or an empty result when the service is closed, an argument is null,
     *         the citizen is unknown, or the entry is absent or expired
     */
    public synchronized Optional<String> recall(UUID id, String playerKey, String key) {
        if (closed || id == null || playerKey == null || key == null || index.get(id) == null) {
            return Optional.empty();
        }
        Optional<String> recalled = memory.recall(id, playerKey, key);
        return recalled == null ? Optional.empty() : recalled;
    }

    /**
     * Removes a stored memory value for a citizen under a player key.
     *
     * @param id        identifier of the citizen, may be null
     * @param playerKey stable case-sensitive plugin player key, may be null
     * @param key       namespaced memory key, may be null
     * @return true when a matching entry was removed, false when the service is closed, an
     *         argument is null, the citizen is unknown, or no entry exists
     */
    public synchronized boolean forget(UUID id, String playerKey, String key) {
        if (closed || id == null || playerKey == null || key == null || index.get(id) == null) {
            return false;
        }
        return memory.forget(id, playerKey, key, isTemporary(id));
    }

    /**
     * Starts a citizen following a real player.
     * <p>
     * Only active, non-climbing citizens without a manual approach in progress can start
     * following. Starting cancels the previous navigation, automatic route and visual activity,
     * and stops the previous route with a stationary pose.
     *
     * @param id     identifier of the citizen, may be null
     * @param player real player to follow, may be null
     * @return true when following was started, false when the service is closed, an argument is
     *         null, the citizen is missing, inactive, climbing, approaching a manual target, or the
     *         request was rejected
     */
    public synchronized boolean follow(UUID id, IsoPlayer player) {
        if (closed || id == null || player == null) {
            return false;
        }
        Citizen citizen = index.get(id);
        if (citizen == null || isClimbing(id) || !replication.active(id)
                || approaching.contains(id)) {
            return false;
        }
        long now = nowMillis();
        boolean started;
        try {
            started = followers.start(citizen, player, now);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to start following for citizen {} ({})",
                    citizen.name(), id, e);
            return false;
        }
        if (!started) {
            return false;
        }
        boolean wasAuto = untrack(id);
        stopActivityInternal(id);
        cancelFollowerNavigation(id, "follow", now);
        if (wasAuto && autonomy != null) {
            autonomy.interrupt(id);
        }
        return true;
    }

    /**
     * Stops following for a citizen and cancels its follow navigation.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the citizen was following and was stopped, false when the service is
     *         closed, id is null, or the citizen is not following
     */
    public synchronized boolean stopFollowing(UUID id) {
        if (closed || id == null || !followers.contains(id)) {
            return false;
        }
        removeFollowerNavigation(id, "follow stop", nowMillis());
        return true;
    }

    /**
     * Checks whether a citizen is currently following a player.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the citizen is following, false when the service is closed, id is null,
     *         or the citizen is not following
     */
    public synchronized boolean following(UUID id) {
        return !closed && id != null && followers.contains(id);
    }

    /**
     * Stops the current activity of a citizen.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the stop request was accepted, false when the service is closed, id is
     *         null, or the citizen is unknown
     */
    public synchronized boolean stopActivity(UUID id) {
        if (closed || id == null || index.get(id) == null) {
            return false;
        }
        stopActivityInternal(id);
        return true;
    }

    /**
     * Checks whether a citizen is currently performing an activity.
     *
     * @param id identifier of the citizen, may be null
     * @return true when the citizen is performing an activity, false when the service is closed,
     *         id is null, the citizen is unknown, or no activity is active
     */
    public synchronized boolean performing(UUID id) {
        if (closed || id == null || index.get(id) == null) {
            return false;
        }
        return replication.performing(id) || strikeInProgress(id, nowMillis());
    }

    /**
     * Performs or simulates an activity for an idle citizen.
     * <p>
     * The request is refused when the service is closed, an argument is null or invalid, the
     * citizen is missing, inactive, non-idle (except an idle follower), already performing, a
     * real action is in progress, or the duration is outside the supported range. Enabled real
     * effects require an explicit target and a live actor and report
     * {@link ActivityResult#PERFORMED} when accepted, even if the later animation fails. Simulated
     * door activities play a {@link CitizenActivity#STOP_GESTURE} hand signal without changing the
     * world; all other visual activities play through replication and report
     * {@link ActivityResult#SIMULATED} on success or {@link ActivityResult#REFUSED} otherwise.
     *
     * @param id             identifier of the citizen, may be null
     * @param activity       activity to perform, may be null
     * @param target         explicit world target for real actions, or null for simulation
     * @param real           whether real world effects are requested
     * @param durationMillis requested duration in milliseconds, or zero for the default
     * @return simulation, performed or refused activity result
     */
    public synchronized ActivityResult perform(UUID id, CitizenActivity activity,
                                               ActivityTarget target, boolean real,
                                               long durationMillis) {
        if (closed || id == null || activity == null || activityInProgress) {
            return ActivityResult.REFUSED;
        }
        Citizen citizen = index.get(id);
        if (citizen == null || !replication.active(id) || replication.performing(id)
                || strikeInProgress(id, nowMillis())) {
            return ActivityResult.REFUSED;
        }
        if (navigations.containsKey(id) || approaching.contains(id)
                || isAutonomous(id) || isFleeing(id) || isClimbing(id)) {
            return ActivityResult.REFUSED;
        }
        if (durationMillis != 0L && (durationMillis < MIN_ACTIVITY_DURATION_MILLIS
                || durationMillis > MAX_ACTIVITY_DURATION_MILLIS)) {
            return ActivityResult.REFUSED;
        }
        long effectiveDuration = durationMillis == 0L
                ? activities.duration(activity)
                : durationMillis;
        cancelRecovery(id);
        long now = nowMillis();
        boolean doorActivity = activity == CitizenActivity.OPEN_DOOR
                || activity == CitizenActivity.CLOSE_DOOR;
        if (real && activities.real(activity)) {
            if (target == null) {
                return ActivityResult.REFUSED;
            }
            IsoPlayer actor = replication.player(id);
            if (actor == null) {
                return ActivityResult.REFUSED;
            }
            boolean performed;
            activityInProgress = true;
            try {
                performed = environment.perform(citizen, actor, activity, target);
            } finally {
                activityInProgress = false;
            }
            if (!performed) {
                return ActivityResult.REFUSED;
            }
            if (!doorActivity) {
                try {
                    replication.play(id, activity, effectiveDuration, now);
                } catch (RuntimeException e) {
                    LOGGER.warn("Failed to animate activity {} for citizen {}", activity, id, e);
                }
            }
            return ActivityResult.PERFORMED;
        }
        CitizenActivity visualActivity = doorActivity
                ? CitizenActivity.STOP_GESTURE
                : activity;
        boolean played;
        try {
            played = replication.play(id, visualActivity, effectiveDuration, now);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to simulate activity {} for citizen {}", activity, id, e);
            return ActivityResult.REFUSED;
        }
        return played ? ActivityResult.SIMULATED : ActivityResult.REFUSED;
    }

    /**
     * Returns a detached snapshot of carried looted item identifiers.
     *
     * @param id identifier of the citizen, may be null
     * @return immutable snapshot of carried item identifiers, or an empty list when the service is
     *         closed, id is null, the citizen is unknown, or nothing is carried
     */
    public synchronized List<Integer> inventory(UUID id) {
        if (closed || id == null || index.get(id) == null) {
            return List.of();
        }
        List<Integer> carried = environment.inventory(id);
        return carried == null ? List.of() : carried;
    }

    /**
     * Resolves the effective personality identifier for the given citizen.
     *
     * @param npcId identifier of the citizen, may be null
     * @return effective personality identifier, or an empty result when the service is closed,
     *         npcId is null, the citizen is missing, or no profile resolves
     */
    public synchronized Optional<String> personality(UUID npcId) {
        if (closed || npcId == null) {
            return Optional.empty();
        }
        Citizen citizen = index.get(npcId);
        if (citizen == null) {
            return Optional.empty();
        }
        Personalities.Profile profile = profile(citizen);
        return profile == null ? Optional.empty() : Optional.ofNullable(profile.id());
    }

    /**
     * Assigns a registered personality profile to a citizen.
     * <p>
     * The assignment replaces the citizen record, resets behavior state and clears pending
     * routine state without pausing or interrupting manual navigation or climbs. Permanent
     * citizens are marked dirty and flushed; temporary assignments remain in memory only.
     *
     * @param npcId     identifier of the citizen, may be null
     * @param profileId registered lowercase namespaced personality identifier, may be null
     * @return true when the profile was assigned, false when the service is closed, an argument
     *         is null or invalid, the profile is not registered, or the citizen is missing
     */
    public synchronized boolean setPersonality(UUID npcId, String profileId) {
        if (closed || npcId == null || profileId == null || profileId.isEmpty()) {
            return false;
        }
        if (!personalities.contains(profileId)) {
            return false;
        }
        Citizen citizen = index.get(npcId);
        if (citizen == null) {
            return false;
        }
        Citizen updated;
        try {
            updated = citizen.withPersonalityId(profileId);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to assign personality {} to citizen {} ({})",
                    profileId, citizen.name(), npcId, e);
            return false;
        }
        cancelRecovery(npcId);
        index.put(updated);
        behaviorForget(npcId);
        interruptRoutine(npcId);
        persistPersonalityChange(updated);
        return true;
    }

    /**
     * Clears the explicit personality assignment of a citizen.
     * <p>
     * The assignment replaces the citizen record, resets behavior state and clears pending
     * routine state without pausing or interrupting manual navigation or climbs. Permanent
     * citizens are marked dirty and flushed; temporary assignments remain in memory only.
     *
     * @param npcId identifier of the citizen, may be null
     * @return true when the explicit assignment was cleared, false when the service is closed,
     *         npcId is null, or the citizen is missing
     */
    public synchronized boolean resetPersonality(UUID npcId) {
        if (closed || npcId == null) {
            return false;
        }
        Citizen citizen = index.get(npcId);
        if (citizen == null) {
            return false;
        }
        Citizen updated = citizen.withPersonalityId("");
        cancelRecovery(npcId);
        index.put(updated);
        behaviorForget(npcId);
        interruptRoutine(npcId);
        persistPersonalityChange(updated);
        return true;
    }

    /**
     * Returns defensive copies of all registered personality definitions.
     *
     * @return immutable map of profile identifiers to definitions, or an empty map when the
     *         service is closed
     */
    public synchronized Map<String, ConfigurationNode> personalities() {
        if (closed) {
            return Map.of();
        }
        try {
            Map<String, ConfigurationNode> definitions = personalities.definitions();
            return definitions == null ? Map.of() : definitions;
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to read personality definitions", e);
            return Map.of();
        }
    }

    /**
     * Registers or updates a dynamic personality profile owned by the given object.
     *
     * @param owner      object that owns the registration, compared by identity, may be null
     * @param id         lowercase namespaced personality identifier, may be null
     * @param definition YAML configuration node describing the profile fields, may be null
     * @return true when registered or updated, false when the service is closed, an argument is
     *         null or invalid, or the registration is rejected
     */
    public synchronized boolean registerPersonality(Object owner, String id,
                                                    ConfigurationNode definition) {
        if (closed || owner == null || id == null || definition == null) {
            return false;
        }
        try {
            return personalities.register(owner, id, definition);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to register personality {}", id, e);
            return false;
        }
    }

    /**
     * Removes every dynamic personality profile owned by the given object.
     *
     * @param owner object whose dynamic personality profiles are removed, compared by identity,
     *              may be null
     * @return number of removed definitions, or zero when the service is closed or owner is null
     */
    public synchronized int unregisterPersonalities(Object owner) {
        if (closed || owner == null) {
            return 0;
        }
        try {
            return personalities.unregisterAll(owner);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to unregister personality profiles", e);
            return 0;
        }
    }

    /**
     * Resolves the effective personality profile used for dialogue lookups.
     *
     * @param id identifier of the citizen, may be null
     * @return dialogue provider identifier of the effective profile, or null when unavailable
     */
    public synchronized String personalityDialogue(UUID id) {
        if (closed || id == null) {
            return null;
        }
        Citizen citizen = index.get(id);
        if (citizen == null) {
            return null;
        }
        Personalities.Profile profile = profile(citizen);
        return profile == null ? null : profile.dialogue();
    }

    private void removeCitizen(Citizen citizen) {
        UUID id = citizen.id();
        boolean temporary = isTemporary(id);
        long now = nowMillis();
        index.remove(id);
        approaching.remove(id);
        untrack(id);
        followers.remove(id);
        memory.remove(id);
        environment.remove(id);
        stopActivityInternal(id);
        Navigator navigation = navigations.remove(id);
        cancelPassage(navigation, id, "removal");
        dirty.remove(id);
        zombieEncounters.forget(id);
        combatMemories.remove(id);
        attackCooldowns.remove(id);
        if (autonomy != null) {
            autonomy.forget(id);
        }
        forgetAuxiliary(id);
        behaviorForget(id);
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
        damage(id, source, onlineId, x, y, z, nowMillis, ranged, null);
    }

    synchronized void damage(UUID id, CombatMemory.Source source, short onlineId,
                             float x, float y, int z, long nowMillis, boolean ranged,
                             IsoGameCharacter attacker) {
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

        if (source == CombatMemory.Source.PLAYER && attacker instanceof IsoPlayer player
                && autonomy != null && autonomy.usesSurvival(citizen)) {
            relations.remember(id, player.getUsername(), true, isTemporary(id));
        }
        hurtRecovery(id, nowMillis);
        stopActivityAnimation(id);
        if (combatActions != null && attacker != null) {
            try {
                combatActions.attacked(id, attacker, nowMillis);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to record attacker for citizen {}", id, e);
            }
        }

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

        int amount = source == CombatMemory.Source.ZOMBIE ? zombieDamage : playerDamage;
        if (applyDamage(citizen, amount, nowMillis)) {
            if (source == CombatMemory.Source.ZOMBIE) {
                showStationaryHit(id, nowMillis);
            }
            drainEvents();
        }
    }

    private void showStationaryHit(UUID id, long now) {
        Citizen hurt = index.get(id);
        if (hurt != null && !navigations.containsKey(id) && replication.active(id)) {
            replication.motion(hurt, 0f, now);
        }
    }

    private boolean hitCitizen(Citizen source, Citizen target, int damage, long now) {
        if (closed || source == null || target == null || source.id() == null
                || target.id() == null || source.id().equals(target.id()) || damage <= 0) {
            return false;
        }
        Citizen currentSource = index.get(source.id());
        Citizen currentTarget = index.get(target.id());
        if (currentSource != source || currentTarget != target
                || (autonomy != null && autonomy.members(source.id()).contains(target.id()))) {
            return false;
        }
        if (!currentTarget.mortal()) {
            return false;
        }
        if (!replication.active(source.id()) || !replication.active(target.id())) {
            return false;
        }
        if (isClimbing(source.id()) || isClimbing(target.id())) {
            return false;
        }
        hurtRecovery(target.id(), now);
        stopActivityAnimation(target.id());
        if (combatActions != null) {
            try {
                combatActions.attackedByCitizen(target.id(), source.id(), now);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to record citizen attacker for {}", target.id(), e);
            }
        }
        CombatMemory memory = combatMemories.get(target.id());
        if (memory != null && memory.expired(now)) {
            combatMemories.remove(target.id());
            memory = null;
        }
        if (memory == null) {
            memory = new CombatMemory();
            combatMemories.put(target.id(), memory);
        }
        memory.remember(CombatMemory.Source.CITIZEN, (short) -1,
                source.x(), source.y(), source.z(), now, false);
        return applyDamage(currentTarget, damage, now);
    }

    private boolean applyDamage(Citizen citizen, int damage, long now) {
        if (citizen == null || damage <= 0) {
            return false;
        }
        int remaining = citizen.health() - damage;
        if (remaining > 0) {
            Citizen hurt = citizen.withHealth(remaining);
            index.put(hurt);
            if (!isTemporary(citizen.id())) {
                markDirty(hurt);
                requestFlush(now);
            }
            queueEvent(CitizensEvents.DAMAGED, hurt);
            return true;
        }
        LOGGER.debug("Citizen {} ({}) died at {} from lethal damage",
                citizen.name(), citizen.id(), formatLocation(citizen));
        die(citizen.id(), citizen);
        return true;
    }

    private void die(UUID id, Citizen citizen) {
        boolean temporary = isTemporary(id);
        if (temporary && citizen.hand().isEmpty()) {
            removeCitizen(citizen);
            queueEvent(CitizensEvents.DIED, citizen);
            return;
        }
        index.remove(id);
        approaching.remove(id);
        untrack(id);
        followers.remove(id);
        memory.remove(id);
        environment.remove(id);
        stopActivityInternal(id);
        Navigator navigation = navigations.remove(id);
        cancelPassage(navigation, id, "death");
        dirty.remove(id);
        if (temporary) {
            // Temporary actors have no stored row. Only the fall must finish before publication.
            readyCorpses.addLast(citizen);
        } else {
            pendingDeletes.add(id);
            pendingDeleteNames.put(id, normalizeName(citizen.name()));
            pendingCorpses.put(id, citizen);
        }
        combatMemories.remove(id);
        attackCooldowns.remove(id);
        zombieEncounters.forget(id);
        if (autonomy != null) {
            autonomy.forget(id);
        }
        forgetAuxiliary(id);
        behaviorForget(id);
        try {
            replication.beginDeath(id, nowMillis());
        } catch (RuntimeException e) {
            LOGGER.error("Failed to begin death for citizen {} ({})", citizen.name(), id, e);
        } finally {
            if (!temporary) {
                requestFlush(nowMillis());
            }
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
            if (autonomous != null) {
                autonomous.clear();
            }
            if (fleeing != null) {
                fleeing.clear();
            }
            if (recoveryRoutes != null) {
                recoveryRoutes.clear();
            }
            followers.clear();
            pendingShoves.clear();
            arms.clear();
            runningSounds.clear();
            simulatedActivities.clear();
            watches.clear();
            interceptions.clear();
            environment.clear();
            eventQueue.clear();
            flushRequested = false;
        } finally {
            if (recovery != null) {
                try {
                    recovery.clear();
                } catch (RuntimeException e) {
                    LOGGER.warn("Failed to clear recovery state", e);
                }
            }
            if (combatActions != null) {
                try {
                    combatActions.clear();
                } catch (RuntimeException e) {
                    LOGGER.warn("Failed to clear combat action state", e);
                }
            }
            if (leaderDefense != null) {
                try {
                    leaderDefense.close();
                } catch (RuntimeException e) {
                    LOGGER.warn("Failed to close leader defense", e);
                }
            }
            try {
                if (registry != null) {
                    registry.unregisterAll(activities);
                }
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to unregister citizen activities", e);
            }
            try {
                replication.close();
            } catch (RuntimeException e) {
                LOGGER.error("Failed to close citizen replication", e);
            }
        }
    }

    private void tickNavigations(long now, float seconds) {
        if (navigations.isEmpty()) {
            if (autonomous != null) {
                autonomous.clear();
            }
            if (fleeing != null) {
                fleeing.clear();
            }
            return;
        }
        boolean flushAfterTick = false;
        List<AutoOutcome> outcomes = null;
        Iterator<Map.Entry<UUID, Navigator>> iterator = navigations.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Navigator> entry = iterator.next();
            UUID id = entry.getKey();
            Navigator navigator = entry.getValue();
            Citizen current = index.get(id);
            if (current == null) {
                approaching.remove(id);
                untrack(id);
                cancelPassage(navigator, id, "missing citizen");
                iterator.remove();
                continue;
            }
            boolean auto = isAutonomous(id);
            boolean inactive = !replication.active(id);
            // Allow the active climb crossing to finish before stopping the automatic route.
            if (inactive && (!auto || navigator.climbing() == null)) {
                if (auto) {
                    untrack(id);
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
                boolean restricted = auto && GameGoalWorld.entersSafehouse(current, next);
                if (restricted) {
                    next = current;
                }
                boolean stalled = auto && !navigator.done() && !navigator.blocked()
                        && autonomy.groupRouteStalled(next, now, navigator.climbing() != null);
                boolean blocked = navigator.blocked() || stalled || restricted;
                if (navigator.done() || blocked) {
                    gait = next.gait().resolve(0f);
                }
                if (!next.equals(current)) {
                    index.put(next);
                    markDirty(next);
                }
                replication.motion(next, blocked ? 0f : navigator.predictionDistance(), now, navigator.climbing(),
                        navigator.movementAngle(), gait);
                if (auto && gait == Gait.RUN
                        && (next.x() != current.x() || next.y() != current.y())
                        && now >= runningSounds.getOrDefault(id, 0L)) {
                    runningSounds.put(id, now + 1_000L);
                    autonomy.running(id, now, isFleeing(id));
                    WorldNoises.running(next);
                }
                if (blocked) {
                    String reason = restricted ? "safehouse boundary"
                            : stalled ? "no progress" : navigator.blockedReason();
                    LOGGER.warn("Citizen {} navigation blocked at {}: {}",
                            current.name(), formatLocation(next), reason);
                    if (followers.contains(id)) {
                        followers.failed(id, now);
                    }
                    cancelPassage(navigator, id, "blocked");
                    iterator.remove();
                    if (auto) {
                        if (!autonomy.groupRouteFailed(id, now)) {
                            outcomes = addOutcome(outcomes, new AutoOutcome(id, false));
                        }
                        untrack(id);
                    } else if (approaching.remove(id)) {
                        queueEvent(CitizensEvents.PATH_FAILED, next);
                    }
                    flushAfterTick = true;
                } else if (navigator.done()) {
                    iterator.remove();
                    if (auto) {
                        untrack(id);
                        outcomes = addOutcome(outcomes, new AutoOutcome(id, true));
                    } else if (approaching.remove(id)) {
                        queueEvent(CitizensEvents.ARRIVED, next);
                    }
                    flushAfterTick = true;
                } else if (inactive && auto && navigator.climbing() == null) {
                    untrack(id);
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
                if (followers.contains(id)) {
                    followers.failed(id, now);
                }
                boolean failedGoal = auto && autonomy.groupRouteFailed(id, now);
                boolean autoError = untrack(id);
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
                if (autoError && !failedGoal) {
                    outcomes = addOutcome(outcomes, new AutoOutcome(id, false));
                } else if (wasApproaching) {
                    queueEvent(CitizensEvents.PATH_FAILED, failureSnapshot);
                }
                flushAfterTick = true;
            }
        }
        if (flushAfterTick) {
            flushRequested = true;
        }
        if (outcomes == null) {
            return;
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
        if (autonomy == null || autonomous == null || autonomous.isEmpty()) {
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
                untrack(id);
                continue;
            }
            Navigator navigator = navigations.get(id);
            if (navigator == null) {
                untrack(id);
                continue;
            }
            if (navigator.climbing() != null) {
                continue;
            }
            if (!replication.active(id) || !autonomy.eligible(citizen)) {
                cancelRecovery(id);
                stopAutonomous(id, "automation ineligible", now, true);
            }
        }
    }

    private void stopDialoguingAutonomous(long now, Set<UUID> talkingIds) {
        if (talkingIds.isEmpty() || autonomous == null || autonomous.isEmpty()) {
            return;
        }
        for (UUID id : new ArrayList<>(autonomous)) {
            if (closed) {
                return;
            }
            if (autonomous.contains(id) && talkingIds.contains(id)) {
                cancelRecovery(id);
                stopAutonomous(id, "dialogue", now, true);
            }
        }
    }

    private void stopAutonomous(UUID id, String reason, long now, boolean deactivate) {
        if (autonomous == null || !autonomous.contains(id)) {
            return;
        }
        Navigator navigator = navigations.get(id);
        if (navigator != null && navigator.climbing() != null) {
            return;
        }
        untrack(id);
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

    private void runAutomation(Autonomy.Plan plan, Set<UUID> talkingIds, long now,
                               List<GreetRequest> greets) {
        if (autonomy == null) {
            return;
        }
        if (autonomy.populationEnabled()) {
            expirePopulation(now);
            proposePopulation(now);
        }
        if (plan.candidates().isEmpty()) {
            return;
        }
        int minute = -1;
        List<UUID> candidates = plan.candidates();
        arms.schedule(autonomy.intervalMillis(), plan.sourceSize(), candidates.size());
        for (int candidateIndex = 0; candidateIndex < candidates.size(); candidateIndex++) {
            UUID id = candidates.get(candidateIndex);
            if (closed) {
                return;
            }
            if (id == null) {
                continue;
            }
            if (talkingIds.contains(id)) {
                arms.cancel(id, now);
                cancelRecovery(id);
                continue;
            }
            try {
                boolean treating = recovery != null && recovery.treating(id);
                boolean performing = replication.performing(id);
                if (!performing) {
                    simulatedActivities.remove(id);
                }
                if (autonomy.paused(id, now)
                        || (performing && !treating && !simulatedActivities.containsKey(id))) {
                    continue;
                }
                if (!replication.active(id)) {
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
                if (isClimbing(id)) {
                    continue;
                }
                boolean follower = followers.contains(id);
                if (isManualNavigation(id) && !follower) {
                    continue;
                }
                Personalities.Profile profile = profile(citizen);
                SurvivalRules rules = effectiveRules(profile);
                SurvivalRules.Healing healing = rules == null ? null : rules.healing();
                SurvivalRules.Combat combat = rules == null ? null : rules.combat();
                boolean recoveryMoving = isRecoveryRoute(id);
                boolean healingPermitted = citizen.mortal() && healing != null
                        && healing.enabled();
                if (treating && !healingPermitted) {
                    cancelRecovery(id);
                    treating = false;
                }
                reportCombatDanger(id, now);
                if (criticalRetreat(citizen, id, profile, combat, now, plan, candidateIndex)) {
                    continue;
                }
                if (isFleeing(id) || strikeInProgress(id, now)) {
                    continue;
                }
                if (!follower && autonomy.usesSurvival(citizen) && !autonomy.scheduled(citizen, profile)) {
                    if (citizen.zombieVisible()
                            && respondToPursuit(citizen, profile, combat, now, plan, candidateIndex)) {
                        continue;
                    }
                    if (respondToWarning(citizen, profile, now, plan, candidateIndex)) {
                        continue;
                    }
                }
                if (performing && !treating) {
                    continue;
                }
                boolean combatEligible = combatActions != null && combatEnabled
                        && combat != null && combat.enabled();
                boolean combatAttempted = false;
                if (combatEligible && !treating && !recoveryMoving) {
                    combatAttempted = true;
                    if (automaticStrike(citizen, id, combat, now)) {
                        continue;
                    }
                }
                boolean auto = isAutonomous(id);
                boolean moving = auto && navigations.containsKey(id);
                if (!follower && processBehavior(citizen, id, profile, now, moving, auto,
                        plan, candidateIndex, greets)) {
                    continue;
                }
                boolean threatActive = threatActive(citizen, id, now,
                        healing == null ? LocalPerception.MAX_RADIUS : healing.safeRadius());
                if (recovery != null && !follower && healingPermitted
                        && (treating || citizen.health() <= healing.threshold())) {
                    if (threatActive) {
                        reportRecoveryDanger(id, now);
                    } else {
                        boolean pathAvailable = isAutonomous(id)
                                || autonomousCount() < autonomy.maxPaths();
                        Recovery.Decision decision;
                        try {
                            decision = recovery.decide(citizen, healing, now, false,
                                    recoveryMoving, pathAvailable);
                        } catch (RuntimeException e) {
                            LOGGER.error("Recovery decision failed for citizen {} ({})",
                                    citizen.name(), id, e);
                            decision = null;
                        }
                        if (treating && !recovery.treating(id)
                                && replication.performing(id)) {
                            try {
                                replication.stopActivity(id);
                            } catch (RuntimeException e) {
                                LOGGER.warn("Failed to stop recovery activity for citizen {}",
                                        id, e);
                            }
                        }
                        if (decision != null) {
                            boolean handled = false;
                            int healed = decision.healed();
                            if (healed > 0) {
                                Citizen current = index.get(id);
                                if (current == citizen && current.mortal()
                                        && replication.active(id)) {
                                    int health = Math.min(Citizen.MAX_HEALTH,
                                            current.health() + healed);
                                    if (health > current.health()) {
                                        Citizen updated = current.withHealth(health);
                                        index.put(updated);
                                        if (!isTemporary(id)) {
                                            markDirty(updated);
                                            requestFlush(now);
                                        }
                                        queueEvent(CitizensEvents.HEALED, updated);
                                        handled = true;
                                    }
                                }
                            }
                            Routines.Target target = decision.target();
                            boolean newTarget = target != null;
                            if (newTarget || (!recoveryMoving
                                    && (decision.busy() || handled))) {
                                prepareRecoveryChange(id, now);
                            }
                            if (newTarget) {
                                startRecoveryRoute(id, target, now, plan, candidateIndex);
                                handled = true;
                            }
                            if (decision.busy() || recovery.treating(id) || handled) {
                                continue;
                            }
                        } else if (recovery.treating(id)) {
                            continue;
                        }
                    }
                }
                if (!combatAttempted && combatEligible
                        && (recovery == null || !recovery.treating(id))) {
                    if (automaticStrike(citizen, id, combat, now)) {
                        continue;
                    }
                }
                if (follower) {
                    continue;
                }
                if (auto || navigations.containsKey(id) || approaching.contains(id)) {
                    continue;
                }
                if (threatActive) {
                    continue;
                }
                boolean survival = autonomy.usesSurvival(citizen);
                if (!survival && autonomy.backedOff(id, now)) {
                    continue;
                }
                boolean pathAvailable = autonomousCount() < autonomy.maxPaths();
                boolean scheduled;
                try {
                    scheduled = autonomy.scheduled(citizen, profile);
                } catch (RuntimeException e) {
                    LOGGER.error("Failed to resolve schedule for citizen {} ({})",
                            citizen.name(), id, e);
                    continue;
                }
                Routines.Target target;
                if (scheduled) {
                    if (autonomy.backedOff(id, now)) {
                        continue;
                    }
                    if (minute < 0) {
                        try {
                            minute = Autonomy.minuteOfDay(
                                    (float) WorldEnvironmentUtils.getTimeOfDay());
                        } catch (RuntimeException e) {
                            LOGGER.error("Failed to read world time for routine decisions", e);
                            continue;
                        }
                    }
                    try {
                        target = autonomy.routineTarget(citizen, minute, now, pathAvailable,
                                profile);
                    } catch (RuntimeException e) {
                        LOGGER.error("Routine decision failed for citizen {} ({})",
                                citizen.name(), id, e);
                        continue;
                    }
                } else if (survival || (temporary && pathAvailable)) {
                    try {
                        if (survival) {
                            if (pathAvailable && respondToPlayer(citizen, now, false)) {
                                continue;
                            }
                            target = autonomy.goal(citizen, now, profile, index,
                                    activity -> simulateActivity(id, activity), pathAvailable);
                        } else {
                            target = autonomy.populationTarget(citizen, now, profile);
                        }
                    } catch (RuntimeException e) {
                        LOGGER.error("Free movement decision failed for citizen {} ({})",
                                citizen.name(), id, e);
                        continue;
                    }
                } else {
                    target = null;
                }
                if (!profileCurrent(id, citizen, profile)) {
                    interruptRoutine(id);
                    continue;
                }
                if (target == null) {
                    if (survival && !scheduled && index.get(id) == citizen) {
                        SurvivalGoals.Facing facing = autonomy.facing(id);
                        if (facing != null) {
                            faceContact(citizen, facing.x(), facing.y(), now);
                        }
                    }
                    continue;
                }
                if (talkingIds.contains(id) || autonomy.paused(id, now)
                        || autonomy.backedOff(id, now) || !replication.active(id)
                        || navigations.containsKey(id) || isManualNavigation(id)
                        || replication.performing(id)) {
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
                if (!profileCurrent(id, latest, profile)) {
                    interruptRoutine(id);
                    continue;
                }
                if (autonomousCount() >= autonomy.maxPaths()) {
                    autonomy.finished(id, false, now);
                    continue;
                }
                if (survival && !scheduled) {
                    autonomy.trackGroupRoute(id, target);
                }
                if (!Autonomy.loadedAt(target.x(), target.y(), latest.z())
                        || !startRoute(latest, target, profile == null ? null : profile.gait(), false)) {
                    if (!autonomy.groupRouteFailed(id, now)) {
                        autonomy.finished(id, false, now);
                    }
                } else {
                    if (survival && !scheduled) {
                        LOGGER.debug("Citizen {} exploring from {} to ({}, {}), approach={}",
                                latest.name(), formatLocation(latest), target.x(), target.y(), target.approach());
                    }
                    if (autonomousCount() >= autonomy.maxPaths()) {
                        autonomy.started(plan, candidateIndex);
                    }
                }
            } catch (RuntimeException e) {
                LOGGER.error("Failed to evaluate autonomy candidate {}", id, e);
            }
        }
    }

    private boolean respondToPlayer(Citizen citizen, long now, boolean warning) {
        SurvivorRelations.Encounter contact = relations.observe(citizen, now, warning);
        if (contact == null) {
            return false;
        }
        if (contact.reaction() == SurvivorRelations.Reaction.AVOID) {
            LocalPerception.Threat threat = new LocalPerception.Threat(contact.x(), contact.y());
            Routines.Target exit = LocalPerception.escape(citizen, threat, 5);
            return exit != null && autonomousCount() < autonomy.maxPaths()
                    && startRoute(citizen, exit, Gait.WALK, true);
        }
        faceContact(citizen, contact.x(), contact.y(), now);
        return simulateActivity(citizen.id(), warning ? CitizenActivity.STOP_GESTURE : CitizenActivity.THANK);
    }

    private boolean respondToWarning(Citizen citizen, Personalities.Profile profile, long now,
                                     Autonomy.Plan plan, int candidateIndex) {
        UUID id = citizen.id();
        SurvivalGoals.Facing warning = autonomy.warning(citizen, now);
        if (warning == null || freshCombatMemory(id, now) || isRecoveryRoute(id)
                || (recovery != null && recovery.treating(id))) {
            return false;
        }
        double gap = Math.hypot(warning.x() - citizen.x(), warning.y() - citizen.y());
        boolean retreat = RoamingTactics.leaveWarning(gap, citizen.health(), profile);
        if (!retreat && simulatedActivities.get(id) == CitizenActivity.STOP_GESTURE) {
            return true;
        }
        if (simulatedActivities.containsKey(id)) {
            stopActivityAnimation(id);
        }
        if (isAutonomous(id)) {
            stopAutonomous(id, "group warning", now, false);
        }
        if (retreat && !autonomy.retreatPaused(id, now)
                && autonomousCount() < autonomy.maxPaths()) {
            LocalPerception.Threat threat = new LocalPerception.Threat(warning.x(), warning.y());
            int distance = profile == null ? 6 : profile.fleeDistance();
            Routines.Target escape = LocalPerception.escape(citizen, threat, distance);
            autonomy.retreatAttempted(id, now);
            if (escape != null && startRoute(citizen, escape, Gait.RUN, true)) {
                if (autonomousCount() >= autonomy.maxPaths()) {
                    autonomy.started(plan, candidateIndex);
                }
                return true;
            }
        }
        if (!respondToPlayer(citizen, now, true)) {
            faceContact(citizen, warning.x(), warning.y(), now);
        }
        return true;
    }

    private boolean respondToPursuit(Citizen citizen, Personalities.Profile profile,
                                     SurvivalRules.Combat combat, long now,
                                     Autonomy.Plan plan, int candidateIndex) {
        UUID id = citizen.id();
        RoamingTactics scene = RoamingTactics.observe(citizen, autonomy.members(id), replication);
        RoamingTactics.Action action = scene.decide(citizen, combat, profile,
                scene.needsFirearm(combat) && arms.canShoot(citizen));
        if (action == RoamingTactics.Action.NONE) {
            if (watches.remove(id) != null) {
                arms.cancel(id, now);
            }
            if (interceptions.containsKey(id)) {
                stopAutonomous(id, "contact lost", now, false);
            }
            return false;
        }
        IsoZombie target = scene.target();
        int x = (int) Math.floor(target.getX());
        int y = (int) Math.floor(target.getY());
        autonomy.danger(id, x, y, now);
        Watch watch = watches.get(id);
        if (watch == null || watch.instance() != target.getID() || watch.online() != target.getOnlineID()
                || now < watch.since()) {
            watch = new Watch(target.getID(), target.getOnlineID(), now);
            watches.put(id, watch);
            LOGGER.debug("Citizen {} noticed zombie {} at ({}, {}), response={}",
                    citizen.name(), target.getOnlineID(), x, y, action);
        }
        if ((action == RoamingTactics.Action.FACE && now - watch.since() >= 2_000L)
                || (action == RoamingTactics.Action.INTERCEPT && now - watch.since() >= 4_000L)) {
            action = RoamingTactics.Action.WITHDRAW;
        }
        Routines.Target approach = new Routines.Target(x, y, true);
        if (action == RoamingTactics.Action.INTERCEPT && approach.equals(interceptions.get(id))) {
            return true;
        }
        if (simulatedActivities.containsKey(id)) {
            stopActivityAnimation(id);
        }
        if (recovery != null && (recovery.treating(id) || isRecoveryRoute(id))) {
            reportRecoveryDanger(id, now);
            cancelRecovery(id);
        }
        if (isAutonomous(id)) {
            stopAutonomous(id, "zombie contact", now, false);
        }
        if (action == RoamingTactics.Action.DEFEND && combatActions != null
                && readyToStrike(combatMemories.get(id), now)) {
            if (combatActions.engage(citizen, combat, target, now)) {
                strikeSucceeded(id, now, combat);
                return true;
            }
            if (holdWeapon(citizen, now)) {
                return true;
            }
        } else {
            arms.cancel(id, now);
        }
        Routines.Target destination = null;
        boolean withdraw = action == RoamingTactics.Action.WITHDRAW;
        if (action == RoamingTactics.Action.DEFEND && combatActions != null && combatActions.blocked(id, now)
                && !autonomy.retreatPaused(id, now)) {
            LocalPerception.Threat side = RoamingTactics.sideStep(citizen, target.getX(), target.getY());
            destination = LocalPerception.escape(citizen, side, 3);
            autonomy.retreatAttempted(id, now);
            withdraw = true;
        } else if (withdraw && !autonomy.retreatPaused(id, now)) {
            int distance = profile == null ? 6 : profile.fleeDistance();
            LocalPerception.Threat pressure = scene.pressure(citizen);
            destination = LocalPerception.escape(citizen, pressure, distance);
            if (destination == null && distance > 3) {
                destination = LocalPerception.escape(citizen, pressure, 3);
            }
            autonomy.retreatAttempted(id, now);
        } else if (action == RoamingTactics.Action.INTERCEPT) {
            destination = approach;
        }
        if (destination != null && autonomousCount() < autonomy.maxPaths()
                && startRoute(citizen, destination, Gait.RUN, withdraw)) {
            if (!withdraw) {
                interceptions.put(id, destination);
            }
            if (autonomousCount() >= autonomy.maxPaths()) {
                autonomy.started(plan, candidateIndex);
            }
            return true;
        }
        faceContact(citizen, target.getX(), target.getY(), now);
        return true;
    }

    private void faceContact(Citizen citizen, float x, float y, long now) {
        if (citizen.x() == x && citizen.y() == y) {
            return;
        }
        float angle = (float) Math.atan2(y - citizen.y(), x - citizen.x());
        if (Math.cos(angle - citizen.angle()) > 0.995) {
            return;
        }
        Citizen facing = citizen.at(citizen.x(), citizen.y(), citizen.z(), angle);
        index.put(facing);
        markDirty(facing);
        replication.motion(facing, 0f, now);
    }

    private record Watch(int instance, short online, long since) {
    }

    private void reportCombatDanger(UUID id, long now) {
        if (autonomy == null || id == null) {
            return;
        }
        CombatMemory memory = combatMemories.get(id);
        if (memory == null || memory.expired(now)) {
            return;
        }
        autonomy.danger(id, (int) Math.floor(memory.attackerX()),
                (int) Math.floor(memory.attackerY()), now);
    }

    private boolean criticalRetreat(Citizen citizen, UUID id, Personalities.Profile profile,
                                    SurvivalRules.Combat combat, long now,
                                    Autonomy.Plan plan, int candidateIndex) {
        if (closed || autonomy == null || citizen == null || id == null || combat == null) {
            return false;
        }
        if (followers.contains(id) || isManualNavigation(id) || isClimbing(id)) {
            return false;
        }
        CombatMemory memory = combatMemories.get(id);
        if (memory == null
                || memory.reaction(citizen, now, combat.retreatHealth())
                != CombatMemory.Reaction.RETREAT) {
            return false;
        }
        if (isFleeing(id)) {
            return true;
        }
        if (autonomy.retreatPaused(id, now)) {
            return false;
        }
        boolean pathAvailable = isAutonomous(id) || autonomousCount() < autonomy.maxPaths();
        if (!pathAvailable) {
            return false;
        }
        int fleeDistance = profile == null || profile.fleeDistance() <= 0
                ? 6 : profile.fleeDistance();
        LocalPerception.Threat threat = new LocalPerception.Threat(
                memory.attackerX(), memory.attackerY());
        Routines.Target escape = LocalPerception.escape(citizen, threat, fleeDistance);
        autonomy.retreatAttempted(id, now);
        if (escape == null) {
            return false;
        }
        Citizen latest = index.get(id);
        if (latest == null || !Autonomy.loadedAt(escape.x(), escape.y(), latest.z())) {
            return false;
        }
        reportRecoveryDanger(id, now);
        cancelRecovery(id);
        if (isAutonomous(id)) {
            stopAutonomous(id, "critical retreat", now, false);
        }
        interruptRoutine(id);
        if (!startRoute(latest, escape, Gait.RUN, true)) {
            return false;
        }
        if (autonomousCount() >= autonomy.maxPaths()) {
            autonomy.started(plan, candidateIndex);
        }
        return true;
    }

    private boolean threatActive(Citizen citizen, UUID id, long now, int radius) {
        if (citizen == null || id == null) {
            return false;
        }
        if (isFleeing(id) || freshCombatMemory(id, now)) {
            return true;
        }
        if (behavior != null && behavior.recentThreat(id, now) != null) {
            return true;
        }
        return danger(id, citizen, radius, now);
    }

    private void reportRecoveryDanger(UUID id, long now) {
        if (recovery == null || id == null) {
            return;
        }
        boolean treating = false;
        try {
            treating = recovery.treating(id);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to inspect recovery treatment for citizen {}", id, e);
        }
        if (treating && replication.performing(id)) {
            try {
                replication.stopActivity(id);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to stop bandage animation for citizen {}", id, e);
            }
        }
        hurtRecovery(id, now);
    }

    private boolean simulateActivity(UUID id, CitizenActivity activity) {
        if (closed || id == null || activity == null || activityInProgress) {
            return false;
        }
        Citizen current = index.get(id);
        if (current == null || !replication.active(id) || replication.performing(id)
                || isClimbing(id) || navigations.containsKey(id) || approaching.contains(id)
                || isAutonomous(id) || isFleeing(id)) {
            return false;
        }
        if (isRecoveryRoute(id) || (recovery != null && recovery.treating(id))) {
            return false;
        }
        long now = nowMillis();
        if (threatActive(current, id, now, LocalPerception.MAX_RADIUS)) {
            return false;
        }
        boolean doorActivity = activity == CitizenActivity.OPEN_DOOR
                || activity == CitizenActivity.CLOSE_DOOR;
        CitizenActivity visualActivity = doorActivity
                ? CitizenActivity.STOP_GESTURE : activity;
        try {
            boolean started = replication.play(id, visualActivity, activities.duration(activity), now,
                    () -> simulatedActivities.remove(id));
            if (started) {
                simulatedActivities.put(id, activity);
                LOGGER.debug("Citizen {} started autonomous {}", current.name(), activity);
            }
            return started;
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to simulate activity {} for citizen {}", activity, id, e);
            return false;
        }
    }

    private boolean autoGreetingSuppressed(Citizen citizen, UUID id,
                                           Personalities.Profile profile, long now) {
        if (citizen == null || id == null || freshCombatMemory(id, now)) {
            return true;
        }
        if (recovery != null && (recovery.treating(id) || isRecoveryRoute(id))) {
            return true;
        }
        SurvivalRules rules = effectiveRules(profile);
        SurvivalRules.Healing healing = rules == null ? null : rules.healing();
        int radius = healing == null ? LocalPerception.MAX_RADIUS : healing.safeRadius();
        if (threatActive(citizen, id, now, radius)) {
            return true;
        }
        return healing != null && healing.enabled() && citizen.mortal()
                && citizen.health() <= healing.threshold();
    }

    private boolean processBehavior(Citizen citizen, UUID id, Personalities.Profile profile,
                                    long now, boolean moving, boolean auto,
                                    Autonomy.Plan plan, int candidateIndex,
                                    List<GreetRequest> greets) {
        if (behavior == null || profile == null) {
            return false;
        }
        PersonalityBehavior.Decision decision;
        try {
            decision = behavior.decide(citizen, profile, now, moving, isFleeing(id),
                    combatMemories.get(id));
        } catch (RuntimeException e) {
            LOGGER.error("Personality decision failed for citizen {} ({})",
                    citizen.name(), id, e);
            return false;
        }
        if (decision == null) {
            return false;
        }
        LocalPerception.Threat recentThreat = behavior.recentThreat(id, now);
        if (recentThreat != null && autonomy != null) {
            autonomy.danger(id, (int) Math.floor(recentThreat.x()),
                    (int) Math.floor(recentThreat.y()), now);
        }
        Routines.Target escape = decision.escape();
        boolean pause = decision.pause();
        if (isFleeing(id)) {
            return pause || escape != null;
        }
        if (!pause && escape == null) {
            if (decision.greet() != null && greets != null && greeter != null
                    && !moving && isIdle(id)
                    && !relations.hostile(id, decision.greet().getUsername())
                    && !autoGreetingSuppressed(citizen, id, profile, now)) {
                greets.add(new GreetRequest(decision.greet(), id, citizen, profile));
                return true;
            }
            return false;
        }
        reportRecoveryDanger(id, now);
        if (auto) {
            stopAutonomous(id, "personality threat", now, false);
        }
        interruptRoutine(id);
        if (escape != null) {
            Citizen latest = index.get(id);
            if (latest != null && Autonomy.loadedAt(escape.x(), escape.y(), latest.z())
                    && autonomousCount() < autonomy.maxPaths()
                    && startRoute(latest, escape, Gait.RUN, true)) {
                if (autonomousCount() >= autonomy.maxPaths()) {
                    autonomy.started(plan, candidateIndex);
                }
            }
        }
        return true;
    }

    private boolean startRoute(Citizen citizen, Routines.Target target, Gait gait,
                               boolean flee) {
        if (autonomous == null || (flee && fleeing == null)) {
            return false;
        }
        Navigator navigator;
        boolean useApproach = !activities.real(CitizenActivity.OPEN_DOOR);
        try {
            if (useApproach) {
                navigator = Navigator.approach(citizen, target.x(), target.y(), gait);
                if (navigator == null && sameTile(citizen, target) && !target.approach()) {
                    // Already on a regular move target: rotate without planning a door route.
                    navigator = Navigator.face(citizen.angle());
                }
            } else {
                if (target.approach() && sameTile(citizen, target)) {
                    return false;
                }
                navigator = Navigator.autonomous(citizen, target.x(), target.y(), gait);
            }
        } catch (RuntimeException e) {
            LOGGER.error("Failed to start {} navigation for citizen {}",
                    flee ? "escape" : "autonomous", citizen.name(), e);
            return false;
        }
        if (navigator == null) {
            return false;
        }
        UUID id = citizen.id();
        arms.cancel(id, nowMillis());
        cancelPassage(navigations.get(id), id, flee ? "escape" : "replacement");
        navigations.put(id, navigator);
        approaching.remove(id);
        autonomous.add(id);
        if (flee) {
            fleeing.add(id);
        }
        return true;
    }

    private static boolean sameTile(Citizen citizen, Routines.Target target) {
        return (int) Math.floor(citizen.x()) == target.x()
                && (int) Math.floor(citizen.y()) == target.y();
    }

    private void deliverGreets(List<GreetRequest> requests, long now) {
        BiPredicate<IsoPlayer, Citizen> callback = greeter;
        if (callback == null || requests == null) {
            return;
        }
        for (GreetRequest request : requests) {
            if (request == null || request.player() == null || request.id() == null) {
                continue;
            }
            Citizen target;
            Personalities.Profile currentProfile;
            synchronized (this) {
                if (closed || !replication.active(request.id()) || !isIdle(request.id())) {
                    continue;
                }
                if (autonomy == null || autonomy.paused(request.id(), nowMillis())) {
                    continue;
                }
                target = index.get(request.id());
                if (target != request.citizen()) {
                    continue;
                }
                currentProfile = profile(target);
                if (currentProfile != request.profile()) {
                    continue;
                }
            }
            boolean accepted;
            try {
                accepted = callback.test(request.player(), target);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to greet citizen {} ({})", target.name(), target.id(), e);
                continue;
            }
            if (!accepted) {
                continue;
            }
            synchronized (this) {
                if (closed || !isIdle(request.id())) {
                    continue;
                }
                Citizen latest = index.get(request.id());
                if (latest != request.citizen() || profile(latest) != currentProfile) {
                    continue;
                }
                if (autonomy == null || autonomy.paused(request.id(), nowMillis())) {
                    continue;
                }
                if (behavior == null) {
                    continue;
                }
                try {
                    behavior.greeted(request.id(), now, currentProfile);
                } catch (RuntimeException e) {
                    LOGGER.error("Failed to record greeting for citizen {}", request.id(), e);
                }
            }
        }
    }

    private boolean profileCurrent(UUID id, Citizen expected, Personalities.Profile profile) {
        if (closed || id == null || expected == null) {
            return false;
        }
        Citizen current = index.get(id);
        if (current != expected) {
            return false;
        }
        return sameProfile(profile(current), profile);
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
        insertTemporaryGroup(group, now);
    }

    /**
     * Inserts a validated temporary population group and registers it with autonomy.
     *
     * @param group already validated temporary citizens to insert
     * @param now   current time in milliseconds
     */
    synchronized void insertTemporaryGroup(List<Citizen> group, long now) {
        if (closed || autonomy == null || !autonomy.populationEnabled()
                || group == null || group.isEmpty()) {
            return;
        }
        List<Citizen> inserted = new ArrayList<>(group.size());
        try {
            for (Citizen citizen : group) {
                if (citizen == null
                        || (citizen.mortal() && !temporaryMortalityAllowed())) {
                    rollbackTemporary(inserted);
                    return;
                }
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
            forgetAuxiliary(citizen.id());
        }
    }

    private boolean validTemporaryGroup(List<Citizen> group) {
        if (autonomy == null || group == null || group.isEmpty() || group.size() > 4) {
            return false;
        }
        Set<UUID> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        boolean allowTemporaryMortality = temporaryMortalityAllowed();
        for (Citizen citizen : group) {
            if (citizen == null || citizen.id() == null || citizen.name() == null
                    || !Citizen.validName(citizen.name())
                    || (citizen.mortal() && !allowTemporaryMortality)) {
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
        }
        return autonomy.hiddenGroup(group);
    }

    private Navigator beginCome(Citizen citizen, int targetX, int targetY) {
        return beginNavigation(citizen, targetX, targetY, false);
    }

    private Navigator beginNavigation(Citizen citizen, int targetX, int targetY,
                                      boolean approach) {
        try {
            Navigator navigator = approach
                    ? Navigator.approach(citizen, targetX, targetY, null)
                    : Navigator.come(citizen, targetX, targetY);
            if (navigator == null) {
                return null;
            }
            UUID id = citizen.id();
            boolean wasAuto = untrack(id);
            followers.remove(id);
            stopActivityInternal(id);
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

    private boolean temporaryMortalityAllowed() {
        return autonomy != null && autonomy.temporaryMortalityAllowed();
    }

    private boolean automaticEligible(UUID id) {
        if (autonomy == null || id == null) {
            return false;
        }
        return isTemporary(id) ? autonomy.populationEnabled() : autonomy.routinesEnabled();
    }

    private boolean automaticStrike(Citizen citizen, UUID id, SurvivalRules.Combat combat,
                                    long now) {
        if (!readyToStrike(combatMemories.get(id), now)) {
            return true;
        }
        List<UUID> group = autonomy == null || combat == null || !combat.selfDefense()
                || !autonomy.survivalEnabled() ? List.of() : autonomy.members(id);
        boolean struck;
        try {
            struck = combatActions.automatic(citizen, combat, now, group);
        } catch (RuntimeException e) {
            LOGGER.error("Automatic combat failed for citizen {} ({})",
                    citizen.name(), id, e);
            return false;
        }
        if (struck) {
            strikeSucceeded(id, now, combat);
            return true;
        }
        return holdWeapon(citizen, now);
    }

    private boolean holdWeapon(Citizen citizen, long now) {
        UUID id = citizen.id();
        CombatVisual target = arms.pending(id, now);
        if (target == null) {
            if (arms.busy(id) && combatActions.waitingForScan(id, now)) {
                return true;
            }
            arms.cancel(id, now);
            return false;
        }
        if (isAutonomous(id)) {
            stopAutonomous(id, "aiming", now, false);
        }
        if (followers.contains(id)) {
            cancelFollowerNavigation(id, "aiming", now);
        }
        Citizen facing = target.face(citizen);
        boolean turned = !facing.equals(citizen);
        if (turned) {
            index.put(facing);
            markDirty(facing);
        }
        if (turned || arms.changed(id)) {
            replication.motion(facing, 0f, now);
        }
        return true;
    }

    private void prepareRecoveryChange(UUID id, long now) {
        if (isAutonomous(id)) {
            stopAutonomous(id, "healing", now, false);
        }
        interruptRoutine(id);
    }

    private SurvivalRules effectiveRules(Personalities.Profile profile) {
        SurvivalRules rules = profile == null ? null : profile.rules();
        return rules == null ? globalRules : rules;
    }

    private boolean freshCombatMemory(UUID id, long now) {
        CombatMemory memory = combatMemories.get(id);
        if (memory == null) {
            return false;
        }
        if (!memory.expired(now)) {
            return true;
        }
        combatMemories.remove(id);
        return false;
    }

    private boolean danger(UUID id, Citizen npc, int safeRadius, long now) {
        if (combatActions == null) {
            return false;
        }
        try {
            return combatActions.danger(npc, safeRadius, now);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to evaluate combat danger for citizen {}", id, e);
            return true;
        }
    }

    private void startRecoveryRoute(UUID id, Routines.Target target, long now,
                                    Autonomy.Plan plan, int candidateIndex) {
        if (autonomy == null || target == null || id == null || closed) {
            return;
        }
        if (followers.contains(id) || approaching.contains(id)
                || (navigations.containsKey(id) && !isAutonomous(id))) {
            return;
        }
        if (isClimbing(id)) {
            return;
        }
        if (autonomousCount() >= autonomy.maxPaths()) {
            return;
        }
        Citizen latest = index.get(id);
        if (latest == null || !latest.mortal() || !replication.active(id)) {
            return;
        }
        if (!Autonomy.loadedAt(target.x(), target.y(), latest.z())) {
            return;
        }
        if (isAutonomous(id)) {
            stopAutonomous(id, "healing", now, false);
        }
        interruptRoutine(id);
        if (!startRoute(latest, target, Gait.RUN, false)) {
            return;
        }
        if (recoveryRoutes != null) {
            recoveryRoutes.add(id);
        }
        if (autonomousCount() >= autonomy.maxPaths()) {
            autonomy.started(plan, candidateIndex);
        }
    }

    private boolean strikeInProgress(UUID id, long now) {
        return combatActions != null && combatActions.animating(id, now);
    }

    private void tickShoves(long now) {
        if (pendingShoves.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, Long>> iterator = pendingShoves.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Long> entry = iterator.next();
            if (now < entry.getValue()) {
                continue;
            }
            UUID id = entry.getKey();
            iterator.remove();
            Citizen citizen = index.get(id);
            if (citizen == null || !strikeInProgress(id, now) || !replication.active(id)
                    || isClimbing(id) || navigations.containsKey(id)) {
                continue;
            }
            try {
                int sent = CombatVisual.shove(replication, citizen);
                LOGGER.debug("Citizen {} played unarmed shove, observers={}", citizen.name(), sent);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to send unarmed shove for citizen {}", id, e);
            }
        }
    }

    private void strikeSucceeded(UUID id, long now, SurvivalRules.Combat rules) {
        if (closed || id == null || rules == null) {
            return;
        }
        arms.cancel(id, now);
        CombatVisual visual = combatActions.takeVisual(id);
        Citizen source = index.get(id);
        if (source == null || !replication.active(id) || isClimbing(id)) {
            return;
        }
        if (isAutonomous(id)) {
            stopAutonomous(id, "combat", now, false);
        }
        if (followers.contains(id)) {
            cancelFollowerNavigation(id, "combat", now);
        }
        interruptRoutine(id);
        cancelRecovery(id);
        int sent = 0;
        try {
            if (visual != null) {
                Citizen facing = visual.face(source);
                index.put(facing);
                markDirty(facing);
                replication.motion(facing, 0f, now);
                if (automaticEligible(id)) {
                    WorldNoises.strike(facing, visual.strike().ranged());
                }
                int hold = CombatVisual.holdMillis(source.health(), rules.retreatHealth(),
                        rules.cooldownMillis());
                sent = visual.send(replication, facing, () -> {
                    if (hold > 0) {
                        pendingShoves.put(id, now + CombatVisual.shoveDelay(hold, combatMemories.get(id), now));
                    }
                });
                LOGGER.debug("Citizen {} struck toward ({}, {}) at {} rad, observers={}, time={}",
                        source.name(), visual.x(), visual.y(), facing.angle(), sent, now);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to send combat animation for citizen {}", id, e);
        }
        if (sent == 0) {
            combatActions.releasePose(id);
            CitizenActivity fallback = combatActions.lastRanged(id)
                    ? CitizenActivity.SHOUT : CitizenActivity.STOP_GESTURE;
            int duration = CombatVisual.holdMillis(source.health(), rules.retreatHealth(),
                    rules.cooldownMillis());
            if (duration > 0) {
                try {
                    replication.play(id, fallback, duration, now);
                } catch (RuntimeException e) {
                    LOGGER.warn("Failed to play fallback combat gesture for citizen {}", id, e);
                }
            }
        }
        Citizen snapshot = index.get(id);
        if (snapshot == null) {
            snapshot = source;
        }
        queueEvent(CitizensEvents.ATTACKED, snapshot);
    }

    private void cancelRecovery(UUID id) {
        if (recovery == null || id == null) {
            return;
        }
        boolean wasTreating = false;
        try {
            wasTreating = recovery.treating(id);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to inspect recovery for citizen {}", id, e);
        }
        try {
            recovery.cancel(id);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to cancel recovery for citizen {}", id, e);
        }
        if (wasTreating && replication.performing(id)) {
            try {
                replication.stopActivity(id);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to stop recovery activity for citizen {}", id, e);
            }
        }
    }

    private void hurtRecovery(UUID id, long now) {
        if (recovery == null || id == null) {
            return;
        }
        try {
            recovery.hurt(id, now);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to record recovery hurt for citizen {}", id, e);
        }
    }

    private void forgetAuxiliary(UUID id) {
        arms.forget(id);
        watches.remove(id);
        simulatedActivities.remove(id);
        pendingShoves.remove(id);
        if (id == null) {
            return;
        }
        if (recovery != null) {
            try {
                recovery.forget(id);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to forget recovery state for citizen {}", id, e);
            }
        }
        if (combatActions != null) {
            try {
                combatActions.forget(id);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to forget combat action state for citizen {}", id, e);
            }
        }
    }

    private boolean untrack(UUID id) {
        interceptions.remove(id);
        runningSounds.remove(id);
        boolean removed = autonomous != null && autonomous.remove(id);
        if (removed) {
            autonomy.clearGroupRoute(id);
        }
        if (fleeing != null && id != null) {
            fleeing.remove(id);
        }
        if (recoveryRoutes != null && id != null) {
            recoveryRoutes.remove(id);
        }
        return removed;
    }

    private boolean isAutonomous(UUID id) {
        return autonomous != null && autonomous.contains(id);
    }

    private int autonomousCount() {
        return autonomous == null ? 0 : autonomous.size();
    }

    private static List<AutoOutcome> addOutcome(List<AutoOutcome> outcomes, AutoOutcome outcome) {
        List<AutoOutcome> target = outcomes == null ? new ArrayList<>() : outcomes;
        target.add(outcome);
        return target;
    }

    private void stopActivityInternal(UUID id) {
        if (id == null) {
            return;
        }
        cancelRecovery(id);
        stopActivityAnimation(id);
    }

    private void stopActivityAnimation(UUID id) {
        arms.cancel(id, nowMillis());
        simulatedActivities.remove(id);
        pendingShoves.remove(id);
        if (id == null) {
            return;
        }
        if (combatActions != null) {
            combatActions.releasePose(id);
        }
        try {
            replication.stopActivity(id);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to stop activity for citizen {}", id, e);
        }
    }

    private void tickFollowers(long now) {
        if (followers.empty()) {
            return;
        }
        List<UUID> due;
        try {
            due = followers.due(now);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to collect due followers", e);
            return;
        }
        if (due == null || due.isEmpty()) {
            return;
        }
        for (UUID id : due) {
            if (closed) {
                return;
            }
            if (id == null || !followers.contains(id)) {
                continue;
            }
            try {
                Citizen citizen = index.get(id);
                if (citizen == null || !replication.active(id)) {
                    removeFollowerNavigation(id, "follow end", now);
                    continue;
                }
                if (isClimbing(id) || strikeInProgress(id, now) || arms.busy(id)) {
                    continue;
                }
                Followers.Decision decision = followers.decide(citizen, now,
                        navigations.containsKey(id));
                if (decision == null || decision.kind() == null) {
                    continue;
                }
                switch (decision.kind()) {
                    case END -> removeFollowerNavigation(id, "follow end", now);
                    case HOLD -> cancelFollowerNavigation(id, "follow hold", now);
                    case KEEP -> {
                    }
                    case MOVE -> moveFollower(citizen, id, decision, now);
                    default -> {
                    }
                }
            } catch (RuntimeException e) {
                LOGGER.error("Failed to update follower {}", id, e);
            }
        }
    }

    private void removeFollowerNavigation(UUID id, String reason, long now) {
        if (id == null) {
            return;
        }
        followers.remove(id);
        cancelFollowerNavigation(id, reason, now);
    }

    private void cancelFollowerNavigation(UUID id, String reason, long now) {
        Navigator navigation = navigations.remove(id);
        if (navigation == null) {
            return;
        }
        cancelPassage(navigation, id, reason);
        Citizen citizen = index.get(id);
        if (citizen != null && replication.active(id)) {
            try {
                replication.motion(citizen, 0f, now);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to stop follower motion for citizen {}", id, e);
            }
        }
    }

    private void moveFollower(Citizen citizen, UUID id, Followers.Decision decision, long now) {
        Navigator navigator;
        try {
            navigator = Navigator.approach(citizen, decision.x(), decision.y(), null);
        } catch (RuntimeException e) {
            followers.failed(id, now);
            LOGGER.error("Failed to start follow navigation for citizen {} ({})",
                    citizen.name(), id, e);
            return;
        }
        if (navigator == null) {
            followers.failed(id, now);
            return;
        }
        approaching.remove(id);
        untrack(id);
        stopActivityInternal(id);
        cancelPassage(navigations.get(id), id, "follow");
        navigations.put(id, navigator);
    }

    private Personalities.Profile profile(Citizen npc) {
        if (npc == null) {
            return null;
        }
        boolean allowWeighted = autonomy != null
                && (autonomy.routinesEnabled() || autonomy.temporary(npc.id()));
        try {
            return personalities.resolve(npc, allowWeighted);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to resolve personality for citizen {} ({})",
                    npc.name(), npc.id(), e);
            return null;
        }
    }

    private static boolean sameProfile(Personalities.Profile first,
                                       Personalities.Profile second) {
        return first == second;
    }

    private boolean isIdle(UUID id) {
        return id != null && !navigations.containsKey(id) && !approaching.contains(id)
                && !isAutonomous(id) && !isFleeing(id) && !followers.contains(id)
                && !replication.performing(id) && !strikeInProgress(id, nowMillis());
    }

    private void persistPersonalityChange(Citizen citizen) {
        if (isTemporary(citizen.id())) {
            return;
        }
        markDirty(citizen);
        requestFlush(nowMillis());
    }

    private void behaviorForget(UUID id) {
        relations.forget(id);
        if (behavior == null || id == null) {
            return;
        }
        try {
            behavior.forget(id);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to forget personality behavior for citizen {}", id, e);
        }
    }

    private void interruptRoutine(UUID id) {
        if (autonomy == null || id == null) {
            return;
        }
        try {
            autonomy.interrupt(id);
        } catch (RuntimeException e) {
            LOGGER.error("Failed to interrupt routine for citizen {}", id, e);
        }
    }

    private boolean isFleeing(UUID id) {
        return fleeing != null && id != null && fleeing.contains(id);
    }

    private boolean isRecoveryRoute(UUID id) {
        return recoveryRoutes != null && id != null && recoveryRoutes.contains(id);
    }

    private boolean isManualNavigation(UUID id) {
        if (id == null) {
            return false;
        }
        if (approaching.contains(id) || followers.contains(id)) {
            return true;
        }
        return navigations.containsKey(id) && !isAutonomous(id);
    }

    private boolean isClimbing(UUID id) {
        Navigator navigator = navigations.get(id);
        return navigator != null && navigator.climbing() != null;
    }

    private static int readDamage(ConfigurationNode root, String key, int fallback) {
        if (root == null) {
            return fallback;
        }
        try {
            ConfigurationNode node = root.node("survival", key);
            if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
                return fallback;
            }
            Object raw = node.raw();
            if (!(raw instanceof Number number)) {
                return fallback;
            }
            double value = number.doubleValue();
            if (!Double.isFinite(value) || value != Math.floor(value)
                    || value < MIN_SURVIVAL_DAMAGE || value > MAX_SURVIVAL_DAMAGE) {
                return fallback;
            }
            return (int) value;
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to read survival.{}; using default {}", key, fallback, e);
            return fallback;
        }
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

    private record CommandOutcome(String message, boolean success) {
    }

    private record GreetRequest(IsoPlayer player, UUID id, Citizen citizen,
                                Personalities.Profile profile) {
    }

    private static long nowMillis() {
        return System.nanoTime() / 1_000_000L;
    }

    private static String formatLocation(Citizen citizen) {
        return String.format(Locale.ROOT, "(%.2f, %.2f, %d)",
                citizen.x(), citizen.y(), citizen.z());
    }
}
