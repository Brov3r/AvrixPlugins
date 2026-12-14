package io.github.brov3r.citizens.npc;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import zombie.characters.IsoZombie;
import zombie.network.NetworkVariables;

/**
 * Bounded continuity tracking for accepted zombie Attack episodes.
 *
 * <p>Only zombies with an accepted citizen attack are retained. Applied packet transitions reset
 * the episode on any non-Attack state or target change without requiring a service lookup for
 * unrelated zombies. Entries are keyed by zombie online identifier, bounded by count and expire
 * after the bounded state lifetime unless refreshed by continued Attack snapshots.
 */
public final class ZombieAttackEpisodes {

    private static final Object LOCK = new Object();
    private static final LinkedHashMap<Short, Episode> EPISODES = new LinkedHashMap<>();

    /**
     * Prevents instantiation of the static episode helper.
     *
     * @throws UnsupportedOperationException always
     */
    private ZombieAttackEpisodes() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Observes one applied zombie packet and resets a tracked episode on non-Attack state or target change.
     *
     * @param zombie zombie whose packet state was applied
     * @param state newly applied zombie state
     * @param targetId newly applied target identifier, may be negative when no target is present
     * @param now current time in milliseconds
     */
    public static void observePacket(IsoZombie zombie, NetworkVariables.ZombieState state,
                                     short targetId, long now) {
        if (zombie == null || state == null) {
            return;
        }
        observePacket(zombie.getOnlineID(), zombie.getID(), state, targetId, now);
    }

    /**
     * Checks whether the current continuous Attack episode already accepted a hit.
     *
     * @param zombie zombie whose attack is being validated
     * @param targetId target identifier of the current Attack snapshot
     * @param now current time in milliseconds
     * @return true when the same tracked episode already accepted one hit
     */
    public static boolean isAcceptedEpisode(IsoZombie zombie, short targetId, long now) {
        return zombie != null
                && isAcceptedEpisode(zombie.getOnlineID(), zombie.getID(), targetId, now);
    }

    /**
     * Records the first accepted hit of a continuous Attack episode for one zombie and target.
     *
     * @param zombie zombie whose attack was accepted
     * @param targetId target identifier of the accepted Attack snapshot
     * @param citizenId identifier of the damaged citizen
     * @param now current time in milliseconds
     */
    public static void recordAccepted(IsoZombie zombie, short targetId, UUID citizenId, long now) {
        if (zombie == null) {
            return;
        }
        recordAccepted(zombie.getOnlineID(), zombie.getID(), targetId, citizenId, now);
    }

    static void observePacket(short zombieId, int instanceId, NetworkVariables.ZombieState state,
                              short targetId, long now) {
        if (!ZombieEncounterRules.isValidZombieId(zombieId)) {
            return;
        }
        synchronized (LOCK) {
            Episode episode = EPISODES.get(zombieId);
            if (episode == null) {
                return;
            }
            if (episode.zombieInstanceId != instanceId
                    || !ZombieEncounterRules.isStateLive(now, episode.observedAt)
                    || state != NetworkVariables.ZombieState.Attack
                    || episode.targetId != targetId) {
                EPISODES.remove(zombieId);
                return;
            }
            EPISODES.put(zombieId, new Episode(episode.zombieInstanceId, episode.targetId,
                    episode.citizenId, now));
        }
    }

    static boolean isAcceptedEpisode(short zombieId, int instanceId, short targetId, long now) {
        if (!ZombieEncounterRules.isValidZombieId(zombieId)) {
            return false;
        }
        synchronized (LOCK) {
            Episode episode = EPISODES.get(zombieId);
            if (episode == null) {
                return false;
            }
            if (episode.zombieInstanceId != instanceId
                    || episode.targetId != targetId
                    || !ZombieEncounterRules.isStateLive(now, episode.observedAt)) {
                EPISODES.remove(zombieId);
                return false;
            }
            return true;
        }
    }

    static void recordAccepted(short zombieId, int instanceId, short targetId, UUID citizenId, long now) {
        if (!ZombieEncounterRules.isValidZombieId(zombieId) || targetId < 0 || citizenId == null) {
            return;
        }
        synchronized (LOCK) {
            if (!EPISODES.containsKey(zombieId)
                    && EPISODES.size() >= ZombieEncounterRules.MAX_TRACKED_ZOMBIES) {
                EPISODES.sequencedKeySet().removeFirst();
            }
            EPISODES.put(zombieId, new Episode(instanceId, targetId, citizenId, now));
        }
    }

    static void forgetCitizen(UUID citizenId) {
        if (citizenId == null) {
            return;
        }
        synchronized (LOCK) {
            Iterator<Map.Entry<Short, Episode>> iterator = EPISODES.entrySet().iterator();
            while (iterator.hasNext()) {
                if (citizenId.equals(iterator.next().getValue().citizenId)) {
                    iterator.remove();
                }
            }
        }
    }

    static int trackedCount() {
        synchronized (LOCK) {
            return EPISODES.size();
        }
    }

    static void clear() {
        synchronized (LOCK) {
            EPISODES.clear();
        }
    }

    private record Episode(int zombieInstanceId, short targetId, UUID citizenId, long observedAt) {
    }
}
