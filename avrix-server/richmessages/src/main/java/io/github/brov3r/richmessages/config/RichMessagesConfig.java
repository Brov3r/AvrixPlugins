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
 * @param kick          messages broadcast when a player is kicked
 * @param ban           messages broadcast when a player is banned
 */
@ConfigSerializable
public record RichMessagesConfig(
        GeneralSettings general,
        MessageSection join,
        MessageSection leave,
        DeathSettings death,
        MessageSection kill,
        MotdSettings motd,
        AdvertisementSettings advertisements,
        MessageSection kick,
        MessageSection ban
) {

    /**
     * Creates a configuration with disabled defaults for omitted sections.
     *
     * @param general        shared text and color settings; {@code null} falls back
     *                       to {@link GeneralSettings#defaults()}
     * @param join           messages broadcast when a player joins; {@code null}
     *                       becomes a disabled section
     * @param leave          messages broadcast when a player leaves; {@code null}
     *                       becomes a disabled section
     * @param death          death messages grouped by cause; {@code null} falls back
     *                       to {@link DeathSettings#disabled()}
     * @param kill           messages broadcast for player-versus-player kills;
     *                       {@code null} becomes a disabled section
     * @param motd           private message of the day sent on join; {@code null}
     *                       falls back to {@link MotdSettings#disabled()}
     * @param advertisements periodic chat advertisements; {@code null} falls back
     *                       to {@link AdvertisementSettings#disabled()}
     * @param kick           messages broadcast when a player is kicked; {@code null}
     *                       becomes a disabled section
     * @param ban            messages broadcast when a player is banned; {@code null}
     *                       becomes a disabled section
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
        if (kick == null) {
            kick = MessageSection.disabled();
        }
        if (ban == null) {
            ban = MessageSection.disabled();
        }
    }

    /**
     * Creates a configuration without kick and ban sections, which become disabled.
     *
     * @param general        shared text and color settings; {@code null} falls back
     *                       to {@link GeneralSettings#defaults()}
     * @param join           messages broadcast when a player joins; {@code null}
     *                       becomes a disabled section
     * @param leave          messages broadcast when a player leaves; {@code null}
     *                       becomes a disabled section
     * @param death          death messages grouped by cause; {@code null} falls back
     *                       to {@link DeathSettings#disabled()}
     * @param kill           messages broadcast for player-versus-player kills;
     *                       {@code null} becomes a disabled section
     * @param motd           private message of the day sent on join; {@code null}
     *                       falls back to {@link MotdSettings#disabled()}
     * @param advertisements periodic chat advertisements; {@code null} falls back
     *                       to {@link AdvertisementSettings#disabled()}
     */
    public RichMessagesConfig(
            GeneralSettings general,
            MessageSection join,
            MessageSection leave,
            DeathSettings death,
            MessageSection kill,
            MotdSettings motd,
            AdvertisementSettings advertisements
    ) {
        this(general, join, leave, death, kill, motd, advertisements, null, null);
    }
}
