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
 * @param environment  death variants for vehicles and other non-character causes
 * @param fallback     variants used when the specific cause has no messages
 * @param overrides    victim role- and player-specific variants; player matches take precedence
 * @param fire         death variants for a victim burning at death; empty means the environment variants apply
 * @param fall         death variants for fall damage; empty means the environment variants apply
 */
@ConfigSerializable
public record DeathSettings(
        boolean enabled,
        boolean skipWhenKill,
        List<MessageTemplate> pvp,
        List<MessageTemplate> zombie,
        List<MessageTemplate> environment,
        List<MessageTemplate> fallback,
        List<DeathOverride> overrides,
        List<MessageTemplate> fire,
        List<MessageTemplate> fall
) {

    /**
     * Creates death settings and copies all variant lists.
     *
     * @param enabled      whether death messages are active
     * @param skipWhenKill whether a PvP death is skipped when the kill section also announced it
     * @param pvp          death variants for a player killer
     * @param zombie       death variants for a zombie killer
     * @param environment  death variants for vehicles and other non-character causes
     * @param fallback     variants used when the specific cause has no messages
     * @param overrides    victim role- and player-specific variants
     * @param fire         death variants for a victim burning at death
     * @param fall         death variants for fall damage
     */
    public DeathSettings {
        pvp = pvp == null ? List.of() : List.copyOf(pvp);
        zombie = zombie == null ? List.of() : List.copyOf(zombie);
        environment = environment == null ? List.of() : List.copyOf(environment);
        fallback = fallback == null ? List.of() : List.copyOf(fallback);
        overrides = overrides == null ? List.of() : List.copyOf(overrides);
        fire = fire == null ? List.of() : List.copyOf(fire);
        fall = fall == null ? List.of() : List.copyOf(fall);
    }

    /**
     * Creates death settings without dedicated fire and fall variants.
     * <p>
     * Both variant lists are empty, so fire and fall deaths use the environment variants.
     *
     * @param enabled      whether death messages are active
     * @param skipWhenKill whether a PvP death is skipped after a kill message
     * @param pvp          death variants for a player killer
     * @param zombie       death variants for a zombie killer
     * @param environment  death variants for environmental causes
     * @param fallback     variants used when the specific cause has no messages
     * @param overrides    victim role- and player-specific variants
     */
    public DeathSettings(
            boolean enabled,
            boolean skipWhenKill,
            List<MessageTemplate> pvp,
            List<MessageTemplate> zombie,
            List<MessageTemplate> environment,
            List<MessageTemplate> fallback,
            List<DeathOverride> overrides
    ) {
        this(enabled, skipWhenKill, pvp, zombie, environment, fallback, overrides, List.of(), List.of());
    }

    /**
     * Creates death settings without victim overrides and without dedicated fire and fall variants.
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
        this(enabled, skipWhenKill, pvp, zombie, environment, fallback, List.of(), List.of(), List.of());
    }

    /**
     * Returns disabled death settings without messages.
     *
     * @return empty death settings
     */
    public static DeathSettings disabled() {
        return new DeathSettings(
                false, true, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
