package io.github.brov3r.citizens.npc;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.WorldSoundManager;
import zombie.network.GameServer;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Short-lived observations of game sounds shared by nearby free-roaming citizens.
 * The game recycles sound objects, so only positions and intensity are retained.
 */
final class WorldNoises {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldNoises.class);
    private static final int CAPACITY = 32;
    private static final long MEMORY_MILLIS = 8_000L;
    private static final long SAMPLE_MILLIS = 250L;
    private static final int HEARING_RANGE = 24;
    private final Deque<Cue> recent = new ArrayDeque<>();
    private long nextSample;

    void sample(long now) {
        if (now < nextSample || !GameServer.server) {
            return;
        }
        nextSample = now + SAMPLE_MILLIS;
        try {
            List<WorldSoundManager.WorldSound> sounds = WorldSoundManager.instance.soundList;
            synchronized (sounds) {
                int start = Math.max(0, sounds.size() - CAPACITY);
                for (int i = start; i < sounds.size(); i++) {
                    WorldSoundManager.WorldSound sound = sounds.get(i);
                    if (sound == null || sound.repeating
                            || sound.volume <= 0 || sound.life <= 0 || sound.radius < 6) {
                        continue;
                    }
                    observe(sound.x, sound.y, sound.z, sound.radius,
                            sound.sourceIsZombie || sound.stresshumans || sound.radius >= 20, now);
                }
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to inspect nearby world sounds", e);
            nextSample = now + MEMORY_MILLIS;
        }
    }

    void observe(int x, int y, int z, int radius, boolean dangerous, long now) {
        recent.removeIf(cue -> cue.x == x && cue.y == y && cue.z == z
                && cue.dangerous == dangerous);
        if (recent.size() >= CAPACITY) {
            recent.removeLast();
        }
        recent.addFirst(new Cue(x, y, z, Math.min(HEARING_RANGE, radius), dangerous, now));
    }

    Cue heard(Citizen citizen, long now) {
        Cue best = null;
        double bestScore = 0;
        for (Cue cue : recent) {
            if (cue.z != citizen.z() || now < cue.time || now - cue.time >= MEMORY_MILLIS) {
                continue;
            }
            double distance = Math.hypot(citizen.x() - cue.x - 0.5, citizen.y() - cue.y - 0.5);
            if (distance > cue.radius || (distance <= 2 && !cue.dangerous)) {
                continue;
            }
            double score = (cue.dangerous ? 2 : 1) - distance / (cue.radius + 1.0);
            if (score > bestScore) {
                best = cue;
                bestScore = score;
            }
        }
        return best;
    }

    static void running(Citizen citizen) {
        emit(citizen, 5, false);
    }

    static void strike(Citizen citizen, boolean ranged) {
        emit(citizen, ranged ? 24 : 9, true);
    }

    private static void emit(Citizen citizen, int radius, boolean combat) {
        if (!citizen.zombieVisible() || !GameServer.server) {
            return;
        }
        try {
            // Use a location rather than passing a detached player ID to unrelated clients.
            WorldSoundManager.instance.addSound(null,
                    (int) Math.floor(citizen.x()), (int) Math.floor(citizen.y()), citizen.z(),
                    radius, radius, combat);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to emit world sound for citizen {}", citizen.id(), e);
        }
    }

    record Cue(int x, int y, int z, int radius, boolean dangerous, long time) {
        double cost(int fromX, int fromY, int toX, int toY, Personalities.Profile profile) {
            double change = Math.hypot(toX - x, toY - y) - Math.hypot(fromX - x, fromY - y);
            if (dangerous) {
                return -change * 2.0;
            }
            if (profile != null && profile.reaction() != Personalities.Reaction.IGNORE) {
                return 0;
            }
            return change * 2.0;
        }
    }
}
