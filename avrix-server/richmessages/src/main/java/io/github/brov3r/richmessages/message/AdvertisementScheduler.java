package io.github.brov3r.richmessages.message;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.utils.ChatMessageUtils;
import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.richmessages.config.AdvertisementSettings;
import io.github.brov3r.richmessages.config.MessageTemplate;
import zombie.characters.IsoPlayer;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * Sends configured advertisements on a real-time interval.
 */
public final class AdvertisementScheduler {
    private static final long NANOS_PER_SECOND = 1_000_000_000L;
    private static final int RETRY_DELAY_SECONDS = 1;

    private final AdvertisementSender sender;
    private final LongSupplier clock;
    private final IntSupplier onlinePlayers;
    private final BooleanSupplier chatAvailable;
    private final boolean enabled;
    private final long intervalNanos;
    private final long initialDelayNanos;
    private long nextBroadcastAt;
    private boolean retryScheduled;

    /**
     * Creates a scheduler for the supplied advertisement settings.
     *
     * @param settings advertisement configuration
     * @param messages message service used for rendering and delivery
     */
    public AdvertisementScheduler(AdvertisementSettings settings, MessageService messages) {
        this(
                settings,
                messages == null ? retry -> true : messages::tryBroadcastAdvertisement,
                System::nanoTime,
                PlayerLookupUtils::getOnlinePlayerCount,
                ChatMessageUtils::isAvailable
        );
    }

    AdvertisementScheduler(
            AdvertisementSettings settings,
            AdvertisementSender sender,
            LongSupplier clock,
            IntSupplier onlinePlayers,
            BooleanSupplier chatAvailable
    ) {
        this.sender = sender;
        this.clock = clock;
        this.onlinePlayers = onlinePlayers;
        this.chatAvailable = chatAvailable;
        this.enabled = settings.enabled() && hasMessage(settings.messages());
        this.intervalNanos = secondsToNanos(settings.intervalSeconds());
        this.initialDelayNanos = secondsToNanos(settings.initialDelaySeconds());
        resetTimer();
    }

    /**
     * Restarts the initial delay when the server becomes ready.
     */
    @SubscribeEvent("OnServerStarted")
    public void onServerStarted() {
        resetTimer();
    }

    /**
     * Restarts the initial delay when the first player joins an empty server.
     *
     * @param player joining player
     */
    @SubscribeEvent(AvrixEvents.PLAYER_CONNECTED)
    public void onPlayerConnected(IsoPlayer player) {
        if (onlinePlayers.getAsInt() <= 1) {
            resetTimer();
        }
    }

    /**
     * Checks the advertisement timer.
     *
     * <p>The plugin invokes this method once per second from its scheduled task instead of
     * through a tick event subscription.
     *
     * @param tick unused tick value retained for manual invocation
     */
    public void onTick(long tick) {
        if (!enabled) {
            return;
        }

        long now = clock.getAsLong();
        if (now - nextBroadcastAt < 0) {
            return;
        }
        if (!chatAvailable.getAsBoolean() || onlinePlayers.getAsInt() <= 0) {
            return;
        }

        boolean retry = retryScheduled;
        retryScheduled = false;
        nextBroadcastAt = now + intervalNanos;
        boolean sent = sender.send(retry);
        if (!sent && !retry) {
            retryScheduled = true;
            nextBroadcastAt = now + secondsToNanos(RETRY_DELAY_SECONDS);
        }
    }

    private void resetTimer() {
        retryScheduled = false;
        nextBroadcastAt = clock.getAsLong() + initialDelayNanos;
    }

    private static boolean hasMessage(List<MessageTemplate> messages) {
        for (MessageTemplate message : messages) {
            if (!message.text().isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static long secondsToNanos(int seconds) {
        return seconds * NANOS_PER_SECOND;
    }

    /**
     * Sends one advertisement attempt and reports whether a retry is needed.
     */
    @FunctionalInterface
    interface AdvertisementSender {
        /**
         * Sends one advertisement attempt.
         *
         * @param retry {@code true} to reuse the variant of a failed attempt
         * @return {@code true} when no retry is needed, including when there was no content to send
         */
        boolean send(boolean retry);
    }
}
