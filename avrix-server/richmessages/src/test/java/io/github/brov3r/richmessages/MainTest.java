package io.github.brov3r.richmessages;

import io.github.brov3r.richmessages.config.DeathOverride;
import io.github.brov3r.richmessages.config.DeathSettings;
import io.github.brov3r.richmessages.config.MessageOverride;
import io.github.brov3r.richmessages.config.MessageTemplate;
import io.github.brov3r.richmessages.config.MotdSettings;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class MainTest {
    private static final MessageTemplate MESSAGE = new MessageTemplate("message", "");
    private static final MessageTemplate BLANK = new MessageTemplate("   ", "");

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
    void blankMotdVariantsAndOverridesDoNotSuppressTheVanillaWelcome() {
        MotdSettings blankDefault = new MotdSettings(true, true, true, List.of(BLANK), List.of());
        MotdSettings blankOverride = new MotdSettings(
                true,
                true,
                true,
                List.of(),
                List.of(new MessageOverride(List.of("vip"), List.of(), List.of(BLANK)))
        );
        MotdSettings blankSelector = new MotdSettings(
                true,
                true,
                true,
                List.of(),
                List.of(new MessageOverride(List.of(" "), List.of(""), List.of(MESSAGE)))
        );

        assertThat(Main.shouldDisableVanillaMotd(blankDefault)).isFalse();
        assertThat(Main.shouldDisableVanillaMotd(blankOverride)).isFalse();
        assertThat(Main.shouldDisableVanillaMotd(blankSelector)).isFalse();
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

    @Test
    void blankDeathVariantsAndOverridesDoNotSuppressVanillaAnnouncements() {
        DeathSettings blankDefaults = new DeathSettings(
                true, true, List.of(BLANK), List.of(BLANK), List.of(BLANK), List.of(BLANK),
                List.of(), List.of(BLANK), List.of(BLANK));
        DeathSettings blankOverride = new DeathSettings(
                true, true, List.of(), List.of(), List.of(), List.of(),
                List.of(new DeathOverride(List.of(), List.of("Brov3r"), List.of(BLANK), List.of(BLANK),
                        List.of(BLANK), List.of(BLANK), List.of(BLANK), List.of(BLANK))),
                List.of(), List.of());
        DeathSettings blankSelector = new DeathSettings(
                true, true, List.of(), List.of(), List.of(), List.of(),
                List.of(new DeathOverride(List.of(" "), List.of(""), List.of(MESSAGE), List.of(),
                        List.of(), List.of(), List.of(), List.of())),
                List.of(), List.of());

        assertThat(Main.shouldSuppressVanillaDeath(blankDefaults)).isFalse();
        assertThat(Main.shouldSuppressVanillaDeath(blankOverride)).isFalse();
        assertThat(Main.shouldSuppressVanillaDeath(blankSelector)).isFalse();
    }

    @Test
    void fireAndFallVariantsSuppressVanillaAnnouncements() {
        DeathSettings defaultFire = new DeathSettings(
                true, true, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(MESSAGE), List.of());
        DeathSettings defaultFall = new DeathSettings(
                true, true, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(MESSAGE));
        DeathSettings overrideFire = new DeathSettings(
                true, true, List.of(), List.of(), List.of(), List.of(),
                List.of(new DeathOverride(List.of("vip"), List.of(), List.of(), List.of(),
                        List.of(), List.of(), List.of(MESSAGE), List.of())),
                List.of(), List.of());
        DeathSettings overrideFall = new DeathSettings(
                true, true, List.of(), List.of(), List.of(), List.of(),
                List.of(new DeathOverride(List.of(), List.of("Brov3r"), List.of(), List.of(),
                        List.of(), List.of(), List.of(), List.of(MESSAGE))),
                List.of(), List.of());

        assertThat(Main.shouldSuppressVanillaDeath(defaultFire)).isTrue();
        assertThat(Main.shouldSuppressVanillaDeath(defaultFall)).isTrue();
        assertThat(Main.shouldSuppressVanillaDeath(overrideFire)).isTrue();
        assertThat(Main.shouldSuppressVanillaDeath(overrideFall)).isTrue();
    }

    @Test
    void cleanupAttemptsEveryTaskAndRethrowsTheFirstFailure() {
        RuntimeException firstFailure = new RuntimeException("cancel failed");
        RuntimeException secondFailure = new RuntimeException("unregister failed");
        List<String> calls = new ArrayList<>();

        Throwable thrown = catchThrowable(() -> Main.runCleanup(
                () -> {
                    calls.add("cancel");
                    throw firstFailure;
                },
                () -> {
                    calls.add("unregister");
                    throw secondFailure;
                },
                () -> calls.add("unload")));

        assertThat(thrown).isSameAs(firstFailure);
        assertThat(thrown.getSuppressed()).containsExactly(secondFailure);
        assertThat(calls).containsExactly("cancel", "unregister", "unload");
    }
}
