package io.github.brov3r.richmessages.config;

import org.spongepowered.configurate.objectmapping.ConfigSerializable;

import java.util.List;

/**
 * Role- or player-specific message variants for one chat event.
 *
 * @param roles    role names matched case-insensitively
 * @param players  usernames or SteamIDs matched case-insensitively
 * @param messages replacement variants; an empty list falls back to the section defaults
 */
@ConfigSerializable
public record MessageOverride(List<String> roles, List<String> players, List<MessageTemplate> messages) {

    /**
     * Creates a normalized override and copies all lists.
     */
    public MessageOverride {
        roles = roles == null ? List.of() : List.copyOf(roles);
        players = players == null ? List.of() : List.copyOf(players);
        messages = messages == null ? List.of() : List.copyOf(messages);
    }
}
