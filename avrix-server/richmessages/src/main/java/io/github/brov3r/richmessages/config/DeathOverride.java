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
 * @param environment replacement variants for vehicles and other environmental deaths
 * @param fallback    replacement variants used when the cause has no messages
 * @param fire        replacement variants for a victim burning at death; empty means {@code environment} applies
 * @param fall        replacement variants for fall damage; empty means {@code environment} applies
 */
@ConfigSerializable
public record DeathOverride(
        List<String> roles,
        List<String> players,
        List<MessageTemplate> pvp,
        List<MessageTemplate> zombie,
        List<MessageTemplate> environment,
        List<MessageTemplate> fallback,
        List<MessageTemplate> fire,
        List<MessageTemplate> fall
) {

    /**
     * Creates a normalized override and copies all lists.
     *
     * @param roles       role names matched case-insensitively
     * @param players     usernames or SteamIDs matched case-insensitively
     * @param pvp         replacement variants for a player killer
     * @param zombie      replacement variants for a zombie killer
     * @param environment replacement variants for environmental deaths
     * @param fallback    replacement variants used when the cause has no messages
     * @param fire        replacement variants for a victim burning at death
     * @param fall        replacement variants for fall damage
     */
    public DeathOverride {
        roles = roles == null ? List.of() : List.copyOf(roles);
        players = players == null ? List.of() : List.copyOf(players);
        pvp = pvp == null ? List.of() : List.copyOf(pvp);
        zombie = zombie == null ? List.of() : List.copyOf(zombie);
        environment = environment == null ? List.of() : List.copyOf(environment);
        fallback = fallback == null ? List.of() : List.copyOf(fallback);
        fire = fire == null ? List.of() : List.copyOf(fire);
        fall = fall == null ? List.of() : List.copyOf(fall);
    }

    /**
     * Creates an override without dedicated fire and fall variants.
     * <p>
     * Both variant lists are empty, so fire and fall deaths use the environment variants.
     *
     * @param roles       role names matched case-insensitively
     * @param players     usernames or SteamIDs matched case-insensitively
     * @param pvp         replacement variants for a player killer
     * @param zombie      replacement variants for a zombie killer
     * @param environment replacement variants for environmental deaths
     * @param fallback    replacement variants used when the cause has no messages
     */
    public DeathOverride(
            List<String> roles,
            List<String> players,
            List<MessageTemplate> pvp,
            List<MessageTemplate> zombie,
            List<MessageTemplate> environment,
            List<MessageTemplate> fallback
    ) {
        this(roles, players, pvp, zombie, environment, fallback, List.of(), List.of());
    }
}
