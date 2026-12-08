package io.github.brov3r.richmessages.config;

import org.spongepowered.configurate.objectmapping.ConfigSerializable;

/**
 * Root RichMessages configuration.
 *
 * @param general       shared text and color settings
 * @param join          messages broadcast when a player joins
 * @param leave         messages broadcast when a player leaves
 * @param death         death messages grouped by cause
 * @param kill          messages broadcast for player-versus-player kills
 * @param motd          private message of the day sent on join
 * @param advertisements periodic chat advertisements
 */
@ConfigSerializable
public record RichMessagesConfig(
        GeneralSettings general,
        MessageSection join,
        MessageSection leave,
        DeathSettings death,
        MessageSection kill,
        MotdSettings motd,
        AdvertisementSettings advertisements
) {

    /**
     * Creates a configuration with disabled defaults for omitted sections.
     */
    public RichMessagesConfig {
        if (general == null) {
            general = GeneralSettings.defaults();
        }
        if (join == null) {
            join = MessageSection.disabled();
        }
        if (leave == null) {
            leave = MessageSection.disabled();
        }
        if (death == null) {
            death = DeathSettings.disabled();
        }
        if (kill == null) {
            kill = MessageSection.disabled();
        }
        if (motd == null) {
            motd = MotdSettings.disabled();
        }
        if (advertisements == null) {
            advertisements = AdvertisementSettings.disabled();
        }
    }
}
