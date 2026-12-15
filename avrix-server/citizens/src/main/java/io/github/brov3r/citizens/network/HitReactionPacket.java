package io.github.brov3r.citizens.network;

import zombie.ai.State;
import zombie.ai.states.PlayerActionsState;
import zombie.characters.IsoPlayer;
import zombie.network.fields.character.CharacterID;
import zombie.network.packets.VariableSyncPacket;
import zombie.network.packets.actions.StatePacket;

import java.util.Map;
import java.util.Objects;

/**
 * Builds visual-only vanilla packets for a non-lethal citizen hit reaction.
 *
 * <p>The sequence sets the hit reaction variable, clears the PvP hit flag and reports the hit
 * event through a player actions execute state packet without starting or stopping a base action
 * and without applying damage on the client.</p>
 */
final class HitReactionPacket extends StatePacket {
    private static final String HIT_REACTION_VARIABLE = "hitreaction";
    private static final String HIT_REACTION_VALUE = "HitReaction";
    private static final String HIT_PVP_VARIABLE = "hitpvp";
    private static final String WASHIT_EVENT = "washit";

    /**
     * Prevents direct instantiation; use the static packet factories.
     */
    private HitReactionPacket() {
    }

    /**
     * Builds the variable sync packet that starts the hit reaction on a detached citizen player.
     *
     * @param player detached citizen player providing the connection player reference
     * @return configured variable sync packet for the hit reaction variable
     * @throws NullPointerException if player is null
     */
    static VariableSyncPacket hitReactionVariable(IsoPlayer player) {
        Objects.requireNonNull(player, "player");
        VariableSyncPacket packet = new VariableSyncPacket();
        packet.setData(player, HIT_REACTION_VARIABLE, HIT_REACTION_VALUE);
        return packet;
    }

    /**
     * Builds the variable sync packet that selects the common non-PvP hit reaction variant.
     *
     * @param player detached citizen player providing the connection player reference
     * @return configured variable sync packet clearing the PvP hit variable
     * @throws NullPointerException if player is null
     */
    static VariableSyncPacket clearPvpVariable(IsoPlayer player) {
        Objects.requireNonNull(player, "player");
        VariableSyncPacket packet = new VariableSyncPacket();
        packet.setData(player, HIT_PVP_VARIABLE, Boolean.FALSE);
        return packet;
    }

    /**
     * Builds the execute state packet that reports the vanilla hit event on a detached player.
     *
     * @param player detached citizen player providing the network identifier and position
     * @return configured state packet ready to send
     * @throws NullPointerException if player is null
     */
    static HitReactionPacket execute(IsoPlayer player) {
        Objects.requireNonNull(player, "player");
        return execute(player.getOnlineID(), player.getX(), player.getY(), player.getZ());
    }

    /**
     * Builds a headless execute state packet that reports the vanilla hit event.
     *
     * @param onlineId temporary network identifier of the citizen
     * @param x world x coordinate
     * @param y world y coordinate
     * @param z world z coordinate
     * @return configured state packet ready to send
     */
    static HitReactionPacket execute(short onlineId, float x, float y, float z) {
        HitReactionPacket packet = new HitReactionPacket();
        packet.set(x, y, z);
        packet.characterId.set(onlineId, CharacterID.CharacterType.PLAYER);
        packet.state.set(PlayerActionsState.instance());
        packet.stage = State.Stage.Execute;
        packet.isSubState = true;
        packet.params.wipe();
        packet.events.clear();
        packet.events.get().put(WASHIT_EVENT, "");
        packet.timestamp = System.nanoTime();
        return packet;
    }

    /**
     * Returns whether the packet encodes a sub-state.
     *
     * @return true because the hit event uses a player actions sub-state
     */
    boolean substate() {
        return this.isSubState;
    }

    /**
     * Returns the encoded online identifier of the citizen.
     *
     * @return temporary network identifier encoded in the packet
     */
    short onlineId() {
        return this.characterId.getID();
    }

    /**
     * Returns one encoded state parameter by name.
     *
     * @param name parameter key
     * @return raw parameter value, or null when absent
     */
    Object param(String name) {
        return this.params.delegate.get(name);
    }

    /**
     * Returns the encoded state events map.
     *
     * @return mutable event map owned by this packet
     */
    Map<String, String> eventMap() {
        return this.events.get();
    }
}
