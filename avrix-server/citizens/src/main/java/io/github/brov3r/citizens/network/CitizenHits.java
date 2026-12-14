package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.Main;
import io.github.brov3r.citizens.mixins.HitAccessor;
import io.github.brov3r.citizens.mixins.PlayerHitAccessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.CombatManager;
import zombie.characters.IsoPlayer;
import zombie.core.math.PZMath;
import zombie.core.raknet.UdpConnection;
import zombie.inventory.types.HandWeapon;
import zombie.iso.LosUtil;
import zombie.network.fields.character.CharacterID;
import zombie.network.fields.hit.AttackVars;
import zombie.network.fields.hit.Hit;
import zombie.network.packets.hit.PlayerHitPlayerPacket;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Validates accepted PvP hits against visible detached citizen NPCs and dispatches server events.
 *
 * <p>Only already parsed and accepted player hit entries are processed. Hits are revalidated,
 * rolled on the server, and reported once per distinct visible citizen target without applying
 * damage or player state changes.</p>
 */
public final class CitizenHits {
    private static final Logger LOGGER = LoggerFactory.getLogger(CitizenHits.class);

    private CitizenHits() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Validates queued NPC hit entries and notifies the plugin for each distinct valid target.
     *
     * <p>Invalid entries are ignored without throwing. The supplied queue is not modified here;
     * the caller owns its lifecycle.</p>
     *
     * @param outerAttacker attacker parsed from the outer hit packet
     * @param connection client connection that sent the hit packet
     * @param queued accepted NPC hit entries queued during packet parsing
     */
    public static void process(IsoPlayer outerAttacker, UdpConnection connection,
                               List<PlayerHitPlayerPacket> queued) {
        try {
            if (outerAttacker == null || !outerAttacker.isAlive() || connection == null
                    || queued == null || queued.isEmpty()) {
                return;
            }
            Map<IsoPlayer, Boolean> notified = new IdentityHashMap<>();
            for (PlayerHitPlayerPacket entry : queued) {
                try {
                    processEntry(outerAttacker, connection, entry, notified);
                } catch (RuntimeException e) {
                    LOGGER.warn("Ignoring invalid citizen hit entry", e);
                }
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Ignoring invalid citizen hit packet", e);
        }
    }

    private static void processEntry(IsoPlayer outerAttacker, UdpConnection connection,
                                     PlayerHitPlayerPacket packet, Map<IsoPlayer, Boolean> notified) {
        if (packet == null || !connection.hasPlayer(outerAttacker)) {
            return;
        }
        IsoPlayer attacker = packet.getPlayer();
        if (attacker == null || attacker != outerAttacker || !attacker.isAlive()) {
            return;
        }
        if (!packet.isConsistent(connection)) {
            return;
        }
        CharacterID targetId = packet.target;
        IsoPlayer target = packet.target.getPlayer();
        if (target == null || !target.isAlive()) {
            return;
        }
        if (Main.visiblePlayer(targetId.getID(), connection) != target) {
            return;
        }
        HandWeapon weapon = packet.getHandWeapon();
        if (weapon == null || !sameFloor(attacker, target)) {
            return;
        }
        if (!CombatManager.checkPVP(attacker, target, weapon.isMelee()) || isObstructed(attacker, target)) {
            return;
        }
        AttackVars attackVars = packet.getAttackVars();
        if (attackVars == null || attackVars.doShove || attackVars.doGrapple || notified.containsKey(target)) {
            return;
        }
        List<Hit> hits = ((PlayerHitAccessor) (Object) packet).getHits();
        if (hits == null || !hasValidHit(hits, attacker, target, weapon)) {
            return;
        }
        notified.put(target, Boolean.TRUE);
        packet.attack();
        Main.playerHit(attacker, target, connection);
    }

    private static boolean hasValidHit(List<Hit> hits, IsoPlayer attacker, IsoPlayer target,
                                       HandWeapon weapon) {
        for (Hit hit : hits) {
            if (hit == null || !hit.roll(attacker, target, weapon)) {
                continue;
            }
            HitAccessor accessor = (HitAccessor) (Object) hit;
            if (accessor.isIgnoreDamage()) {
                continue;
            }
            CombatManager.HitData hitData = accessor.getHitData();
            if (hitData == null || !hitData.isValidHitLocation()) {
                continue;
            }
            return true;
        }
        return false;
    }

    private static boolean sameFloor(IsoPlayer attacker, IsoPlayer target) {
        return PZMath.fastfloor(attacker.getZ()) == PZMath.fastfloor(target.getZ());
    }

    private static boolean isObstructed(IsoPlayer attacker, IsoPlayer target) {
        int attackerX = PZMath.fastfloor(attacker.getX());
        int attackerY = PZMath.fastfloor(attacker.getY());
        int attackerZ = PZMath.fastfloor(attacker.getZ());
        int targetX = PZMath.fastfloor(target.getX());
        int targetY = PZMath.fastfloor(target.getY());
        int targetZ = PZMath.fastfloor(target.getZ());
        if (attackerX == targetX && attackerY == targetY && attackerZ == targetZ) {
            return false;
        }
        return LosUtil.lineClearCollide(attackerX, attackerY, attackerZ,
                targetX, targetY, targetZ, false);
    }
}
