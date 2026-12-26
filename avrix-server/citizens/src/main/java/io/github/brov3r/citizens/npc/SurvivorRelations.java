package io.github.brov3r.citizens.npc;

import com.avrix.api.utils.VisibilityUtils;
import zombie.characters.IsoPlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Remembers help and hostility under stable player names and limits repeated social reactions.
 */
final class SurvivorRelations {
    private static final String KEY = "citizens:relationship";
    private static final String HOSTILE = "hostile";
    private static final String FRIENDLY = "friendly";
    private final CitizenMemory memory;
    private final Map<UUID, Long> nextCheck = new HashMap<>();
    private final Map<UUID, Long> nextThanks = new HashMap<>();

    SurvivorRelations(CitizenMemory memory) {
        this.memory = memory;
    }

    void remember(UUID id, String player, boolean hostile, boolean temporary) {
        if (!hostile && hostile(id, player)) {
            return;
        }
        if (memory.remember(id, player, KEY, hostile ? HOSTILE : FRIENDLY, 1_800L, temporary)) {
            nextCheck.remove(id);
        }
    }

    boolean hostile(UUID id, String player) {
        return memory.recall(id, player, KEY).filter(HOSTILE::equals).isPresent();
    }

    Reaction response(UUID id, String player, double distance, boolean warning) {
        String relation = memory.recall(id, player, KEY).orElse("");
        if (HOSTILE.equals(relation)) {
            return distance <= 4 ? Reaction.AVOID : Reaction.NONE;
        }
        if (FRIENDLY.equals(relation)) {
            return warning ? Reaction.WARN : Reaction.THANK;
        }
        return Reaction.NONE;
    }

    Encounter observe(Citizen npc, long now, boolean warning) {
        UUID id = npc.id();
        if (!memory.hasFacts(id) || now < nextCheck.getOrDefault(id, 0L)) {
            return null;
        }
        nextCheck.put(id, now + 1_000L);
        LocalPerception.Sighting<IsoPlayer> sight = LocalPerception.sense(npc, 0f, 6f);
        if (sight.overflow() || sight.social() == null) {
            return null;
        }
        double gap = Math.hypot(sight.socialX() - npc.x(), sight.socialY() - npc.y());
        Reaction action = response(id, sight.social().getUsername(), gap, warning);
        if (action == Reaction.NONE || (action == Reaction.THANK && now < nextThanks.getOrDefault(id, 0L))
                || !VisibilityUtils.hasLineOfSight(npc.x(), npc.y(), npc.z(),
                sight.socialX(), sight.socialY(), npc.z())) {
            return null;
        }
        if (action == Reaction.THANK) {
            nextThanks.put(id, now + 60_000L);
        } else {
            nextCheck.put(id, now + 5_000L);
        }
        return new Encounter(action, sight.socialX(), sight.socialY());
    }

    void forget(UUID id) {
        nextCheck.remove(id);
        nextThanks.remove(id);
    }

    record Encounter(Reaction reaction, float x, float y) {
    }

    enum Reaction {
        /** No relationship-based action. */
        NONE,
        /** Increase distance without attacking the player. */
        AVOID,
        /** Acknowledge a previous rescue. */
        THANK,
        /** Signal danger to a nearby ally. */
        WARN
    }
}
