package io.github.brov3r.richmessages.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigModelsTest {

    @Test
    void normalizesGeneralSettings() {
        GeneralSettings settings = new GeneralSettings(true, null, " ", "", null, null, " ");

        assertThat(settings.colorsEnabled()).isTrue();
        assertThat(settings.defaultColor()).isEmpty();
        assertThat(settings.bareHands()).isEqualTo("Bare hands");
        assertThat(settings.unknownAttacker()).isEqualTo("Unknown");
        assertThat(settings.zombieAttacker()).isEqualTo("Zombie");
        assertThat(settings.environmentAttacker()).isEqualTo("Environment");
        assertThat(settings.distanceFormat()).isEqualTo("%.1f");
    }

    @Test
    void normalizesAdvertisementSettings() {
        AdvertisementSettings settings = new AdvertisementSettings(true, 0, 0, " ", null);

        assertThat(settings.intervalSeconds()).isEqualTo(300);
        assertThat(settings.initialDelaySeconds()).isEqualTo(300);
        assertThat(settings.order()).isEqualTo("random");
        assertThat(settings.sequential()).isFalse();
        assertThat(settings.messages()).isEmpty();
    }

    @Test
    void trimsAndLowercasesAdvertisementOrder() {
        AdvertisementSettings settings = new AdvertisementSettings(
                true, 10, 5, " SEQUENTIAL ", List.of(new MessageTemplate("message", "")));

        assertThat(settings.order()).isEqualTo("sequential");
        assertThat(settings.sequential()).isTrue();
        assertThat(settings.initialDelaySeconds()).isEqualTo(5);
    }

    @Test
    void normalizesMessageTemplate() {
        MessageTemplate template = new MessageTemplate(null, null);

        assertThat(template.text()).isEmpty();
        assertThat(template.color()).isEmpty();
    }

    @Test
    void normalizesNullOverrideLists() {
        MessageOverride override = new MessageOverride(null, null, null);
        assertThat(override.roles()).isEmpty();
        assertThat(override.players()).isEmpty();
        assertThat(override.messages()).isEmpty();

        DeathOverride death = new DeathOverride(null, null, null, null, null, null);
        assertThat(death.roles()).isEmpty();
        assertThat(death.players()).isEmpty();
        assertThat(death.pvp()).isEmpty();
        assertThat(death.zombie()).isEmpty();
        assertThat(death.environment()).isEmpty();
        assertThat(death.fallback()).isEmpty();
        assertThat(death.fire()).isEmpty();
        assertThat(death.fall()).isEmpty();
    }

    @Test
    void convenienceConstructorsHaveNoOverrides() {
        MessageTemplate template = new MessageTemplate("message", "");
        MessageSection section = new MessageSection(true, List.of(template));
        MotdSettings motd = new MotdSettings(true, false, false, List.of(template));
        DeathSettings death = new DeathSettings(
                true, true, List.of(template), List.of(template), List.of(template), List.of(template));

        assertThat(section.overrides()).isEmpty();
        assertThat(motd.overrides()).isEmpty();
        assertThat(death.overrides()).isEmpty();
    }

    @Test
    void legacyConstructorsHaveNoFireOrFallVariants() {
        MessageTemplate template = new MessageTemplate("message", "");
        DeathSettings withOverrides = new DeathSettings(
                true, true, List.of(template), List.of(template), List.of(template),
                List.of(template), List.of());
        DeathSettings withoutOverrides = new DeathSettings(
                true, true, List.of(template), List.of(template), List.of(template), List.of(template));

        assertThat(withOverrides.fire()).isEmpty();
        assertThat(withOverrides.fall()).isEmpty();
        assertThat(withoutOverrides.fire()).isEmpty();
        assertThat(withoutOverrides.fall()).isEmpty();
        assertThat(withoutOverrides.overrides()).isEmpty();
    }

    @Test
    void disabledSectionsHaveNoMessages() {
        assertThat(MessageSection.disabled().enabled()).isFalse();
        assertThat(MessageSection.disabled().messages()).isEmpty();
        assertThat(MessageSection.disabled().overrides()).isEmpty();
        assertThat(DeathSettings.disabled().enabled()).isFalse();
        assertThat(DeathSettings.disabled().pvp()).isEmpty();
        assertThat(DeathSettings.disabled().zombie()).isEmpty();
        assertThat(DeathSettings.disabled().environment()).isEmpty();
        assertThat(DeathSettings.disabled().fallback()).isEmpty();
        assertThat(DeathSettings.disabled().overrides()).isEmpty();
        assertThat(DeathSettings.disabled().fire()).isEmpty();
        assertThat(DeathSettings.disabled().fall()).isEmpty();
        assertThat(MotdSettings.disabled().enabled()).isFalse();
        assertThat(MotdSettings.disabled().sendAll()).isFalse();
        assertThat(MotdSettings.disabled().messages()).isEmpty();
        assertThat(MotdSettings.disabled().overrides()).isEmpty();
        assertThat(AdvertisementSettings.disabled().enabled()).isFalse();
        assertThat(AdvertisementSettings.disabled().messages()).isEmpty();
        assertThat(AdvertisementSettings.disabled().initialDelaySeconds()).isEqualTo(300);
    }

    @Test
    void omittedSectionsUseSafeDefaults() {
        RichMessagesConfig config = new RichMessagesConfig(null, null, null, null, null, null, null);

        assertThat(config.general().colorsEnabled()).isTrue();
        assertThat(config.join().enabled()).isFalse();
        assertThat(config.leave().enabled()).isFalse();
        assertThat(config.death().enabled()).isFalse();
        assertThat(config.kill().enabled()).isFalse();
        assertThat(config.motd().enabled()).isFalse();
        assertThat(config.advertisements().enabled()).isFalse();
    }
}
