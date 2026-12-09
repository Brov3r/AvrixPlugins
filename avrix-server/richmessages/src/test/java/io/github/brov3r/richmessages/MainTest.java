package io.github.brov3r.richmessages;

import io.github.brov3r.richmessages.config.DeathOverride;
import io.github.brov3r.richmessages.config.DeathSettings;
import io.github.brov3r.richmessages.config.MessageOverride;
import io.github.brov3r.richmessages.config.MessageTemplate;
import io.github.brov3r.richmessages.config.MotdSettings;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MainTest {
    private static final MessageTemplate MESSAGE = new MessageTemplate("message", "");

    @Test
    void motdOverrideMessagesSuppressTheVanillaWelcome() {
        MotdSettings overrideOnly = new MotdSettings(
                true,
                true,
                true,
                List.of(),
                List.of(new MessageOverride(List.of("vip"), List.of(), List.of(MESSAGE)))
        );

        assertThat(Main.shouldDisableVanillaMotd(overrideOnly)).isTrue();
    }

    @Test
    void motdWithoutAnyConfiguredMessagesKeepsTheVanillaWelcome() {
        MotdSettings empty = new MotdSettings(true, true, true, List.of(), List.of());
        MotdSettings disabled = new MotdSettings(false, true, true, List.of(MESSAGE), List.of());
        MotdSettings vanillaAllowed = new MotdSettings(true, false, true, List.of(MESSAGE), List.of());

        assertThat(Main.shouldDisableVanillaMotd(empty)).isFalse();
        assertThat(Main.shouldDisableVanillaMotd(disabled)).isFalse();
        assertThat(Main.shouldDisableVanillaMotd(vanillaAllowed)).isFalse();
    }

    @Test
    void vanillaDeathAnnouncementsAreSuppressedOnlyWhenDeathMessagesExist() {
        DeathSettings defaultMessages = new DeathSettings(
                true, true, List.of(), List.of(MESSAGE), List.of(), List.of());
        DeathSettings overrideOnly = new DeathSettings(
                true, true, List.of(), List.of(), List.of(), List.of(),
                List.of(new DeathOverride(List.of(), List.of("Brov3r"), List.of(), List.of(),
                        List.of(), List.of(MESSAGE))));
        DeathSettings noMessages = new DeathSettings(
                true, true, List.of(), List.of(), List.of(), List.of());
        DeathSettings disabled = new DeathSettings(
                false, true, List.of(), List.of(MESSAGE), List.of(), List.of());

        assertThat(Main.shouldSuppressVanillaDeath(defaultMessages)).isTrue();
        assertThat(Main.shouldSuppressVanillaDeath(overrideOnly)).isTrue();
        assertThat(Main.shouldSuppressVanillaDeath(noMessages)).isFalse();
        assertThat(Main.shouldSuppressVanillaDeath(disabled)).isFalse();
    }
}
