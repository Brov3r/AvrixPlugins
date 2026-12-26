package io.github.brov3r.citizens.network;

import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.inventory.InventoryItem;
import zombie.inventory.types.HandWeapon;
import zombie.network.PacketTypes;
import zombie.network.packets.EquipPacket;
import zombie.scripting.objects.WeaponReloadType;

/**
 * Tracks the equipment and combat state last announced for one visible citizen.
 */
final class CombatSync {
    private InventoryItem primary;
    private InventoryItem secondary;
    private boolean ammunitionSent;
    private CombatPosture posture = CombatPosture.IDLE;

    CombatSync(IsoPlayer player) {
        primary = player.getPrimaryHandItem();
        secondary = player.getSecondaryHandItem();
    }

    boolean active() {
        return posture != CombatPosture.IDLE;
    }

    boolean reloading() {
        return posture == CombatPosture.RELOAD;
    }

    Frame update(IsoPlayer player, boolean available) {
        InventoryItem hand = player.getPrimaryHandItem();
        InventoryItem offhand = player.getSecondaryHandItem();
        CombatPosture next = available && hand instanceof HandWeapon gun && gun.isRanged()
                ? CombatPosture.select(player.isAiming(), player.isPerformingAnAction()) : CombatPosture.IDLE;
        boolean firstAim = next == CombatPosture.AIM && !ammunitionSent;
        Transition change = transition(posture, next, firstAim || primary != hand || secondary != offhand);
        if (change == null) {
            return null;
        }
        ActivityPacket exit = state(player, change.previous(), true, primary);
        EquipPacket equipment = null;
        if (change.equip()) {
            equipment = new EquipPacket();
            equipment.setData(player);
        }
        ActivityPacket enter = state(player, change.next(), false, hand);
        ammunitionSent = next == CombatPosture.AIM || (ammunitionSent && primary == hand);
        primary = hand;
        secondary = offhand;
        posture = next;
        return new Frame(exit, equipment, enter);
    }

    static Transition transition(CombatPosture previous, CombatPosture next, boolean handsChanged) {
        if (previous == next && !handsChanged) {
            return null;
        }
        boolean replenished = previous == CombatPosture.RELOAD && next == CombatPosture.AIM;
        return new Transition(previous, handsChanged || replenished, next);
    }

    void snapshot(IsoPlayer player, UdpConnection connection) {
        if (active()) {
            PlayerView.sendOrdered(connection, PacketTypes.PacketType.State, state(player, posture, false, primary));
        }
    }

    private static ActivityPacket state(IsoPlayer player, CombatPosture pose, boolean exit, InventoryItem hand) {
        if (pose == CombatPosture.IDLE) {
            return null;
        }
        WeaponReloadType type = pose == CombatPosture.RELOAD && hand instanceof HandWeapon gun
                ? gun.getWeaponReloadType() : null;
        return ActivityPacket.combat(pose, exit, player.getOnlineID(), player.getX(), player.getY(), player.getZ(),
                type);
    }

    record Transition(CombatPosture previous, boolean equip, CombatPosture next) {
    }

    // Build the packets once per change and keep them in the same reliable stream as PlayerHit.
    record Frame(ActivityPacket exit, EquipPacket equipment, ActivityPacket enter) {
        void send(PlayerView view, UdpConnection connection) {
            if (exit != null) {
                PlayerView.sendOrdered(connection, PacketTypes.PacketType.State, exit);
            }
            if (equipment != null) {
                PlayerView.sendOrdered(connection, PacketTypes.PacketType.Equip, equipment);
            }
            view.send(connection);
            if (enter != null) {
                PlayerView.sendOrdered(connection, PacketTypes.PacketType.State, enter);
            }
        }
    }
}
