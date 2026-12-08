package io.github.brov3r.richmessages.message;

import com.avrix.api.events.DefaultEvents;
import com.avrix.api.events.SubscribeEvent;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;

/**
 * Bridges player lifecycle and death events to {@link MessageService}.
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
    @SubscribeEvent(custom = "OnPlayerConnected")
    public void onPlayerConnected(IsoPlayer player) {
        messages.handleConnected(player);
    }

    /**
     * Handles a player that is about to disconnect.
     *
     * @param player disconnecting player
     */
    @SubscribeEvent(custom = "OnPlayerDisconnect")
    public void onPlayerDisconnected(IsoPlayer player) {
        messages.handleDisconnected(player);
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
