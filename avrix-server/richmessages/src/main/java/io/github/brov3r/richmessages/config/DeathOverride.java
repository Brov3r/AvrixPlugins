package io.github.brov3r.richmessages.config;

import org.spongepowered.configurate.objectmapping.ConfigSerializable;

import java.util.List;

/**
 * Victim-specific death variants grouped by cause.
 *
 * @param roles       role names matched case-insensitively
 * @param players     usernames or SteamIDs matched case-insensitively
 * @param pvp         replacement variants for a player killer
 * @param zombie      replacement variants for a zombie killer
 * @param environment replacement variants for fire and environmental deaths
 * @param fallback    replacement variants used when the cause has no messages
 */
@ConfigSerializable
public record DeathOverride(
        List<String> roles,
        List<String> players,
        List<MessageTemplate> pvp,
        List<MessageTemplate> zombie,
        List<MessageTemplate> environment,
        List<MessageTemplate> fallback
) {

    /**
     * Creates a normalized override and copies all lists.
     */
    public DeathOverride {
        roles = roles == null ? List.of() : List.copyOf(roles);
        players = players == null ? List.of() : List.copyOf(players);
        pvp = pvp == null ? List.of() : List.copyOf(pvp);
        zombie = zombie == null ? List.of() : List.copyOf(zombie);
        environment = environment == null ? List.of() : List.copyOf(environment);
        fallback = fallback == null ? List.of() : List.copyOf(fallback);
    }
}
