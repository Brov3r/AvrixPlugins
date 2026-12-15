package io.github.brov3r.citizens.npc;

import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import zombie.CombatManager;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;

import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Records recent player aggressors against player leaders that currently have citizen followers.
 * <p>
 * Instances subscribe to the server-confirmed vanilla {@code OnWeaponHitXp} event and only record
 * hits between distinct real online alive connected players after confirming that the victim is
 * the exact player followed by a subscribed citizen and that PvP combat is allowed. Entries are
 * kept for ten seconds, are bounded, reference both players weakly, and are revalidated before an
 * aggressor is reported. The class never inspects weapons or items, changes the game world, or
 * schedules background work.
 */
final class LeaderDefense {

    /** Time in milliseconds during which a recorded aggressor remains fresh. */
    static final long TTL_MILLIS = 10_000L;

    /** Maximum number of simultaneous leader aggressor records. */
    static final int MAX_ENTRIES = 64;

    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final Followers followers;
    private final Store<IsoPlayer> store = new Store<>();

    /**
     * Creates defense tracking for current followers and registers its hit listener.
     *
     * @param followers follower subscriptions used to confirm current leader identities
     * @throws NullPointerException if followers is null
     */
    LeaderDefense(Followers followers) {
        this.followers = Objects.requireNonNull(followers, "followers");
        EventManager.register(this, this);
    }

    /**
     * Unregisters the hit listener and discards all recorded aggressors.
     */
    void close() {
        EventManager.unregisterAll(this);
        store.clear();
    }

    /**
     * Records a recent aggressor for a leader from a confirmed weapon hit event.
     *
     * @param source event attacker argument
     * @param unused event weapon argument, ignored
     * @param victim event hit target argument
     * @param value event damage argument
     * @param count event count argument
     */
    @SubscribeEvent("OnWeaponHitXp")
    private void onHit(Object source, Object unused, Object victim, Object value, Object count) {
        if (followers.empty()) {
            return;
        }
        if (!(source instanceof IsoPlayer attacker) || !(victim instanceof IsoPlayer leader)
                || attacker == leader) {
            return;
        }
        if (!isConfirmedDamage(value) || !isConfirmedCount(count)) {
            return;
        }
        if (!followers.leads(leader)) {
            return;
        }
        UdpConnection attackerConnection = liveConnection(attacker);
        if (attackerConnection == null) {
            return;
        }
        UdpConnection leaderConnection = liveConnection(leader);
        if (leaderConnection == null) {
            return;
        }
        if (!CombatManager.checkPVP(attacker, leader, false)) {
            return;
        }
        long now = System.nanoTime() / NANOS_PER_MILLI;
        store.record(leader, leaderConnection.getConnectedGUID(), leader.getOnlineID(),
                attacker, attackerConnection.getConnectedGUID(), attacker.getOnlineID(), now);
    }

    /**
     * Resolves a recently recorded aggressor for a leader after revalidating both player identities.
     * <p>
     * Returns null when no fresh record exists, the leader or aggressor is no longer the same
     * alive connected player on the recorded connection and online identifier, PvP combat is no
     * longer allowed, or the record has exceeded its time-to-live.
     *
     * @param leader current leader player, may be null
     * @param now current monotonic time in milliseconds
     * @return validated aggressor player, or null when absent or expired
     */
    IsoPlayer aggressor(IsoPlayer leader, long now) {
        if (leader == null) {
            return null;
        }
        UdpConnection leaderConnection = liveConnection(leader);
        if (leaderConnection == null) {
            return null;
        }
        Snapshot<IsoPlayer> snapshot = store.lookup(leader, leaderConnection.getConnectedGUID(),
                leader.getOnlineID(), now);
        if (snapshot == null) {
            return null;
        }
        IsoPlayer aggressor = snapshot.player();
        if (aggressor.getOnlineID() != snapshot.onlineId()) {
            return null;
        }
        UdpConnection aggressorConnection = liveConnection(aggressor);
        if (aggressorConnection == null
                || aggressorConnection.getConnectedGUID() != snapshot.connectionGuid()) {
            return null;
        }
        if (!CombatManager.checkPVP(aggressor, leader, false)) {
            return null;
        }
        return aggressor;
    }

    /**
     * Checks whether a hit damage argument is a positive finite number.
     *
     * @param value event damage argument, may be null
     * @return true when value is a positive finite number
     */
    static boolean isConfirmedDamage(Object value) {
        if (!(value instanceof Number number)) {
            return false;
        }
        double damage = number.doubleValue();
        return Double.isFinite(damage) && damage > 0.0;
    }

    /**
     * Checks whether the hit count argument matches the confirmed single-hit value.
     *
     * @param count event count argument, may be null
     * @return true when count is numerically equal to one
     */
    static boolean isConfirmedCount(Object count) {
        return count instanceof Number number && number.doubleValue() == 1.0;
    }

    /**
     * Checks whether a recorded observation is still within the time-to-live.
     * <p>
     * Timestamps that are equal to or earlier than the observation do not expire the record, and
     * elapsed time exactly at {@link #TTL_MILLIS} is considered expired.
     *
     * @param recordedAtMillis observation time in milliseconds
     * @param nowMillis current time in milliseconds
     * @return true when the record has not reached the time-to-live
     */
    static boolean isFresh(long recordedAtMillis, long nowMillis) {
        if (nowMillis <= recordedAtMillis) {
            return true;
        }
        long elapsed = nowMillis - recordedAtMillis;
        return elapsed >= 0 && elapsed < TTL_MILLIS;
    }

    private static UdpConnection liveConnection(IsoPlayer player) {
        if (player == null || player.isAnimal() || player.isDead() || !player.isAlive()) {
            return null;
        }
        return Followers.activeConnection(player);
    }

    /**
     * Immutable view of a stored aggressor record.
     *
     * @param <T> player reference type
     * @param player aggressor player reference
     * @param connectionGuid exact connection GUID of the aggressor
     * @param onlineId online identifier of the aggressor
     * @param recordedAtMillis observation time in milliseconds
     */
    record Snapshot<T>(T player, long connectionGuid, short onlineId, long recordedAtMillis) {
    }

    /**
     * Bounded weak-reference storage for recent aggressor observations keyed by leader identity.
     *
     * @param <T> player reference type stored by the table
     */
    static final class Store<T> {

        private final Map<Key, Entry<T>> entries = new LinkedHashMap<>();

        /**
         * Records or replaces the aggressor for a leader connection identity.
         *
         * @param leader leader player reference, may be null
         * @param leaderGuid exact connection GUID of the leader at observation time
         * @param leaderOnlineId online identifier of the leader at observation time
         * @param aggressor aggressor player reference, may be null
         * @param aggressorGuid exact connection GUID of the aggressor at observation time
         * @param aggressorOnlineId online identifier of the aggressor at observation time
         * @param now observation time in milliseconds
         * @return true when the record was stored
         */
        synchronized boolean record(T leader, long leaderGuid, short leaderOnlineId,
                                    T aggressor, long aggressorGuid, short aggressorOnlineId,
                                    long now) {
            if (leader == null || aggressor == null || leader == aggressor) {
                return false;
            }
            prune(now);
            Key key = new Key(leaderGuid, leaderOnlineId);
            entries.remove(key);
            if (entries.size() >= MAX_ENTRIES) {
                Iterator<Map.Entry<Key, Entry<T>>> iterator = entries.entrySet().iterator();
                if (iterator.hasNext()) {
                    iterator.next();
                    iterator.remove();
                }
            }
            entries.put(key, new Entry<>(new WeakReference<>(leader), new WeakReference<>(aggressor),
                    aggressorGuid, aggressorOnlineId, now));
            return true;
        }

        /**
         * Finds a fresh record for the exact leader identity and connection identifier.
         *
         * @param leader expected leader player reference, may be null
         * @param leaderGuid expected leader connection GUID
         * @param leaderOnlineId expected leader online identifier
         * @param now current time in milliseconds
         * @return immutable snapshot of the fresh aggressor record, or null when absent
         */
        synchronized Snapshot<T> lookup(T leader, long leaderGuid, short leaderOnlineId, long now) {
            if (leader == null) {
                return null;
            }
            prune(now);
            Key key = new Key(leaderGuid, leaderOnlineId);
            Entry<T> entry = entries.get(key);
            if (entry == null) {
                return null;
            }
            if (entry.leader.get() != leader) {
                entries.remove(key);
                return null;
            }
            T aggressor = entry.aggressor.get();
            if (aggressor == null || aggressor == leader) {
                entries.remove(key);
                return null;
            }
            return new Snapshot<>(aggressor, entry.aggressorGuid, entry.aggressorOnlineId,
                    entry.recordedAtMillis);
        }

        /**
         * Removes every stored record.
         */
        synchronized void clear() {
            entries.clear();
        }

        /**
         * Returns the number of currently stored records without applying expiry.
         *
         * @return stored record count
         */
        synchronized int size() {
            return entries.size();
        }

        private void prune(long now) {
            Iterator<Map.Entry<Key, Entry<T>>> iterator = entries.entrySet().iterator();
            while (iterator.hasNext()) {
                Entry<T> entry = iterator.next().getValue();
                if (entry.leader.get() == null || !isFresh(entry.recordedAtMillis, now)) {
                    iterator.remove();
                }
            }
        }

        private record Key(long connectionGuid, short onlineId) {
        }

        private static final class Entry<T> {
            private final WeakReference<T> leader;
            private final WeakReference<T> aggressor;
            private final long aggressorGuid;
            private final short aggressorOnlineId;
            private final long recordedAtMillis;

            private Entry(WeakReference<T> leader, WeakReference<T> aggressor, long aggressorGuid,
                          short aggressorOnlineId, long recordedAtMillis) {
                this.leader = leader;
                this.aggressor = aggressor;
                this.aggressorGuid = aggressorGuid;
                this.aggressorOnlineId = aggressorOnlineId;
                this.recordedAtMillis = recordedAtMillis;
            }
        }
    }
}
