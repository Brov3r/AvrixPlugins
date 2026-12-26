package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.CitizenActivity;
import io.github.brov3r.citizens.movement.Gait;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;
import zombie.characters.IsoPlayer;
import zombie.core.math.PZMath;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.LosUtil;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.network.GameServer;
import zombie.network.ServerMap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Optional temporary wanderers that exist only in memory and are spawned in hidden groups.
 * <p>
 * The population settings are read from {@code root.population}. Proposals never modify the
 * citizen index; accepted groups are tracked by identifier until they are forgotten or reported
 * as expired. Expiration never modifies the index either and only reports a whole group when it
 * has no nearby real players or its lifetime has elapsed and every member is geometrically hidden
 * from all real player slots.
 */
final class Wanderers {

    private static final Logger LOGGER = LoggerFactory.getLogger(Wanderers.class);

    private static final int PLAYER_SLOTS = 4;
    private static final int OBSERVER_RADIUS = 40;
    private static final int MAX_NAME_LENGTH = 24;
    private static final int DEFAULT_MAX_CITIZENS = 12;
    private static final int DEFAULT_GROUP_SIZE = 3;
    private static final int MIN_GROUP_SIZE = 1;
    private static final int MAX_GROUP_SIZE = 4;
    private static final int MAX_MAX_CITIZENS = 1000;
    private static final int DEFAULT_MIN_RADIUS = 24;
    private static final int DEFAULT_MAX_RADIUS = 32;
    private static final int MAX_RADIUS_LIMIT = 38;
    private static final int MIN_RADIUS_LIMIT = 1;
    private static final int DEFAULT_INTERVAL_SECONDS = 20;
    private static final int MAX_INTERVAL_SECONDS = 3600;
    private static final int DEFAULT_LIFETIME_SECONDS = 600;
    private static final int MAX_LIFETIME_SECONDS = 86400;
    private static final int DEFAULT_ATTEMPTS = 4;
    private static final int MAX_ATTEMPTS = 32;
    private static final String DEFAULT_NAME_PREFIX = "Wanderer";
    private static final long TARGET_INTERVAL_MILLIS = 8000L;
    private static final int TARGET_MIN_RADIUS = 4;
    private static final int TARGET_MAX_RADIUS = 12;
    private static final int TARGET_ATTEMPTS = 4;
    private static final List<String> DEFAULT_CLOTHING =
            List.of("Base.Tshirt_WhiteTINT", "Base.Trousers_Denim");
    private static final int[][] MEMBER_OFFSETS = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}};

    private final Settings settings;
    private final SurvivalOptions survivalOptions;
    private final SurvivalGoals survival;
    private final CombatGear gear;
    private final Random random = new Random();
    private final Map<UUID, Group> groupsById = new HashMap<>();
    private final Set<String> freeRoamNames = new LinkedHashSet<>();
    private final Map<UUID, SurvivalGoals.GroupState> soloGoals = new HashMap<>();
    private final Set<Group> groups = new LinkedHashSet<>();
    private boolean attempted;
    private long lastAttemptMillis;
    private long nameSequence;

    /**
     * Creates wanderer state from the population configuration section.
     *
     * @param root configuration root containing the {@code population} section
     * @throws NullPointerException if root is null
     */
    Wanderers(ConfigurationNode root) {
        this(root, new GameGoalWorld(Boolean.TRUE.equals(root.node("activities", "allowDoors").raw()),
                Routines.loadSettings(root).radius()));
    }

    /**
     * Creates wanderer state using an explicit loaded-world view for autonomous goals.
     *
     * @param root configuration root containing the {@code population} section
     * @param world loaded-world view used by survival goals
     * @throws NullPointerException if root or world is null
     */
    Wanderers(ConfigurationNode root, GoalWorld world) {
        Objects.requireNonNull(world, "world");
        this.settings = loadSettings(root);
        this.gear = CombatGear.load(root);
        this.survivalOptions = SurvivalOptions.parse(root);
        this.survival = new SurvivalGoals(survivalOptions, world);
        if (Routines.configured(root)) {
            for (ConfigurationNode entry : root.node("autonomy", "freeRoam").childrenList()) {
                if (entry.raw() instanceof String name && !name.isBlank()) {
                    freeRoamNames.add(name.strip().toLowerCase(Locale.ROOT));
                }
            }
        }
    }

    boolean freeRoam(Citizen citizen) {
        return freeRoamNames.contains(citizen.name().toLowerCase(Locale.ROOT));
    }

    /**
     * Checks whether the population section enables temporary wanderers.
     *
     * @param root configuration root containing the {@code population} section
     * @return true only when {@code population.enabled} is strictly a boolean true
     * @throws NullPointerException if root is null
     */
    static boolean configured(ConfigurationNode root) {
        Objects.requireNonNull(root, "root");
        return Routines.readBoolean(root.node("population").node("enabled"), false);
    }

    /**
     * Parses population settings from the configuration root.
     *
     * @param root configuration root containing the {@code population} section
     * @return immutable parsed and bounded population settings
     * @throws NullPointerException if root is null
     */
    static Settings loadSettings(ConfigurationNode root) {
        Objects.requireNonNull(root, "root");
        ConfigurationNode population = root.node("population");
        boolean enabled = Routines.readBoolean(population.node("enabled"), false);
        int maxCitizens = readClampedInt(population.node("maxCitizens"),
                DEFAULT_MAX_CITIZENS, 0, MAX_MAX_CITIZENS);
        int groupSize = readClampedInt(population.node("groupSize"),
                DEFAULT_GROUP_SIZE, MIN_GROUP_SIZE, MAX_GROUP_SIZE);
        int maxRadius = readClampedInt(population.node("maxRadius"),
                DEFAULT_MAX_RADIUS, MIN_RADIUS_LIMIT, MAX_RADIUS_LIMIT);
        int minRadius = readClampedInt(population.node("minRadius"),
                Math.min(DEFAULT_MIN_RADIUS, maxRadius), MIN_RADIUS_LIMIT, maxRadius);
        int intervalSeconds = readClampedInt(population.node("intervalSeconds"),
                DEFAULT_INTERVAL_SECONDS, 1, MAX_INTERVAL_SECONDS);
        int lifetimeSeconds = readClampedInt(population.node("lifetimeSeconds"),
                DEFAULT_LIFETIME_SECONDS, 1, MAX_LIFETIME_SECONDS);
        int attempts = readClampedInt(population.node("attempts"),
                DEFAULT_ATTEMPTS, 1, MAX_ATTEMPTS);
        String namePrefix = readNamePrefix(population.node("namePrefix"));
        boolean mortal = Routines.readBoolean(population.node("mortal"), false);
        boolean zombieVisible = Routines.readBoolean(population.node("zombieVisible"), false);
        return new Settings(enabled, maxCitizens, groupSize, minRadius, maxRadius,
                intervalSeconds * 1000L, lifetimeSeconds * 1000L, attempts, namePrefix,
                mortal, zombieVisible);
    }

    /**
     * Checks whether temporary wanderer generation is enabled.
     *
     * @return true when wanderers may be proposed, false otherwise
     */
    boolean enabled() {
        return settings.enabled();
    }

    /**
     * Checks whether generated temporary citizens are configured as mortal.
     *
     * @return true only when {@code population.mortal} is strictly a boolean true
     */
    boolean mortal() {
        return settings.mortal();
    }

    /**
     * Proposes at most one new group without modifying the citizen index.
     * <p>
     * Proposals are rate limited by the configured interval, respect the tracked temporary
     * population cap, and place the entire group on loaded free floor tiles hidden from every real
     * player slot. Every group member receives the configured combat gear, default clothing and
     * configured mortality and zombie visibility, both false by default.
     *
     * @param nowMillis current time in milliseconds
     * @param index citizen index used for occupancy and uniqueness checks
     * @return immutable proposed group of one to four citizens, or an empty list
     * @throws NullPointerException if index is null
     */
    synchronized List<Citizen> propose(long nowMillis, CitizenIndex index) {
        Objects.requireNonNull(index, "index");
        if (!settings.enabled()) {
            return List.of();
        }
        if (attempted && nowMillis - lastAttemptMillis < settings.intervalMillis()) {
            return List.of();
        }
        attempted = true;
        lastAttemptMillis = nowMillis;

        int groupLimit = groupLimit();
        if (groupLimit <= 0) {
            return List.of();
        }
        int groupSize = random.nextInt(groupLimit) + 1;
        List<IsoPlayer> players = realPlayers();
        List<IsoPlayer> anchors = finitePlayers(players);
        if (anchors.isEmpty()) {
            return List.of();
        }
        for (int attempt = 0; attempt < settings.attempts(); attempt++) {
            IsoPlayer anchor = anchors.get(random.nextInt(anchors.size()));
            int floor = tile(anchor.getZ());
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = settings.minRadius()
                    + random.nextDouble() * (settings.maxRadius() - settings.minRadius());
            int centerX = tile(anchor.getX() + Math.cos(angle) * distance);
            int centerY = tile(anchor.getY() + Math.sin(angle) * distance);
            double actualDistance = Math.hypot(centerX + 0.5 - anchor.getX(),
                    centerY + 0.5 - anchor.getY());
            if (actualDistance < settings.minRadius()
                    || actualDistance > settings.maxRadius()) {
                continue;
            }
            List<int[]> cells = new ArrayList<>(groupSize);
            for (int i = 0; i < groupSize; i++) {
                int[] offset = MEMBER_OFFSETS[i % MEMBER_OFFSETS.length];
                cells.add(new int[]{centerX + offset[0], centerY + offset[1]});
            }
            if (!validGroup(cells, floor, index, players)) {
                continue;
            }
            return buildGroup(cells, floor, anchor, index);
        }
        return List.of();
    }

    /**
     * Computes the maximum size of a new group allowed by the tracked population cap.
     *
     * @return allowed new group size between zero and the configured group size
     */
    synchronized int groupLimit() {
        int remaining = settings.maxCitizens() - groupsById.size();
        return Math.max(0, Math.min(settings.groupSize(), remaining));
    }

    /**
     * Remembers a group that was inserted into the citizen index.
     *
     * @param group accepted citizens of one group
     * @param nowMillis time when the group was accepted
     */
    synchronized void accepted(List<Citizen> group, long nowMillis) {
        if (group == null || group.isEmpty()) {
            return;
        }
        List<UUID> ids = new ArrayList<>(group.size());
        for (Citizen citizen : group) {
            if (citizen == null || ids.contains(citizen.id())) {
                continue;
            }
            forgetInternal(citizen.id());
            ids.add(citizen.id());
        }
        if (ids.isEmpty()) {
            return;
        }
        Group tracked = new Group(ids, nowMillis);
        groups.add(tracked);
        for (UUID id : ids) {
            groupsById.put(id, tracked);
        }
    }

    /**
     * Checks whether a citizen identifier belongs to a tracked temporary group.
     *
     * @param id citizen identifier, may be null
     * @return true when the identifier is tracked as a temporary wanderer
     */
    synchronized boolean contains(UUID id) {
        return id != null && groupsById.containsKey(id);
    }

    /**
     * Snapshots tracked citizen identifiers in stable group and member order.
     * <p>
     * Only identifiers still tracked by this instance are included. The predicate filters the
     * snapshot without changing tracking state.
     *
     * @param active predicate selecting identifiers to include
     * @return immutable list of active tracked identifiers, possibly empty
     * @throws NullPointerException if active is null
     */
    synchronized List<UUID> activeIds(Predicate<UUID> active) {
        Objects.requireNonNull(active, "active");
        if (groups.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = new ArrayList<>();
        for (Group group : groups) {
            for (UUID id : group.ids) {
                if (groupsById.get(id) == group && active.test(id)) {
                    ids.add(id);
                }
            }
        }
        return List.copyOf(ids);
    }

    /**
     * Forgets a temporary citizen identifier and removes an emptied group.
     *
     * @param id citizen identifier, may be null
     */
    synchronized void forget(UUID id) {
        survival.release(soloGoals.remove(id));
        forgetInternal(id);
    }

    /**
     * Lists identifiers of whole groups that may be removed without changing the index.
     * <p>
     * A group is reported only when it has no nearby real player or its lifetime has elapsed and
     * every indexed member is hidden from all real player slots. When the observer source is
     * available but has no real players, every group is reported. When the source is unavailable,
     * groups with indexed members are kept while completely missing groups are reported. Groups
     * remain tracked until their identifiers are forgotten by the caller.
     *
     * @param nowMillis current time in milliseconds
     * @param index citizen index providing current citizen positions
     * @return immutable list of identifiers to delete, possibly empty
     */
    synchronized List<UUID> expired(long nowMillis, CitizenIndex index) {
        if (index == null || groups.isEmpty()) {
            return List.of();
        }
        UdpEngine engine = GameServer.udpEngine;
        boolean observersAvailable = engine != null;
        List<IsoPlayer> players = realPlayers(engine);
        boolean observersEmpty = players.isEmpty();
        Predicate<Citizen> nearby = citizen -> anyPlayerWithin(players, citizen.x(),
                citizen.y(), OBSERVER_RADIUS);
        Predicate<Citizen> hidden = citizen -> hiddenAt(tile(citizen.x()),
                tile(citizen.y()), citizen.z(), players);
        List<Citizen> members = new ArrayList<>();
        List<UUID> expired = new ArrayList<>();
        for (Group group : groups) {
            members.clear();
            for (UUID id : group.ids) {
                Citizen citizen = index.get(id);
                if (citizen != null) {
                    members.add(citizen);
                }
            }
            if (groupExpires(nowMillis, group.acceptedAtMillis, settings.lifetimeMillis(),
                    members, observersAvailable, observersEmpty, nearby, hidden)) {
                expired.addAll(group.ids);
            }
        }
        return List.copyOf(expired);
    }

    /**
     * Checks whether a citizen position is hidden from every real player slot.
     * <p>
     * A position is hidden only when the line to every real player slot, including other floors,
     * is fully loaded and geometrically blocked. Clear lines, windows, open or closed doors and
     * indeterminate or unloaded paths do not count as hidden.
     *
     * @param npc citizen whose position is checked
     * @return true when the position is hidden from every real player slot
     */
    boolean hidden(Citizen npc) {
        if (npc == null) {
            return false;
        }
        return hiddenAt(tile(npc.x()), tile(npc.y()), npc.z(), realPlayers());
    }

    /**
     * Checks whether a non-empty group is fully hidden from every real player slot.
     * <p>
     * Uses one fresh snapshot of the real players for the whole group. The group is hidden only
     * when at least one real player slot exists and every member is hidden from all real player
     * slots. Null or empty groups are never hidden.
     *
     * @param group group members whose positions are checked
     * @return true when the group is non-empty, observers exist and every member is hidden
     */
    boolean hiddenGroup(List<Citizen> group) {
        if (group == null || group.isEmpty()) {
            return false;
        }
        List<IsoPlayer> players = realPlayers();
        if (players.isEmpty()) {
            return false;
        }
        for (Citizen npc : group) {
            if (npc == null || !Float.isFinite(npc.x()) || !Float.isFinite(npc.y())) {
                return false;
            }
            if (!hiddenAt(tile(npc.x()), tile(npc.y()), npc.z(), players)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks whether any real player slot is horizontally within the given radius.
     * <p>
     * The vertical floor is ignored, matching replication range queries.
     *
     * @param npc citizen position to test, may be null
     * @param radius maximum horizontal Chebyshev distance in tiles
     * @return true when at least one real player slot is within the radius
     */
    static boolean nearby(Citizen npc, int radius) {
        if (npc == null || radius < 0) {
            return false;
        }
        return anyPlayerWithin(realPlayers(), npc.x(), npc.y(), radius);
    }

    static LocalRoutes travelArea(Citizen citizen, int radius) {
        IsoPlayer player = nearestPlayerWithin(realPlayers(), citizen.x(), citizen.y(), radius);
        if (player == null) {
            return (x, y) -> false;
        }
        double px = player.getX();
        double py = player.getY();
        // Navigation stops on a neighbor of the waypoint.
        int limit = Math.max(1, radius - 1);
        return (x, y) -> Math.abs(x + 0.5 - px) <= limit && Math.abs(y + 0.5 - py) <= limit;
    }

    /**
     * Checks whether autonomous survival goals are enabled for temporary wanderers.
     *
     * @return true when {@code population.survival.enabled} is not explicitly false
     */
    boolean survivalEnabled() {
        return survivalOptions.enabled();
    }

    void sampleSounds(long now) {
        survival.noises().sample(now);
    }

    /**
     * Selects the next survival goal for one tracked wanderer.
     *
     * @param npc active temporary wanderer requesting a goal
     * @param now current time in milliseconds
     * @param profile optional personality profile influencing behavior
     * @param index citizen index used for direct member lookups and bounded nearby queries
     * @param perform callback that starts one simulated activity and returns true when started
     * @return movement target, or null when resting, waiting, busy, disabled or untracked
     */
    synchronized Routines.Target goal(Citizen npc, long now, Personalities.Profile profile,
                                      CitizenIndex index, Predicate<CitizenActivity> perform) {
        if (!survivalEnabled() || npc == null || index == null) {
            return null;
        }
        Group group = groupsById.get(npc.id());
        if (group == null) {
            if (!freeRoam(npc)) {
                return null;
            }
            // Stored citizens never participate in population caps, expiry or hidden spawning.
            SurvivalGoals.GroupState state = soloGoals.computeIfAbsent(npc.id(),
                    ignored -> new SurvivalGoals.GroupState());
            return survival.goal(state, List.of(npc.id()), npc, now, profile, index, perform);
        }
        return survival.goal(group.survivalState, group.memberIds, npc, now, profile, index,
                perform);
    }

    synchronized void routeFailed(UUID id, Routines.Target target, long now) {
        SurvivalGoals.GroupState state = goalState(id);
        if (state != null && survivalEnabled()) {
            survival.routeFailed(state, target, now);
        }
    }

    synchronized SurvivalGoals.Facing warning(Citizen citizen, long now) {
        SurvivalGoals.GroupState state = goalState(citizen.id());
        if (state == null && freeRoam(citizen)) {
            state = soloGoals.computeIfAbsent(citizen.id(), ignored -> new SurvivalGoals.GroupState());
        }
        return state == null ? null : survival.warning(state, citizen, now);
    }

    synchronized void running(UUID id, long now, boolean retreat) {
        SurvivalGoals.GroupState state = goalState(id);
        if (state != null) {
            state.running(id, now, retreat);
        }
    }

    synchronized SurvivalGoals.Facing facing(UUID id) {
        SurvivalGoals.GroupState state = goalState(id);
        return state == null ? null : state.facing(id);
    }

    synchronized boolean continuing(UUID id) {
        SurvivalGoals.GroupState state = goalState(id);
        return state != null && state.continuing();
    }

    private SurvivalGoals.GroupState goalState(UUID id) {
        Group group = groupsById.get(id);
        return group == null ? soloGoals.get(id) : group.survivalState;
    }

    /**
     * Records a dangerous point in the memory of the citizen's tracked group.
     *
     * @param id identifier of a tracked citizen, may be null
     * @param x dangerous tile x coordinate
     * @param y dangerous tile y coordinate
     * @param now current time in milliseconds
     */
    synchronized void danger(UUID id, int x, int y, long now) {
        if (id == null || !survivalEnabled()) {
            return;
        }
        SurvivalGoals.GroupState state = goalState(id);
        if (state != null) {
            survival.recordDanger(state, x, y, now);
        }
    }

    /**
     * Checks whether two identifiers belong to the same tracked temporary group.
     *
     * @param a first citizen identifier, may be null
     * @param b second citizen identifier, may be null
     * @return true when both non-null identifiers belong to the same tracked group
     */
    synchronized boolean companions(UUID a, UUID b) {
        if (a == null || b == null) {
            return false;
        }
        Group group = groupsById.get(a);
        return group != null && group == groupsById.get(b);
    }

    /**
     * Returns the current members of the tracked group of a citizen without copying the snapshot.
     *
     * @param id citizen identifier, may be null
     * @return immutable current group member snapshot, or an empty list when untracked
     */
    synchronized List<UUID> members(UUID id) {
        if (id == null) {
            return List.of();
        }
        Group group = groupsById.get(id);
        return group == null ? List.of() : group.memberIds;
    }

    /**
     * Returns the current shared group destination with a small per-member offset.
     * <p>
     * The shared destination changes at most once per destination interval and is chosen near a
     * nearby real player on a loaded tile of the member's floor. Each member receives a small
     * offset from the shared destination, falling back to the loaded shared tile when an offset
     * tile is unloaded.
     *
     * @param npc temporary wanderer requesting its movement target
     * @param nowMillis current time in milliseconds
     * @return target tile of this member, or null when the member is not tracked or no loaded
     *         destination near a player is available
     */
    synchronized Routines.Target target(Citizen npc, long nowMillis) {
        if (npc == null) {
            return null;
        }
        Group group = groupsById.get(npc.id());
        if (group == null) {
            return null;
        }
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return null;
        }
        if (!group.hasTarget) {
            if (nowMillis < group.targetDueMillis) {
                return null;
            }
            if (!refreshTarget(group, npc, nowMillis)) {
                group.hasTarget = false;
                return null;
            }
        } else if (npc.z() != group.targetZ || nowMillis >= group.targetDueMillis
                || map.getGridSquare(group.targetX, group.targetY, group.targetZ) == null) {
            if (!refreshTarget(group, npc, nowMillis)) {
                group.hasTarget = false;
                return null;
            }
        }
        int index = group.ids.indexOf(npc.id());
        int[] offset = MEMBER_OFFSETS[Math.floorMod(index, MEMBER_OFFSETS.length)];
        int targetX = group.targetX + offset[0];
        int targetY = group.targetY + offset[1];
        if (map.getGridSquare(targetX, targetY, group.targetZ) == null) {
            targetX = group.targetX;
            targetY = group.targetY;
        }
        return new Routines.Target(targetX, targetY);
    }

    /**
     * Applies the expiration rule to one group.
     *
     * @param nowMillis current time in milliseconds
     * @param acceptedAtMillis time when the group was accepted
     * @param lifetimeMillis maximum group lifetime in milliseconds
     * @param playersNearby whether any real player slot is nearby
     * @param groupHidden whether every member is hidden from all real player slots
     * @return true when the group must be removed, false otherwise
     */
    static boolean shouldExpire(long nowMillis, long acceptedAtMillis, long lifetimeMillis,
                                boolean playersNearby, boolean groupHidden) {
        boolean due = !playersNearby || nowMillis - acceptedAtMillis >= lifetimeMillis;
        return due && groupHidden;
    }

    /**
     * Decides whether one tracked group expires from its indexed members and observer state.
     * <p>
     * When the observer source is unavailable, only a completely missing group expires. When the
     * source is available but has no real players, every group expires. Otherwise a young group
     * with a nearby member is kept without visibility checks, and due groups expire only when
     * every indexed member is hidden.
     *
     * @param nowMillis current time in milliseconds
     * @param acceptedAtMillis time when the group was accepted
     * @param lifetimeMillis maximum group lifetime in milliseconds
     * @param indexedMembers indexed members of the group; missing members are omitted
     * @param observersAvailable whether the observer source is available
     * @param observersEmpty whether the available observer source has no real players
     * @param nearby predicate testing whether a member has a nearby real player
     * @param hidden predicate testing whether a member is hidden from all real players
     * @return true when the whole group must be reported as expired
     * @throws NullPointerException if indexedMembers is null
     */
    static boolean groupExpires(long nowMillis, long acceptedAtMillis, long lifetimeMillis,
                                List<Citizen> indexedMembers, boolean observersAvailable,
                                boolean observersEmpty, Predicate<Citizen> nearby,
                                Predicate<Citizen> hidden) {
        Objects.requireNonNull(indexedMembers, "indexedMembers");
        if (!observersAvailable) {
            return indexedMembers.isEmpty();
        }
        if (observersEmpty) {
            return true;
        }
        Objects.requireNonNull(nearby, "nearby");
        Objects.requireNonNull(hidden, "hidden");
        boolean anyNearby = false;
        if (nowMillis - acceptedAtMillis < lifetimeMillis) {
            for (Citizen citizen : indexedMembers) {
                if (citizen != null && nearby.test(citizen)) {
                    anyNearby = true;
                    break;
                }
            }
            if (!shouldExpire(nowMillis, acceptedAtMillis, lifetimeMillis, anyNearby, true)) {
                return false;
            }
        }
        for (Citizen citizen : indexedMembers) {
            if (citizen != null && !hidden.test(citizen)) {
                return false;
            }
        }
        return shouldExpire(nowMillis, acceptedAtMillis, lifetimeMillis, anyNearby, true);
    }

    /**
     * Builds a unique valid citizen name from a prefix and sequence number.
     *
     * @param prefix valid name prefix
     * @param sequence unique positive or negative sequence number
     * @return valid citizen name of at most 24 code points
     */
    static String buildName(String prefix, long sequence) {
        String base = prefix == null ? "" : prefix;
        String suffix = Long.toString(sequence);
        int codePoints = base.codePointCount(0, base.length());
        while (codePoints > 0 && codePoints + suffix.length() > MAX_NAME_LENGTH) {
            codePoints--;
        }
        String trimmed = base.substring(0, base.offsetByCodePoints(0, codePoints));
        return trimmed + suffix;
    }

    private void forgetInternal(UUID id) {
        if (id == null) {
            return;
        }
        Group group = groupsById.remove(id);
        if (group == null) {
            return;
        }
        group.ids.remove(id);
        group.refreshMemberIds();
        if (group.ids.isEmpty()) {
            survival.release(group.survivalState);
            groups.remove(group);
        }
    }

    private boolean refreshTarget(Group group, Citizen npc, long nowMillis) {
        group.targetDueMillis = nowMillis + TARGET_INTERVAL_MILLIS;
        ServerMap map = ServerMap.instance;
        if (map == null) {
            return false;
        }
        IsoPlayer player = nearestPlayerWithin(realPlayers(), npc.x(), npc.y(), OBSERVER_RADIUS);
        if (player == null) {
            return false;
        }
        for (int attempt = 0; attempt < TARGET_ATTEMPTS; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = TARGET_MIN_RADIUS
                    + random.nextDouble() * (TARGET_MAX_RADIUS - TARGET_MIN_RADIUS);
            int x = tile(player.getX() + Math.cos(angle) * distance);
            int y = tile(player.getY() + Math.sin(angle) * distance);
            if (map.getGridSquare(x, y, npc.z()) != null) {
                group.targetX = x;
                group.targetY = y;
                group.targetZ = npc.z();
                group.hasTarget = true;
                return true;
            }
        }
        return false;
    }

    private List<Citizen> buildGroup(List<int[]> cells, int floor, IsoPlayer anchor,
                                     CitizenIndex index) {
        List<Citizen> group = new ArrayList<>(cells.size());
        for (int[] cell : cells) {
            UUID id;
            do {
                id = UUID.randomUUID();
            }
            while (contains(id) || index.get(id) != null);
            String name = nextName(index);
            float x = cell[0] + 0.5f;
            float y = cell[1] + 0.5f;
            float angle = (float) Math.atan2(anchor.getY() - y, anchor.getX() - x);
            if (!Float.isFinite(angle)) {
                angle = 0f;
            }
            boolean female = random.nextBoolean();
            String hand = gear.weapon(random.nextInt(100));
            group.add(new Citizen(id, name, female, DEFAULT_CLOTHING, hand,
                    x, y, floor, angle, Gait.WALK, settings.zombieVisible(),
                    settings.mortal(), Citizen.MAX_HEALTH, CombatGear.backup(hand)));
        }
        return List.copyOf(group);
    }

    private String nextName(CitizenIndex index) {
        while (true) {
            String name = buildName(settings.namePrefix(), ++nameSequence);
            if (index.named(name) == null) {
                return name;
            }
        }
    }

    private static boolean validGroup(List<int[]> cells, int floor, CitizenIndex index,
                                      List<IsoPlayer> players) {
        ServerMap map = ServerMap.instance;
        if (map == null || players == null || players.isEmpty()) {
            return false;
        }
        for (int[] cell : cells) {
            int x = cell[0];
            int y = cell[1];
            if (!safeCell(map, x, y, floor)) {
                return false;
            }
            if (occupied(index, x, y, floor)) {
                return false;
            }
            if (!anyPlayerWithin(players, x + 0.5, y + 0.5, OBSERVER_RADIUS)) {
                return false;
            }
            if (!hiddenAt(x, y, floor, players)) {
                return false;
            }
        }
        return true;
    }

    private static boolean occupied(CitizenIndex index, int x, int y, int floor) {
        for (Citizen existing : index.nearby(x + 0.5f, y + 0.5f, 1)) {
            if (existing.z() == floor) {
                return true;
            }
        }
        return false;
    }

    private static boolean safeCell(ServerMap map, int x, int y, int z) {
        IsoGridSquare square = map.getGridSquare(x, y, z);
        if (square == null || square.getZ() != z) {
            return false;
        }
        if (!square.hasFloor() || square.isSolid() || square.isSolidTrans()) {
            return false;
        }
        if (square.has(IsoObjectType.tree) || square.HasStairs()
                || square.hasSlopedSurface()) {
            return false;
        }
        if (square.isWaterSquare() || square.isVehicleIntersecting()) {
            return false;
        }
        return square.isFree(true);
    }

    private static boolean hiddenAt(int x, int y, int z, List<IsoPlayer> players) {
        ServerMap map = ServerMap.instance;
        if (map == null || map.getGridSquare(x, y, z) == null) {
            return false;
        }
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        if (cell == null || players == null) {
            return false;
        }
        for (IsoPlayer player : players) {
            if (player == null) {
                continue;
            }
            float px = player.getX();
            float py = player.getY();
            float pz = player.getZ();
            if (!Float.isFinite(px) || !Float.isFinite(py) || !Float.isFinite(pz)) {
                return false;
            }
            int tx = tile(px);
            int ty = tile(py);
            int tz = tile(pz);
            if (map.getGridSquare(tx, ty, tz) == null) {
                return false;
            }
            if (!lineLoaded(map, x, y, z, tx, ty, tz)) {
                return false;
            }
            LosUtil.TestResults result;
            try {
                result = LosUtil.lineClear(cell, x, y, z, tx, ty, tz, false);
            } catch (RuntimeException e) {
                LOGGER.debug("Unable to evaluate line of sight from ({},{},{}) to ({},{},{})",
                        x, y, z, tx, ty, tz, e);
                return false;
            }
            if (result != LosUtil.TestResults.Blocked) {
                return false;
            }
        }
        return true;
    }

    private static boolean lineLoaded(ServerMap map, int x0, int y0, int z0,
                                      int x1, int y1, int z1) {
        if (map == null) {
            return false;
        }
        if (z1 == z0 - 1) {
            IsoGridSquare target = map.getGridSquare(x1, y1, z1);
            if (target != null && target.HasElevatedFloor()) {
                z1 = z0;
            }
        }
        if (map.getGridSquare(x0, y0, z0) == null || map.getGridSquare(x1, y1, z1) == null) {
            return false;
        }
        int dy = y1 - y0;
        int dx = x1 - x0;
        int dz = z1 - z0;
        if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > Math.abs(dz)) {
            float m = (float) dy / dx;
            float m2 = (float) dz / dx;
            float t = 0.5f + y0;
            float t2 = 0.5f + z0;
            int step = dx < 0 ? -1 : 1;
            float m3 = m * step;
            float m4 = m2 * step;
            while (x0 != x1) {
                x0 += step;
                t += m3;
                t2 += m4;
                if (map.getGridSquare(x0, PZMath.fastfloor(t), PZMath.fastfloor(t2)) == null) {
                    return false;
                }
            }
        } else if (Math.abs(dy) >= Math.abs(dx) && Math.abs(dy) > Math.abs(dz)) {
            float m = (float) dx / dy;
            float m2 = (float) dz / dy;
            float t = 0.5f + x0;
            float t2 = 0.5f + z0;
            int step = dy < 0 ? -1 : 1;
            float m3 = m * step;
            float m4 = m2 * step;
            while (y0 != y1) {
                y0 += step;
                t += m3;
                t2 += m4;
                if (map.getGridSquare(PZMath.fastfloor(t), y0, PZMath.fastfloor(t2)) == null) {
                    return false;
                }
            }
        } else if (dz != 0) {
            float m = (float) dx / dz;
            float m2 = (float) dy / dz;
            float t = 0.5f + x0;
            float t2 = 0.5f + y0;
            int step = dz < 0 ? -1 : 1;
            float m3 = m * step;
            float m4 = m2 * step;
            while (z0 != z1) {
                z0 += step;
                t += m3;
                t2 += m4;
                if (map.getGridSquare(PZMath.fastfloor(t), PZMath.fastfloor(t2), z0) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean anyPlayerWithin(List<IsoPlayer> players, double x, double y,
                                           int radius) {
        if (players == null || radius < 0) {
            return false;
        }
        for (IsoPlayer player : players) {
            if (player == null) {
                continue;
            }
            float px = player.getX();
            float py = player.getY();
            if (!Float.isFinite(px) || !Float.isFinite(py)) {
                continue;
            }
            if (Math.abs((double) px - x) <= radius
                    && Math.abs((double) py - y) <= radius) {
                return true;
            }
        }
        return false;
    }

    private static IsoPlayer nearestPlayerWithin(List<IsoPlayer> players, float x, float y,
                                                 int radius) {
        IsoPlayer nearest = null;
        double best = Double.MAX_VALUE;
        for (IsoPlayer player : players) {
            if (player == null) {
                continue;
            }
            float px = player.getX();
            float py = player.getY();
            if (!Float.isFinite(px) || !Float.isFinite(py)) {
                continue;
            }
            double dx = Math.abs((double) px - x);
            double dy = Math.abs((double) py - y);
            if (dx > radius || dy > radius) {
                continue;
            }
            double distance = dx * dx + dy * dy;
            if (distance < best) {
                best = distance;
                nearest = player;
            }
        }
        return nearest;
    }

    private static List<IsoPlayer> realPlayers() {
        return realPlayers(GameServer.udpEngine);
    }

    private static List<IsoPlayer> realPlayers(UdpEngine engine) {
        if (engine == null) {
            return List.of();
        }
        List<IsoPlayer> players = new ArrayList<>();
        for (UdpConnection connection : new ArrayList<>(engine.connections)) {
            if (connection == null || !connection.isFullyConnected()) {
                continue;
            }
            if (engine.getActiveConnection(connection.getConnectedGUID()) != connection) {
                continue;
            }
            for (int slot = 0; slot < PLAYER_SLOTS; slot++) {
                IsoPlayer player = connection.getPlayerAt(slot);
                if (player != null) {
                    players.add(player);
                }
            }
        }
        return players;
    }

    private static List<IsoPlayer> finitePlayers(List<IsoPlayer> players) {
        List<IsoPlayer> result = new ArrayList<>();
        for (IsoPlayer player : players) {
            if (player != null && Float.isFinite(player.getX())
                    && Float.isFinite(player.getY()) && Float.isFinite(player.getZ())) {
                result.add(player);
            }
        }
        return result;
    }

    private static int readClampedInt(ConfigurationNode node, int fallback,
                                      int minimum, int maximum) {
        Long value = integralValue(node);
        if (value == null) {
            return fallback;
        }
        long clamped = Math.max(minimum, Math.min(maximum, value));
        return (int) clamped;
    }

    private static Long integralValue(ConfigurationNode node) {
        if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
            return null;
        }
        Object raw = node.raw();
        if (!(raw instanceof Number number)) {
            return null;
        }
        double numeric = number.doubleValue();
        if (!Double.isFinite(numeric) || numeric != Math.floor(numeric)) {
            return null;
        }
        return number.longValue();
    }

    private static String readNamePrefix(ConfigurationNode node) {
        if (node == null || node.virtual() || node.isNull() || node.isMap() || node.isList()) {
            return DEFAULT_NAME_PREFIX;
        }
        Object raw = node.raw();
        if (raw instanceof String value) {
            String trimmed = value.trim();
            if (Citizen.validName(trimmed)) {
                return trimmed;
            }
        }
        return DEFAULT_NAME_PREFIX;
    }

    private static int tile(double coordinate) {
        return (int) Math.floor(coordinate);
    }

    /**
     * Immutable parsed population settings.
     *
     * @param enabled whether temporary wanderer generation is enabled
     * @param maxCitizens maximum tracked temporary citizens
     * @param groupSize maximum random group size from 1 to 4
     * @param minRadius minimum spawn distance from a real player in tiles
     * @param maxRadius maximum spawn distance from a real player in tiles, at most 38
     * @param intervalMillis minimum interval between proposals in milliseconds
     * @param lifetimeMillis maximum lifetime of an accepted group in milliseconds
     * @param attempts maximum spawn placement attempts per proposal
     * @param namePrefix valid prefix used to build unique wanderer names
     * @param mortal whether generated temporary citizens can die, false by default
     * @param zombieVisible whether zombies can target generated temporary citizens, false by
     *                      default
     */
    record Settings(boolean enabled, int maxCitizens, int groupSize, int minRadius,
                    int maxRadius, long intervalMillis, long lifetimeMillis, int attempts,
                    String namePrefix, boolean mortal, boolean zombieVisible) {
        Settings {
            Objects.requireNonNull(namePrefix, "namePrefix");
        }
    }

    private static final class Group {
        private final List<UUID> ids;
        private final long acceptedAtMillis;
        private final SurvivalGoals.GroupState survivalState = new SurvivalGoals.GroupState();
        private List<UUID> memberIds;
        private int targetX;
        private int targetY;
        private int targetZ;
        private long targetDueMillis;
        private boolean hasTarget;

        private Group(List<UUID> ids, long acceptedAtMillis) {
            this.ids = new ArrayList<>(ids);
            this.memberIds = List.copyOf(ids);
            this.acceptedAtMillis = acceptedAtMillis;
        }

        private void refreshMemberIds() {
            this.memberIds = List.copyOf(ids);
        }
    }
}
