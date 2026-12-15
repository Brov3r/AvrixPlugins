package io.github.brov3r.richmessages.message;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.SubscribeEvent;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.inventory.types.HandWeapon;

/**
 * Bridges player lifecycle, damage, and death events to {@link MessageService}.
 */
public final class PlayerActivityListener {
    private final MessageService messages;

    /**
     * Creates a listener that forwards events to the message service.
     *
     * @param messages message service used for rendering and delivery
     */
    public PlayerActivityListener(MessageService messages) {
        this.messages = messages;
    }

    /**
     * Handles a fully connected player.
     *
     * @param player connected player
     */
    @SubscribeEvent(AvrixEvents.PLAYER_CONNECTED)
    public void onPlayerConnected(IsoPlayer player) {
        messages.handleConnected(player);
    }

    /**
     * Handles a player that is about to disconnect.
     *
     * @param player disconnecting player
     */
    @SubscribeEvent(AvrixEvents.PLAYER_DISCONNECT)
    public void onPlayerDisconnected(IsoPlayer player) {
        messages.handleDisconnected(player);
    }

    /**
     * Records a forced removal published before the connection is cleaned up.
     * <p>
     * The event fires while the connection still carries its players and usernames, so
     * recording it here lets the later disconnect event classify the departure as a kick
     * or ban instead of an ordinary leave.
     *
     * @param connection  connection being forcibly closed, or {@code null}
     * @param description server-supplied reason for the forced removal
     */
    @SubscribeEvent("RichMessages_ForceDisconnect")
    void onForceDisconnect(UdpConnection connection, String description) {
        if (connection != null) {
            messages.recordDisconnect(connection, description);
        }
    }

    /**
     * Records the attacker of a weapon hit for later death classification.
     *
     * @param attacker character that landed the hit
     * @param victim   character that received the hit
     * @param weapon   weapon used for the hit
     * @param damage   damage amount dealt by the hit
     */
    @SubscribeEvent("OnWeaponHitCharacter")
    public void onWeaponHitCharacter(IsoGameCharacter attacker, IsoGameCharacter victim, HandWeapon weapon,
            float damage) {
        messages.recordWeaponHit(attacker, victim, weapon);
    }

    /**
     * Records the most recent damage type for later death classification.
     *
     * @param victim     character that received damage
     * @param damageType game damage type such as {@code FIRE} or {@code FALLDOWN}
     * @param damage     damage amount
     */
    @SubscribeEvent("OnPlayerGetDamage")
    public void onPlayerGetDamage(IsoGameCharacter victim, String damageType, float damage) {
        messages.recordDamage(victim, damageType);
    }

    /**
     * Handles the committed player death attribution published by the Avrix API.
     *
     * @param victim player character whose death was committed
     * @param killer character supplied by the kill operation, or {@code null}
     */
    @SubscribeEvent(AvrixEvents.PLAYER_DEATH_ATTRIBUTED)
    void onPlayerDeathAttributed(IsoPlayer victim, IsoGameCharacter killer) {
        messages.handleDeath(victim, killer);
    }

    /**
     * Handles a legacy direct character death callback without subscribing to the game event.
     * <p>
     * Death announcements are driven by {@link #onPlayerDeathAttributed(IsoPlayer, IsoGameCharacter)}
     * so the earlier {@code OnCharacterDeath} notification cannot announce the same death twice.
     *
     * @param character dead character
     */
    public void onCharacterDeath(IsoGameCharacter character) {
        messages.handleDeath(character);
    }
}
