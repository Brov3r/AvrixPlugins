package io.github.brov3r.richmessages.config;

import org.spongepowered.configurate.objectmapping.ConfigSerializable;

import java.util.List;

/**
 * Message-of-the-day settings shown privately to each joining player.
 *
 * @param enabled        whether the custom MOTD is sent
 * @param disableVanilla whether the vanilla server welcome message is suppressed
 * @param sendAll        whether every message is sent in order instead of one random variant
 * @param messages       default MOTD variants
 * @param overrides      role- and player-specific variants; player matches take precedence
 */
@ConfigSerializable
public record MotdSettings(
        boolean enabled,
        boolean disableVanilla,
        boolean sendAll,
        List<MessageTemplate> messages,
        List<MessageOverride> overrides
) {

    /**
     * Creates MOTD settings and copies the variant lists.
     *
     * @param enabled        whether the custom MOTD is sent
     * @param disableVanilla whether the vanilla server welcome message is suppressed
     * @param sendAll        whether every message is sent in order instead of one random variant
     * @param messages       default MOTD variants; {@code null} becomes an empty immutable list
     * @param overrides      role- and player-specific variants; {@code null} becomes an empty immutable list
     */
    public MotdSettings {
        messages = messages == null ? List.of() : List.copyOf(messages);
        overrides = overrides == null ? List.of() : List.copyOf(overrides);
    }

    /**
     * Creates MOTD settings without role or player overrides.
     *
     * @param enabled        whether the custom MOTD is sent
     * @param disableVanilla whether the vanilla server welcome message is suppressed
     * @param sendAll        whether every message is sent in order
     * @param messages       default MOTD variants
     */
    public MotdSettings(boolean enabled, boolean disableVanilla, boolean sendAll, List<MessageTemplate> messages) {
        this(enabled, disableVanilla, sendAll, messages, List.of());
    }

    /**
     * Returns disabled MOTD settings without messages.
     *
     * @return empty MOTD settings
     */
    public static MotdSettings disabled() {
        return new MotdSettings(false, false, false, List.of(), List.of());
    }
}
