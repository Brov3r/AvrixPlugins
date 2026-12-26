package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.network.Replication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.AttackType;
import zombie.CombatManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.raknet.UdpConnection;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoGridSquare;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.fields.MovingObject;
import zombie.network.fields.hit.Hit;
import zombie.network.packets.hit.PlayerHitPacket;

import java.util.List;

/**
 * One confirmed strike for the vanilla remote player attack handler.
 */
record CombatVisual(float x, float y, CombatActions.Strike strike, IsoZombie zombie, boolean floor) {
    private static final Logger LOGGER = LoggerFactory.getLogger(CombatVisual.class);

    CombatVisual(float x, float y, CombatActions.Strike strike, IsoZombie zombie) {
        this(x, y, strike, zombie, !strike.ranged() && zombie != null && zombie.isOnFloor());
    }

    static int holdMillis(int health, int retreatHealth, int cooldown) {
        return health <= retreatHealth ? 0 : Math.clamp(cooldown, 250, 1_000);
    }

    Citizen face(Citizen citizen) {
        if (citizen.x() == x && citizen.y() == y) {
            return citizen;
        }
        float angle = (float) Math.atan2(y - citizen.y(), x - citizen.x());
        return citizen.at(citizen.x(), citizen.y(), citizen.z(), angle);
    }

    static int shoveDelay(int holdMillis) {
        return Math.clamp(holdMillis / 2, 0, 500);
    }

    static int shoveDelay(int holdMillis, CombatMemory memory, long now) {
        long remaining = memory == null ? 0L : memory.biteReactionRemaining(now);
        int latest = Math.max(0, holdMillis - 100);
        return Math.max(shoveDelay(holdMillis), (int) Math.min(remaining, latest));
    }

    int send(Replication replication, Citizen citizen, Runnable afterUnarmedImpact) {
        IsoPlayer actor = replication.player(citizen.id());
        if (actor == null || GameServer.udpEngine == null) {
            return 0;
        }
        if (actor.getPrimaryHandItem() != null && !(actor.getPrimaryHandItem() instanceof HandWeapon)) {
            return 0;
        }
        HandWeapon weapon = actor.getPrimaryHandItem() instanceof HandWeapon held ? held : actor.bareHands;
        if (weapon == null || weapon.getPhysicsObject() != null) {
            return 0;
        }
        IsoZombie target = zombie != null && zombie.isAlive() && !zombie.isDead()
                && zombie.getHitReactionNetworkAI() != null ? zombie : null;
        PlayerHitPacket packet = packet(actor, weapon, citizen.angle(), target, strike.damage(), floor);
        int sent = broadcast(replication, citizen, actor, packet);
        // A standing shove suppresses damage on the owning client. Relay the actual hit
        // first, then play a separate empty shove after the incoming bite animation.
        if (sent > 0 && target != null && weapon == actor.bareHands && !floor) {
            afterUnarmedImpact.run();
        }
        return sent;
    }

    static int shove(Replication replication, Citizen citizen) {
        IsoPlayer actor = replication.player(citizen.id());
        if (actor == null || actor.getPrimaryHandItem() != null || actor.bareHands == null
                || GameServer.udpEngine == null || actor.getCurrentSquare() == null) {
            return 0;
        }
        return broadcast(replication, citizen, actor,
                packet(actor, actor.bareHands, citizen.angle(), null, 0, false));
    }

    private static int broadcast(Replication replication, Citizen citizen, IsoPlayer actor,
                                 PlayerHitPacket packet) {
        int sent = 0;
        for (UdpConnection connection : GameServer.udpEngine.connections.toArray(UdpConnection[]::new)) {
            if (replication.visiblePlayer(actor.getOnlineID(), connection) != actor) {
                continue;
            }
            try {
                ZombieEncounters.sendOrdered(connection, PacketTypes.PacketType.PlayerHit, packet);
                sent++;
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to send strike of {} to {}", citizen.id(), connection.getConnectedGUID(), e);
            }
        }
        return sent;
    }

    private static PlayerHitPacket packet(IsoPlayer actor, HandWeapon weapon, float angle,
                                          IsoZombie target, int damage, boolean floor) {
        // Player and citizen damage is already synchronized separately. A square strike
        // plays the swing without asking any client to damage a second character.
        List<Hit> hits = List.of();
        if (target != null) {
            float multiplier = CombatManager.getInstance().applyGlobalDamageReductionMultipliers(weapon, 1f);
            hits = List.of(impact(angle, damage, multiplier));
        }
        CombatManager.TargetHitList hitList = new CombatManager.TargetHitList(target, hits);
        PlayerHitPacket packet = new PlayerHitPacket();
        AttackType previous = actor.getAttackType();
        IsoGridSquare square = actor.getAttackTargetSquare();
        boolean previousShove = actor.isDoShove();
        boolean previousVars = actor.getAttackVars().doShove;
        boolean previousFloor = actor.isAimAtFloor();
        float previousDistance = actor.aimAtFloorTargetDistance();
        boolean previousFloorVars = actor.getAttackVars().aimAtFloor;
        boolean previousStomp = actor.isShoveStompAnim();
        MovingObject previousGround = actor.getAttackVars().targetOnGround;
        AttackType type = attackType(weapon.isRanged(), weapon == actor.bareHands, floor, target != null);
        boolean shove = type == AttackType.SHOVE || type == AttackType.STOMP;
        try {
            actor.setDoShove(shove);
            actor.getAttackVars().doShove = shove;
            actor.setShoveStompAnim(type == AttackType.STOMP);
            if (floor && target != null) {
                MovingObject ground = new MovingObject();
                ground.set(target);
                actor.getAttackVars().targetOnGround = ground;
            }
            actor.setAimAtFloor(floor, floor && target != null ? actor.DistTo(target) : 0f);
            actor.getAttackVars().aimAtFloor = floor;
            actor.setAttackType(type);
            if (target == null) {
                actor.setAttackTargetSquare(actor.getCurrentSquare());
            }
            packet.setData(actor, weapon, List.of(hitList), List.of());
        } finally {
            actor.setDoShove(previousShove);
            actor.getAttackVars().doShove = previousVars;
            actor.setShoveStompAnim(previousStomp);
            actor.getAttackVars().targetOnGround = previousGround;
            actor.setAimAtFloor(previousFloor, previousDistance);
            actor.getAttackVars().aimAtFloor = previousFloorVars;
            actor.setAttackType(previous);
            actor.setAttackTargetSquare(square);
        }
        return packet;
    }

    static AttackType attackType(boolean ranged, boolean unarmed, boolean floor, boolean hasTarget) {
        if (floor) {
            return unarmed || ranged ? AttackType.STOMP : AttackType.MELEE_TO_FLOOR;
        }
        if (unarmed && !hasTarget) {
            return AttackType.SHOVE;
        }
        return ranged ? AttackType.SHOT : AttackType.MELEE_SWING;
    }

    static Hit impact(float angle, int damage, float multiplier) {
        // The owning client applies global melee reduction again to relayed damage.
        float scale = Float.isFinite(multiplier) && multiplier > 0f ? multiplier : 1f;
        float amount = damage / CombatEffects.DAMAGE_SCALE / scale;
        Hit hit = new Hit();
        hit.set(0.5f, (float) Math.cos(angle), (float) Math.sin(angle),
                new CombatManager.HitData((byte) 0, false, false, false, true, false), false, amount);
        return hit;
    }
}
