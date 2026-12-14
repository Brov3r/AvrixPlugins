package com.avrix.api.regions;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.scheduler.ScheduledTask;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.utils.PlayerLookupUtils;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.IsoPlayer;
import zombie.core.Core;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;

/**
 * Publishes region lifecycle notices and tracks when online players enter or leave registered regions.
 *
 * <p>One shared repeating game-tick task drains queued lifecycle changes and samples the players of every
 * owner that currently has regions. The task starts with the first queued change and is cancelled once the
 * registry has no owners and no presence is tracked.</p>
 *
 * <p>The tracker never calls the registry or the event manager while holding its lock. A caller that holds
 * the registry lock may therefore queue a change, and a listener may register, replace or remove regions
 * while events are published; the next tick reconciles the result.</p>
 *
 * <p>Every lifecycle change and presence transition carries the session marker of the owner lifetime that
 * produced it. Closing an owner invalidates its marker, so a change queued before the close is never
 * published, even when the same plugin registers regions again. Ordinary changes keep the marker.</p>
 *
 * <p>Presence is keyed by plugin and player identity and by world and region identifier. A player whose
 * position did not change is not sampled again until the owning plugin changes its regions or the roster
 * changes, and replacing a region definition never makes its members leave and re-enter. Owners that stop
 * having regions are reconciled once: every tracked member receives one leave event with the last known
 * region definition, after which the owner is forgotten. While no listener observes enter or leave events,
 * the tracker keeps no presence at all.</p>
 */
final class RegionTracker {

    private static final Logger LOGGER = LoggerFactory.getLogger(RegionTracker.class);
    private static final Duration SAMPLE_INTERVAL = Duration.ofMillis(100);
    private static final Object TASK_OWNER = new Object();
    private static final Object LOCK = new Object();

    private static final IdentityHashMap<PluginData, OwnerState> OWNERS = new IdentityHashMap<>();
    private static final IdentityHashMap<PluginData, TrackedPresence> PRESENCES = new IdentityHashMap<>();
    private static final ArrayDeque<Lifecycle> QUEUE = new ArrayDeque<>();

    private static volatile Roster roster;
    private static ScheduledTask task;
    private static long lastGeneration;

    /**
     * Prevents instantiation of the tracker utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private RegionTracker() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Queues a synthetic region lifecycle change for publication on the next game tick.
     * <p>
     * This overload is notification-only and never marks the owner as active, so the owner is forgotten
     * once the queued change was published. Registries use {@link #changed(PluginData, Region, Region,
     * boolean)} and supply the real state.
     *
     * @param owner  plugin that owns the changed region
     * @param before previous definition, or {@code null} when the region was created
     * @param after  replacement definition, or {@code null} when the region was removed
     * @throws NullPointerException if {@code owner} is null
     */
    static void changed(PluginData owner, Region before, Region after) {
        changed(owner, before, after, false);
    }

    /**
     * Queues a region lifecycle change and records whether the owner still has regions.
     * <p>
     * The method is thread safe and returns without calling the registry or any listener, so the caller
     * may hold the registry lock. The active flag comes from the registry after it updated its index, so
     * pruning never depends on the slightly older {@link Regions#owners()} snapshot. A change without a
     * previous and a replacement definition is ignored, and so is a replacement that is equal to the
     * previous definition. Every change keeps the session marker of the current owner lifetime, so a
     * later close invalidates it.
     *
     * @param owner  plugin that owns the changed region
     * @param before previous definition, or {@code null} when the region was created
     * @param after  replacement definition, or {@code null} when the region was removed
     * @param active whether the owner has at least one region after this change
     * @throws NullPointerException if {@code owner} is null
     */
    static void changed(PluginData owner, Region before, Region after, boolean active) {
        Objects.requireNonNull(owner, "owner");
        if (before == null && after == null) {
            return;
        }
        if (before != null && before.equals(after)) {
            return;
        }
        synchronized (LOCK) {
            OwnerState state = OWNERS.get(owner);
            Object session = state == null ? new Object() : state.session();
            OWNERS.put(owner, new OwnerState(session, ++lastGeneration, active));
            QUEUE.addLast(new Lifecycle(owner, session, before, after));
            startTask();
        }
    }

    /**
     * Forgets the presence of a plugin and drops its queued lifecycle changes without publishing events.
     * The session marker of the owner is invalidated, so changes and presence transitions that were
     * already taken for publication are not delivered either.
     *
     * @param owner plugin that is unloaded
     * @throws NullPointerException if {@code owner} is null
     */
    static void close(PluginData owner) {
        Objects.requireNonNull(owner, "owner");
        synchronized (LOCK) {
            OWNERS.remove(owner);
            PRESENCES.remove(owner);
            QUEUE.removeIf(change -> change.owner() == owner);
            if (OWNERS.isEmpty()) {
                // The last owner is gone, so the cached roster must not retain every player.
                roster = null;
            }
        }
    }

    /**
     * Samples the given players in the given world and publishes the resulting enter and leave events.
     * <p>
     * The method is meant for the game tick and for tests that inject a deterministic roster. Owners that
     * no longer have regions are reconciled in the same pass, so removing the last region of a plugin
     * reports one leave per tracked member. Every player position is read once, regardless of the number
     * of owners.
     *
     * @param world   name of the world that the player positions belong to
     * @param players online players, possibly empty
     * @throws NullPointerException     if {@code world} or {@code players} is null
     * @throws IllegalArgumentException if {@code world} is blank
     */
    static void sample(String world, List<IsoPlayer> players) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(players, "players");
        List<Positioned> positioned = new ArrayList<>(players.size());
        for (IsoPlayer player : players) {
            if (player != null) {
                positioned.add(new Positioned(player, player.getX(), player.getY(), player.getZ()));
            }
        }
        samplePositioned(world, positioned);
    }

    /**
     * Samples pre-captured player positions in the given world and publishes the resulting enter and leave
     * events. This is the shared sample core used by {@link #sample(String, List)} and by benchmarks that
     * capture the roster once.
     *
     * @param world      name of the world that the positions belong to
     * @param positioned captured player positions, possibly empty
     * @throws NullPointerException     if {@code world} or {@code positioned} is null
     * @throws IllegalArgumentException if {@code world} is blank
     */
    static void samplePositioned(String world, List<Positioned> positioned) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(positioned, "positioned");
        if (world.isBlank()) {
            throw new IllegalArgumentException("world cannot be blank");
        }
        Roster currentRoster = canonicalRoster(world, positioned);
        List<PluginData> owners = Regions.owners();
        if (!owners.isEmpty()) {
            List<PresenceChange> changes = new ArrayList<>();
            for (PluginData owner : owners) {
                sampleOwner(owner, currentRoster, changes);
            }
            publishPresence(changes);
            // A listener may have registered or removed regions while events were published.
            owners = Regions.owners();
        }
        publishPresence(dropInactivePresence(identitySet(owners)));
        pruneSessions();
    }

    /**
     * Runs one game-tick pass: publishes queued lifecycle changes and samples the online players.
     */
    static void tick() {
        try {
            publishLifecycle();
            sampleOnlinePlayers();
        } finally {
            stopIfIdle();
        }
    }

    /**
     * Returns the roster of this pass, reusing the previous instance when its players, positions and world
     * are still identical. Reusing the instance lets every owner detect an unchanged roster in constant
     * time, while new or replaced players always produce a new instance.
     */
    private static Roster canonicalRoster(String world, List<Positioned> positioned) {
        Roster previous = roster;
        if (previous != null && previous.matches(world, positioned)) {
            return previous;
        }
        Roster created = new Roster(world, List.copyOf(positioned));
        roster = created;
        return created;
    }

    private static void publishLifecycle() {
        List<Lifecycle> changes;
        synchronized (LOCK) {
            if (QUEUE.isEmpty()) {
                return;
            }
            changes = new ArrayList<>(QUEUE);
            QUEUE.clear();
        }
        for (Lifecycle change : changes) {
            if (!isCurrent(change.owner(), change.session())) {
                continue;
            }
            if (change.before() == null) {
                EventManager.publish(AvrixEvents.REGION_CREATED, change.owner(), change.after());
            } else if (change.after() == null) {
                EventManager.publish(AvrixEvents.REGION_REMOVED, change.owner(), change.before());
            } else {
                EventManager.publish(AvrixEvents.REGION_CHANGED, change.owner(), change.before(), change.after());
            }
        }
    }

    private static void sampleOnlinePlayers() {
        if (!EventManager.hasListeners(AvrixEvents.REGION_ENTER)
                && !EventManager.hasListeners(AvrixEvents.REGION_LEAVE)) {
            // Nobody observes membership, so do not keep stale player and region references.
            forgetPresence();
            return;
        }
        String world = Core.gameSaveWorld();
        if (world == null || world.isBlank()) {
            return;
        }
        sample(world, PlayerLookupUtils.getOnlinePlayers());
    }

    private static void sampleOwner(PluginData owner, Roster roster, List<PresenceChange> changes) {
        OwnerState state;
        TrackedPresence previous;
        synchronized (LOCK) {
            state = OWNERS.get(owner);
            if (state == null) {
                // The owner was closed between the owner snapshot and this pass. Do not recreate its state.
                return;
            }
            previous = PRESENCES.get(owner);
        }
        long generation = state.generation();
        Object session = state.session();
        if (previous != null && previous.generation() == generation && previous.roster() == roster) {
            // The roster instance is canonical, so an identical instance means unchanged players,
            // positions and world; the stored membership is therefore still exact.
            return;
        }

        String world = roster.world();
        List<Positioned> positioned = roster.players();
        boolean sameGeneration = previous != null && previous.generation() == generation;
        Map<IsoPlayer, Presence> current = new IdentityHashMap<>(Math.max(16, positioned.size()));
        List<PresenceChange> transitions = new ArrayList<>();

        for (Positioned sample : positioned) {
            IsoPlayer player = sample.player();
            Presence before = previous == null ? null : previous.entries().get(player);
            if (before != null && sameGeneration
                    && before.matches(world, sample.x(), sample.y(), sample.z())) {
                current.put(player, before);
                continue;
            }
            Map<String, Region> members = membership(owner, world, sample.x(), sample.y(), sample.z());
            current.put(player, new Presence(world, sample.x(), sample.y(), sample.z(), members));
            if (before == null) {
                addChanges(owner, session, player, members, true, transitions);
            } else if (!before.world().equals(world)) {
                addChanges(owner, session, player, before.members(), false, transitions);
                addChanges(owner, session, player, members, true, transitions);
            } else {
                diff(owner, session, player, before.members(), members, transitions);
            }
        }

        if (previous != null) {
            for (Map.Entry<IsoPlayer, Presence> entry : previous.entries().entrySet()) {
                if (!current.containsKey(entry.getKey())) {
                    addChanges(owner, session, entry.getKey(), entry.getValue().members(), false, transitions);
                }
            }
        }

        TrackedPresence tracked = new TrackedPresence(generation, roster,
                Collections.unmodifiableMap(current));
        synchronized (LOCK) {
            OwnerState committed = OWNERS.get(owner);
            if (committed == null || committed.session() != session || committed.generation() != generation) {
                // The owner was closed, reopened or changed while sampling; the next tick recomputes it.
                return;
            }
            PRESENCES.put(owner, tracked);
        }
        changes.addAll(transitions);
    }

    private static Map<String, Region> membership(PluginData owner, String world, float x, float y, float z) {
        List<Region> regions = Regions.at(owner, world, x, y, z);
        if (regions.isEmpty()) {
            return Map.of();
        }
        if (regions.size() == 1) {
            Region region = regions.getFirst();
            return Map.of(region.id(), region);
        }
        Map<String, Region> members = new HashMap<>(Math.max(4, regions.size() * 2));
        for (Region region : regions) {
            members.put(region.id(), region);
        }
        return Collections.unmodifiableMap(members);
    }

    private static void diff(PluginData owner, Object session, IsoPlayer player, Map<String, Region> before,
                             Map<String, Region> after, List<PresenceChange> changes) {
        for (Map.Entry<String, Region> entry : before.entrySet()) {
            if (!after.containsKey(entry.getKey())) {
                changes.add(new PresenceChange(owner, session, entry.getValue(), player, false));
            }
        }
        for (Map.Entry<String, Region> entry : after.entrySet()) {
            if (!before.containsKey(entry.getKey())) {
                changes.add(new PresenceChange(owner, session, entry.getValue(), player, true));
            }
        }
    }

    private static void addChanges(PluginData owner, Object session, IsoPlayer player,
                                   Map<String, Region> members, boolean enter,
                                   List<PresenceChange> changes) {
        for (Region region : members.values()) {
            changes.add(new PresenceChange(owner, session, region, player, enter));
        }
    }

    private static void publishPresence(List<PresenceChange> changes) {
        for (PresenceChange change : changes) {
            if (!isCurrent(change.owner(), change.session())) {
                continue;
            }
            EventManager.publish(change.enter() ? AvrixEvents.REGION_ENTER : AvrixEvents.REGION_LEAVE,
                    change.owner(), change.region(), change.player());
        }
    }

    /**
     * Removes the presence of every owner that no longer has regions and returns one leave per tracked
     * member. Sessions are kept until the leaves were published, so the transitions stay valid.
     * Runs outside the tracker lock except for the state mutation.
     */
    private static List<PresenceChange> dropInactivePresence(Set<PluginData> active) {
        List<PresenceChange> leaves = new ArrayList<>();
        synchronized (LOCK) {
            List<PluginData> inactive = new ArrayList<>();
            for (PluginData owner : PRESENCES.keySet()) {
                if (!active.contains(owner)) {
                    inactive.add(owner);
                }
            }
            for (PluginData owner : inactive) {
                TrackedPresence presence = PRESENCES.remove(owner);
                OwnerState state = OWNERS.get(owner);
                if (presence == null || state == null) {
                    continue;
                }
                for (Map.Entry<IsoPlayer, Presence> entry : presence.entries().entrySet()) {
                    for (Region region : entry.getValue().members().values()) {
                        leaves.add(new PresenceChange(owner, state.session(), region, entry.getKey(), false));
                    }
                }
            }
        }
        return leaves;
    }

    private static void forgetPresence() {
        synchronized (LOCK) {
            PRESENCES.clear();
        }
        // No listener observes membership, so the roster cache must not retain player references.
        roster = null;
        pruneSessions();
    }

    /**
     * Forgets sessions of owners that cannot publish anything anymore. Only the state supplied by the
     * registry at each change is inspected, so a stale {@link Regions#owners()} snapshot can never remove
     * an owner that has just registered regions. Sessions are kept while a lifecycle change is queued and
     * while presence is tracked, so the last leave of an owner is still delivered.
     */
    private static void pruneSessions() {
        synchronized (LOCK) {
            if (!QUEUE.isEmpty()) {
                // A queued lifecycle change keeps its owner open until the next tick publishes it.
                return;
            }
            Iterator<Map.Entry<PluginData, OwnerState>> owners = OWNERS.entrySet().iterator();
            while (owners.hasNext()) {
                Map.Entry<PluginData, OwnerState> entry = owners.next();
                if (!entry.getValue().active() && !PRESENCES.containsKey(entry.getKey())) {
                    owners.remove();
                }
            }
        }
    }

    private static Set<PluginData> identitySet(List<PluginData> owners) {
        Set<PluginData> active = Collections.newSetFromMap(new IdentityHashMap<>());
        active.addAll(owners);
        return active;
    }

    private static boolean isCurrent(PluginData owner, Object session) {
        synchronized (LOCK) {
            OwnerState state = OWNERS.get(owner);
            return state != null && state.session() == session;
        }
    }

    private static void startTask() {
        if (task != null) {
            return;
        }
        try {
            task = Scheduler.get().runRepeatingOnTick(TASK_OWNER, Duration.ZERO, SAMPLE_INTERVAL,
                    RegionTracker::tick);
        } catch (RejectedExecutionException exception) {
            LOGGER.debug("Could not start region tracking during scheduler shutdown", exception);
        }
    }

    private static void stopIfIdle() {
        ScheduledTask idle;
        synchronized (LOCK) {
            if (!QUEUE.isEmpty() || !PRESENCES.isEmpty() || hasActiveOwnerLocked()) {
                return;
            }
            OWNERS.clear();
            roster = null;
            idle = task;
            task = null;
        }
        if (idle != null) {
            idle.cancel();
        }
    }

    private static boolean hasActiveOwnerLocked() {
        for (OwnerState state : OWNERS.values()) {
            if (state.active()) {
                return true;
            }
        }
        return false;
    }

    /**
     * One queued registration, update or removal of a region together with the owner session that
     * produced it.
     */
    private record Lifecycle(PluginData owner, Object session, Region before, Region after) {
    }

    /**
     * One computed transition of a player between the regions of a plugin together with the owner
     * session that produced it.
     */
    private record PresenceChange(PluginData owner, Object session, Region region, IsoPlayer player,
                                  boolean enter) {
    }

    /**
     * One player position captured once for the whole sample pass.
     */
    record Positioned(IsoPlayer player, float x, float y, float z) {
    }

    /**
     * The session marker, last generation and region availability of one owner lifetime.
     */
    private record OwnerState(Object session, long generation, boolean active) {
    }

    /**
     * The roster of one sample pass: its world and captured positions.
     */
    private record Roster(String world, List<Positioned> players) {

        private boolean matches(String currentWorld, List<Positioned> current) {
            if (!world.equals(currentWorld) || players.size() != current.size()) {
                return false;
            }
            for (int index = 0; index < players.size(); index++) {
                Positioned left = players.get(index);
                Positioned right = current.get(index);
                if (left.player() != right.player()
                        || Float.compare(left.x(), right.x()) != 0
                        || Float.compare(left.y(), right.y()) != 0
                        || Float.compare(left.z(), right.z()) != 0) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * The membership of every player of one owner, built for one generation and one roster.
     */
    private record TrackedPresence(long generation, Roster roster, Map<IsoPlayer, Presence> entries) {
    }

    /**
     * The last sampled position and region membership of one player for one plugin.
     */
    private record Presence(String world, float x, float y, float z, Map<String, Region> members) {

        private boolean matches(String currentWorld, float currentX, float currentY, float currentZ) {
            return Float.compare(x, currentX) == 0
                    && Float.compare(y, currentY) == 0
                    && Float.compare(z, currentZ) == 0
                    && world.equals(currentWorld);
        }
    }
}
