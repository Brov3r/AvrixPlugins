package io.github.brov3r.richmessages.config;

import org.spongepowered.configurate.objectmapping.ConfigSerializable;

import java.util.List;

/**
 * Death message variants split by the resolved cause of death.
 *
 * @param enabled      whether death messages are active
 * @param skipWhenKill whether a PvP death is skipped when the kill section also announced it
 * @param pvp          death variants for a player killer
 * @param zombie       death variants for a zombie killer
 * @param environment  death variants for fire, falling, vehicles, and other non-character causes
 * @param fallback     variants used when the specific cause has no messages
 * @param overrides    victim role- and player-specific variants; player matches take precedence
 */
@ConfigSerializable
public record DeathSettings(
        boolean enabled,
        boolean skipWhenKill,
        List<MessageTemplate> pvp,
        List<MessageTemplate> zombie,
        List<MessageTemplate> environment,
        List<MessageTemplate> fallback,
        List<DeathOverride> overrides
) {

    /**
     * Creates death settings and copies all variant lists.
     */
    public DeathSettings {
        pvp = pvp == null ? List.of() : List.copyOf(pvp);
        zombie = zombie == null ? List.of() : List.copyOf(zombie);
        environment = environment == null ? List.of() : List.copyOf(environment);
        fallback = fallback == null ? List.of() : List.copyOf(fallback);
        overrides = overrides == null ? List.of() : List.copyOf(overrides);
    }

    /**
     * Creates death settings without victim overrides.
     *
     * @param enabled      whether death messages are active
     * @param skipWhenKill whether a PvP death is skipped after a kill message
     * @param pvp          death variants for a player killer
     * @param zombie       death variants for a zombie killer
     * @param environment  death variants for environmental causes
     * @param fallback     variants used when the specific cause has no messages
     */
    public DeathSettings(
            boolean enabled,
            boolean skipWhenKill,
            List<MessageTemplate> pvp,
            List<MessageTemplate> zombie,
            List<MessageTemplate> environment,
            List<MessageTemplate> fallback
    ) {
        this(enabled, skipWhenKill, pvp, zombie, environment, fallback, List.of());
    }

    /**
     * Returns disabled death settings without messages.
     *
     * @return empty death settings
     */
    public static DeathSettings disabled() {
        return new DeathSettings(false, true, List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
