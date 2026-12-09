package io.github.brov3r.richmessages.message;

import com.avrix.api.events.DefaultEvents;
import com.avrix.api.events.SubscribeEvent;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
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
    @SubscribeEvent(custom = PlayerEventNames.PLAYER_CONNECTED)
    public void onPlayerConnected(IsoPlayer player) {
        messages.handleConnected(player);
    }

    /**
     * Handles a player that is about to disconnect.
     *
     * @param player disconnecting player
     */
    @SubscribeEvent(custom = PlayerEventNames.PLAYER_DISCONNECT)
    public void onPlayerDisconnected(IsoPlayer player) {
        messages.handleDisconnected(player);
    }

    /**
     * Records the attacker of a weapon hit for later death classification.
     *
     * @param attacker character that landed the hit
     * @param victim   character that received the hit
     * @param weapon   weapon used for the hit
     * @param damage   damage amount dealt by the hit
     */
    @SubscribeEvent(DefaultEvents.ON_WEAPON_HIT_CHARACTER)
    public void onWeaponHitCharacter(IsoGameCharacter attacker, IsoGameCharacter victim, HandWeapon weapon,
            float damage) {
        messages.recordWeaponHit(attacker, victim);
    }

    /**
     * Records the most recent damage type for later death classification.
     *
     * @param victim     character that received damage
     * @param damageType game damage type such as {@code FIRE} or {@code FALLDOWN}
     * @param damage     damage amount
     */
    @SubscribeEvent(DefaultEvents.ON_PLAYER_GET_DAMAGE)
    public void onPlayerGetDamage(IsoGameCharacter victim, String damageType, float damage) {
        messages.recordDamage(victim, damageType);
    }

    /**
     * Handles any character death and filters players inside the service.
     *
     * @param character dead character
     */
    @SubscribeEvent(DefaultEvents.ON_CHARACTER_DEATH)
    public void onCharacterDeath(IsoGameCharacter character) {
        messages.handleDeath(character);
    }
}
