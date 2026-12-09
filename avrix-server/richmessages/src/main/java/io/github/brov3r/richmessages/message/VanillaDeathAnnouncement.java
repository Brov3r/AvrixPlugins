package io.github.brov3r.richmessages.message;

import com.avrix.api.events.DefaultEvents;
import com.avrix.api.events.SubscribeEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.network.ServerOptions;

/**
 * Turns off the vanilla "player is dead" line once the server has finished starting.
 *
 * <p>{@link ServerOptions} must not be touched during plugin initialization: its static
 * initializer uses the game random source, which is not ready that early. Deferring to
 * {@link DefaultEvents#ON_SERVER_STARTED} keeps the plugin load safe.</p>
 */
public final class VanillaDeathAnnouncement {
    private static final Logger LOGGER = LoggerFactory.getLogger(VanillaDeathAnnouncement.class);

    private final boolean suppress;
    private boolean suppressed;

    /**
     * Creates the listener for the configured death messages.
     *
     * @param suppress {@code true} when RichMessages owns death announcements
     */
    public VanillaDeathAnnouncement(boolean suppress) {
        this.suppress = suppress;
    }

    /**
     * Disables the vanilla death announcement after the server is ready.
     */
    @SubscribeEvent(DefaultEvents.ON_SERVER_STARTED)
    public void onServerStarted() {
        if (!suppress || suppressed) {
            return;
        }
        try {
            ServerOptions options = ServerOptions.getInstance();
            if (options.announceDeath.getValue()) {
                options.announceDeath.setValue(false);
                suppressed = true;
                LOGGER.info("Vanilla AnnounceDeath disabled because RichMessages sends death messages");
            }
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not disable the vanilla AnnounceDeath option", exception);
        }
    }

    /**
     * Restores the vanilla death announcement when the plugin shuts down.
     */
    public void restore() {
        if (!suppressed) {
            return;
        }
        suppressed = false;
        try {
            ServerOptions.getInstance().announceDeath.setValue(true);
            LOGGER.info("Vanilla AnnounceDeath restored");
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not restore the vanilla AnnounceDeath option", exception);
        }
    }
}
