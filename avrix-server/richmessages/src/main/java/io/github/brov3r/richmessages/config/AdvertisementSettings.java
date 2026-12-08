package io.github.brov3r.richmessages.config;

import org.spongepowered.configurate.objectmapping.ConfigSerializable;

import java.util.List;
import java.util.Locale;

/**
 * Periodic advertisement settings for the server chat.
 *
 * @param enabled             whether advertisements are active
 * @param intervalSeconds     delay between broadcasts in real-time seconds
 * @param initialDelaySeconds delay before the first broadcast; defaults to the interval
 * @param order               {@code random} or {@code sequential}
 * @param messages            advertisement variants
 */
@ConfigSerializable
public record AdvertisementSettings(
        boolean enabled,
        int intervalSeconds,
        int initialDelaySeconds,
        String order,
        List<MessageTemplate> messages
) {

    /**
     * Creates advertisement settings with safe defaults for omitted values.
     */
    public AdvertisementSettings {
        if (intervalSeconds <= 0) {
            intervalSeconds = 300;
        }
        if (initialDelaySeconds <= 0) {
            initialDelaySeconds = intervalSeconds;
        }
        if (order == null || order.isBlank()) {
            order = "random";
        }
        messages = messages == null ? List.of() : List.copyOf(messages);
    }

    /**
     * Checks whether advertisements should be sent in sequential order.
     *
     * @return {@code true} when {@link #order()} is {@code sequential}
     */
    public boolean sequential() {
        return "sequential".equals(order.toLowerCase(Locale.ROOT));
    }

    /**
     * Returns disabled advertisement settings without messages.
     *
     * @return empty advertisement settings
     */
    public static AdvertisementSettings disabled() {
        return new AdvertisementSettings(false, 300, 300, "random", List.of());
    }
}
