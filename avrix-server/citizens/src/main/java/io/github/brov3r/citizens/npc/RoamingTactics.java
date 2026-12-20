package io.github.brov3r.citizens.npc;

import com.avrix.api.utils.VisibilityUtils;
import io.github.brov3r.citizens.network.Replication;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Evaluates immediate threats to a roaming citizen and its visible companions.
 * The scan retains live entities only until the current decision has been executed.
 */
final class RoamingTactics {
    private static final int NOTICE_RADIUS = 5;
    private static final double PRESSURE_RADIUS = 3.5;
    private final IsoPlayer actor;
    private final List<IsoPlayer> companions;
    private IsoZombie target;
    private Focus focus = Focus.OTHER;
    private double distance = Double.POSITIVE_INFINITY;
    private int pressing;
    private double pressureX;
    private double pressureY;

    private RoamingTactics(IsoPlayer actor, List<IsoPlayer> companions) {
        this.actor = actor;
        this.companions = companions;
    }

    static RoamingTactics observe(Citizen citizen, List<UUID> members, Replication replication) {
        IsoPlayer actor = replication.player(citizen.id());
        List<IsoPlayer> companions = new ArrayList<>();
        for (UUID id : members) {
            if (id.equals(citizen.id())) {
                continue;
            }
            IsoPlayer mate = replication.player(id);
            if (mate != null && mate.isAlive() && (int) Math.floor(mate.getZ()) == citizen.z()
                    && Math.hypot(mate.getX() - citizen.x(), mate.getY() - citizen.y()) <= NOTICE_RADIUS
                    && visible(citizen, mate.getX(), mate.getY())) {
                companions.add(mate);
            }
        }
        RoamingTactics scene = new RoamingTactics(actor, companions);
        if (actor != null) {
            LocalPerception.nearestZombie(citizen, NOTICE_RADIUS, zombie -> scene.consider(citizen, zombie));
        }
        return scene;
    }

    private static boolean visible(Citizen citizen, float x, float y) {
        return VisibilityUtils.hasLineOfSight(citizen.x(), citizen.y(), citizen.z(), x, y, citizen.z());
    }

    private boolean consider(Citizen citizen, IsoZombie zombie) {
        double dx = zombie.getX() - citizen.x();
        double dy = zombie.getY() - citizen.y();
        double gap = Math.hypot(dx, dy);
        if (zombie.isInvulnerable() || !visible(citizen, zombie.getX(), zombie.getY())) {
            return false;
        }
        Focus candidate = focusOf(zombie);
        if (gap <= PRESSURE_RADIUS) {
            pressing++;
            double weight = 1.0 / Math.max(0.25, gap * gap);
            pressureX += dx * weight;
            pressureY += dy * weight;
        }
        if (priority(candidate, gap) < priority(focus, distance)) {
            target = zombie;
            focus = candidate;
            distance = gap;
        }
        return true;
    }

    private Focus focusOf(IsoZombie zombie) {
        if (pursues(zombie, actor)) {
            return Focus.SELF;
        }
        for (IsoPlayer mate : companions) {
            if (pursues(zombie, mate)) {
                return Focus.COMPANION;
            }
        }
        return Focus.OTHER;
    }

    private static boolean pursues(IsoZombie zombie, IsoPlayer player) {
        if (zombie.getTarget() != null) {
            return zombie.getTarget() == player;
        }
        return zombie.zombiePacket != null && zombie.zombiePacket.id == zombie.getOnlineID()
                && zombie.zombiePacket.target != -1 && zombie.zombiePacket.target == player.getOnlineID();
    }

    static double priority(Focus focus, double gap) {
        if (focus == Focus.OTHER) {
            return gap + NOTICE_RADIUS * 2;
        }
        return gap + (focus == Focus.COMPANION ? 1 : 0)
                + (gap > CombatActions.MELEE_RANGE ? NOTICE_RADIUS : 0);
    }

    Action decide(Citizen npc, SurvivalRules.Combat rules, Personalities.Profile profile,
                  boolean armed) {
        Personalities.Reaction reaction = profile == null ? Personalities.Reaction.IGNORE : profile.reaction();
        return decide(focus, distance, pressing, companions.size(), npc.health(), rules, reaction, armed);
    }

    static Action decide(Focus focus, double gap, int pressing, int allies, int health,
                         SurvivalRules.Combat rules, Personalities.Reaction reaction, boolean armed) {
        if (!Double.isFinite(gap) || gap > NOTICE_RADIUS) {
            return Action.NONE;
        }
        int support = Math.min(1, allies);
        boolean outnumbered = pressing >= 2 + support;
        boolean vulnerable = rules != null && health <= rules.retreatHealth();
        if (outnumbered || (vulnerable && (gap <= PRESSURE_RADIUS || focus == Focus.SELF))) {
            return Action.WITHDRAW;
        }
        if (focus == Focus.OTHER || vulnerable) {
            return Action.NONE;
        }
        if (rules == null || !rules.enabled() || !rules.selfDefense()) {
            return focus == Focus.SELF ? Action.WITHDRAW : Action.NONE;
        }
        if (gap <= CombatActions.MELEE_RANGE || (armed && rules.ranged() && gap <= rules.range())) {
            return Action.DEFEND;
        }
        if (reaction == Personalities.Reaction.FLEE) {
            return focus == Focus.SELF ? Action.WITHDRAW : Action.NONE;
        }
        if (focus == Focus.COMPANION && health > Math.max(40, rules.retreatHealth())) {
            return Action.INTERCEPT;
        }
        return focus == Focus.SELF ? Action.FACE : Action.NONE;
    }

    IsoZombie target() {
        return target;
    }

    LocalPerception.Threat pressure(Citizen npc) {
        if (pressing < 2 || Math.hypot(pressureX, pressureY) < 0.1) {
            return new LocalPerception.Threat(target.getX(), target.getY());
        }
        return new LocalPerception.Threat((float) (npc.x() + pressureX), (float) (npc.y() + pressureY));
    }

    enum Focus {
        /** The zombie is pursuing the observer. */
        SELF,
        /** The zombie is pursuing a visible group member. */
        COMPANION,
        /** No pursuit of this group has been confirmed. */
        OTHER
    }

    enum Action {
        /** Leave the ordinary decision pipeline in control. */
        NONE,
        /** Pause and turn toward the approaching threat. */
        FACE,
        /** Attempt one validated strike subject to the normal cooldown. */
        DEFEND,
        /** Close the gap to a companion's pursuer. */
        INTERCEPT,
        /** Run away from the combined pressure of nearby zombies. */
        WITHDRAW
    }
}
