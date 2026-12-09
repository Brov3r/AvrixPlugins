package io.github.brov3r.richmessages.message;

import com.avrix.api.events.DefaultEvents;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.richmessages.config.AdvertisementSettings;
import zombie.characters.IsoPlayer;

import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * Sends configured advertisements on a real-time interval.
 */
public final class AdvertisementScheduler {
    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private final AdvertisementSettings settings;
    private final Runnable broadcast;
    private final LongSupplier clock;
    private final IntSupplier onlinePlayers;
    private final BooleanSupplier chatAvailable;
    private long nextBroadcastAt;

    /**
     * Creates a scheduler for the supplied advertisement settings.
     *
     * @param settings advertisement configuration
     * @param messages message service used for rendering and delivery
     */
    public AdvertisementScheduler(AdvertisementSettings settings, MessageService messages) {
        this(
                settings,
                messages == null ? () -> { } : messages::broadcastAdvertisement,
                System::nanoTime,
                PlayerLookupUtils::getOnlinePlayerCount,
                ChatMessageUtils::isAvailable
        );
    }

    AdvertisementScheduler(
            AdvertisementSettings settings,
            Runnable broadcast,
            LongSupplier clock,
            IntSupplier onlinePlayers,
            BooleanSupplier chatAvailable
    ) {
        this.settings = settings;
        this.broadcast = broadcast;
        this.clock = clock;
        this.onlinePlayers = onlinePlayers;
        this.chatAvailable = chatAvailable;
        resetTimer(settings.initialDelaySeconds());
    }

    /**
     * Restarts the initial delay when the server becomes ready.
     */
    @SubscribeEvent(DefaultEvents.ON_SERVER_STARTED)
    public void onServerStarted() {
        resetTimer(settings.initialDelaySeconds());
    }

    /**
     * Restarts the initial delay when the first player joins an empty server.
     *
     * @param player joining player
     */
    @SubscribeEvent(custom = PlayerEventNames.PLAYER_CONNECTED)
    public void onPlayerConnected(IsoPlayer player) {
        if (onlinePlayers.getAsInt() <= 1) {
            resetTimer(settings.initialDelaySeconds());
        }
    }

    /**
     * Checks the interval on every server tick.
     *
     * @param tick current game tick
     */
    @SubscribeEvent(DefaultEvents.ON_TICK)
    public void onTick(long tick) {
        if (!settings.enabled() || settings.messages().isEmpty()) {
            return;
        }

        long now = clock.getAsLong();
        if (now < nextBroadcastAt) {
            return;
        }
        if (!chatAvailable.getAsBoolean() || onlinePlayers.getAsInt() <= 0) {
            return;
        }

        nextBroadcastAt = now + secondsToNanos(settings.intervalSeconds());
        broadcast.run();
    }

    private void resetTimer(int delaySeconds) {
        nextBroadcastAt = clock.getAsLong() + secondsToNanos(delaySeconds);
    }

    private static long secondsToNanos(int seconds) {
        return seconds * NANOS_PER_SECOND;
    }
}
