package io.github.brov3r.richmessages.config;

import org.spongepowered.configurate.objectmapping.ConfigSerializable;

import java.util.List;

/**
 * A toggleable list of alternative messages for one chat event.
 *
 * @param enabled   whether the section is active
 * @param messages  default message variants selected in random order without repeating the previous one
 * @param overrides role- and player-specific variants; player matches take precedence over role matches
 */
@ConfigSerializable
public record MessageSection(boolean enabled, List<MessageTemplate> messages, List<MessageOverride> overrides) {

    /**
     * Creates a message section and copies the variant lists.
     *
     * @param enabled   whether the section is active
     * @param messages  default message variants; {@code null} becomes an empty immutable list
     * @param overrides role- and player-specific variants; {@code null} becomes an empty immutable list
     */
    public MessageSection {
        messages = messages == null ? List.of() : List.copyOf(messages);
        overrides = overrides == null ? List.of() : List.copyOf(overrides);
    }

    /**
     * Creates a message section without role or player overrides.
     *
     * @param enabled  whether the section is active
     * @param messages default message variants
     */
    public MessageSection(boolean enabled, List<MessageTemplate> messages) {
        this(enabled, messages, List.of());
    }

    /**
     * Returns a disabled section without messages.
     *
     * @return empty section
     */
    public static MessageSection disabled() {
        return new MessageSection(false, List.of(), List.of());
    }
}
