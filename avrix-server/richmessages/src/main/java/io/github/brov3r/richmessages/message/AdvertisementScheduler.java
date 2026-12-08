package io.github.brov3r.richmessages.message;

import com.avrix.api.events.DefaultEvents;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.richmessages.config.AdvertisementSettings;

/**
 * Sends configured advertisements on a real-time interval.
 */
public final class AdvertisementScheduler {
    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private final AdvertisementSettings settings;
    private final MessageService messages;
    private long nextBroadcastAt;

    /**
     * Creates a scheduler for the supplied advertisement settings.
     *
     * @param settings advertisement configuration
     * @param messages message service used for rendering and delivery
     */
    public AdvertisementScheduler(AdvertisementSettings settings, MessageService messages) {
        this.settings = settings;
        this.messages = messages;
        this.nextBroadcastAt = System.nanoTime() + secondsToNanos(settings.initialDelaySeconds());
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

        long now = System.nanoTime();
        if (!ChatMessageUtils.isAvailable() || PlayerLookupUtils.getOnlinePlayerCount() <= 0) {
            nextBroadcastAt = now + secondsToNanos(settings.intervalSeconds());
            return;
        }

        if (now < nextBroadcastAt) {
            return;
        }

        nextBroadcastAt = now + secondsToNanos(settings.intervalSeconds());
        messages.broadcastAdvertisement();
    }

    private static long secondsToNanos(int seconds) {
        return seconds * NANOS_PER_SECOND;
    }
}
