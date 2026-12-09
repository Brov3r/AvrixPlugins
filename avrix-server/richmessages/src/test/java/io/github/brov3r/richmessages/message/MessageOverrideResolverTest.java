package io.github.brov3r.richmessages.message;

import io.github.brov3r.richmessages.config.DeathOverride;
import io.github.brov3r.richmessages.config.DeathSettings;
import io.github.brov3r.richmessages.config.MessageOverride;
import io.github.brov3r.richmessages.config.MessageTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MessageOverrideResolverTest {

    private static final MessageTemplate DEFAULT = template("default");
    private static final MessageTemplate ROLE = template("role");
    private static final MessageTemplate PLAYER = template("player");

    @Test
    void playerUsernameWinsOverRole() {
        List<MessageOverride> overrides = List.of(
                new MessageOverride(List.of("vip"), List.of(), List.of(ROLE)),
                new MessageOverride(List.of(), List.of("Brov3r"), List.of(PLAYER))
        );

        List<MessageTemplate> resolved = MessageOverrideResolver.resolve(
                overrides,
                List.of(DEFAULT),
                new PlayerIdentity("Brov3r", 1L, "vip")
        );

        assertThat(resolved).containsExactly(PLAYER);
    }

    @Test
    void steamIdMatchesPlayerOverride() {
        List<MessageOverride> overrides = List.of(
                new MessageOverride(List.of(), List.of("76561198000000000"), List.of(PLAYER))
        );

        List<MessageTemplate> resolved = MessageOverrideResolver.resolve(
                overrides,
                List.of(DEFAULT),
                new PlayerIdentity("SomeoneElse", 76561198000000000L, "user")
        );

        assertThat(resolved).containsExactly(PLAYER);
    }

    @Test
    void roleMatchesCaseInsensitively() {
        List<MessageOverride> overrides = List.of(
                new MessageOverride(List.of("VIP"), List.of(), List.of(ROLE))
        );

        List<MessageTemplate> resolved = MessageOverrideResolver.resolve(
                overrides,
                List.of(DEFAULT),
                new PlayerIdentity("Brov3r", 1L, "vip")
        );

        assertThat(resolved).containsExactly(ROLE);
    }

    @Test
    void unmatchedOrMissingIdentityUsesDefaults() {
        List<MessageOverride> overrides = List.of(
                new MessageOverride(List.of("vip"), List.of("Brov3r"), List.of(PLAYER))
        );

        assertThat(MessageOverrideResolver.resolve(
                overrides,
                List.of(DEFAULT),
                new PlayerIdentity("Other", 2L, "user")
        )).containsExactly(DEFAULT);
        assertThat(MessageOverrideResolver.resolve(overrides, List.of(DEFAULT), null))
                .containsExactly(DEFAULT);
    }

    @Test
    void deathOverrideMatchesVictimCause() {
        DeathSettings settings = deathSettings(
                List.of(DEFAULT),
                List.of(new DeathOverride(
                        List.of("vip"),
                        List.of(),
                        List.of(PLAYER),
                        List.of(),
                        List.of(),
                        List.of()
                ))
        );

        List<MessageTemplate> resolved = MessageOverrideResolver.resolveDeath(
                settings,
                "pvp",
                new PlayerIdentity("Brov3r", 1L, "vip")
        );

        assertThat(resolved).containsExactly(PLAYER);
    }

    @Test
    void deathOverrideFallbackIsUsedBeforeTheSectionFallback() {
        MessageTemplate overrideFallback = template("override fallback");
        DeathSettings settings = deathSettings(
                List.of(DEFAULT),
                List.of(new DeathOverride(
                        List.of("vip"),
                        List.of(),
                        List.of(PLAYER),
                        List.of(),
                        List.of(),
                        List.of(overrideFallback)
                ))
        );

        List<MessageTemplate> resolved = MessageOverrideResolver.resolveDeath(
                settings,
                "zombie",
                new PlayerIdentity("Brov3r", 1L, "vip")
        );

        assertThat(resolved).containsExactly(overrideFallback);
    }

    @Test
    void deathRoleOverrideFallbackIsUsedBeforeTheSectionFallback() {
        MessageTemplate overrideFallback = template("role fallback");
        DeathSettings settings = deathSettings(
                List.of(DEFAULT),
                List.of(new DeathOverride(
                        List.of("vip"),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(overrideFallback)
                ))
        );

        assertThat(MessageOverrideResolver.resolveDeath(
                settings,
                "zombie",
                new PlayerIdentity("Brov3r", 1L, "vip")
        )).containsExactly(overrideFallback);
    }

    @Test
    void deathOverrideWithoutAnyFallbackUsesTheSectionCause() {
        DeathSettings settings = deathSettings(
                List.of(DEFAULT),
                List.of(new DeathOverride(
                        List.of("vip"),
                        List.of(),
                        List.of(PLAYER),
                        List.of(),
                        List.of(),
                        List.of()
                ))
        );

        List<MessageTemplate> resolved = MessageOverrideResolver.resolveDeath(
                settings,
                "zombie",
                new PlayerIdentity("Brov3r", 1L, "vip")
        );

        assertThat(resolved).containsExactly(DEFAULT);
    }

    @Test
    void emptyOverrideMessagesUseDefaults() {
        List<MessageOverride> overrides = List.of(
                new MessageOverride(List.of(), List.of("Brov3r"), List.of())
        );

        assertThat(MessageOverrideResolver.resolve(
                overrides,
                List.of(DEFAULT),
                new PlayerIdentity("Brov3r", 1L, "user")
        )).containsExactly(DEFAULT);
    }

    @Test
    void emptyOverrideListUsesDefaults() {
        assertThat(MessageOverrideResolver.resolve(
                List.of(),
                List.of(DEFAULT),
                new PlayerIdentity("Brov3r", 1L, "vip")
        )).containsExactly(DEFAULT);
    }

    @Test
    void usernameMatchingIsCaseInsensitive() {
        List<MessageOverride> overrides = List.of(
                new MessageOverride(List.of(), List.of("brov3r"), List.of(PLAYER))
        );

        assertThat(MessageOverrideResolver.resolve(
                overrides,
                List.of(DEFAULT),
                new PlayerIdentity("BROV3R", 1L, "user")
        )).containsExactly(PLAYER);
    }

    @Test
    void firstMatchingPlayerOverrideWins() {
        MessageTemplate first = template("first");
        MessageTemplate second = template("second");
        List<MessageOverride> overrides = List.of(
                new MessageOverride(List.of(), List.of("Brov3r"), List.of(first)),
                new MessageOverride(List.of(), List.of("Brov3r"), List.of(second))
        );

        assertThat(MessageOverrideResolver.resolve(
                overrides,
                List.of(DEFAULT),
                new PlayerIdentity("Brov3r", 1L, "user")
        )).containsExactly(first);
    }

    @Test
    void steamIdMismatchUsesDefaults() {
        List<MessageOverride> overrides = List.of(
                new MessageOverride(List.of(), List.of("76561198000000000"), List.of(PLAYER))
        );

        assertThat(MessageOverrideResolver.resolve(
                overrides,
                List.of(DEFAULT),
                new PlayerIdentity("Brov3r", 1L, "user")
        )).containsExactly(DEFAULT);
    }

    @Test
    void blankRoleDoesNotMatch() {
        List<MessageOverride> overrides = List.of(
                new MessageOverride(List.of(" "), List.of(), List.of(ROLE))
        );

        assertThat(MessageOverrideResolver.resolve(
                overrides,
                List.of(DEFAULT),
                new PlayerIdentity("Brov3r", 1L, "")
        )).containsExactly(DEFAULT);
    }

    @Test
    void deathOverrideMatchesPlayerBeforeRole() {
        DeathSettings settings = deathSettings(
                List.of(DEFAULT),
                List.of(
                        new DeathOverride(List.of("vip"), List.of(), List.of(ROLE), List.of(), List.of(), List.of()),
                        new DeathOverride(List.of(), List.of("Brov3r"), List.of(PLAYER), List.of(),
                                List.of(), List.of())
                )
        );

        assertThat(MessageOverrideResolver.resolveDeath(
                settings,
                "pvp",
                new PlayerIdentity("Brov3r", 1L, "vip")
        )).containsExactly(PLAYER);
    }

    @Test
    void fireCauseUsesEnvironmentOverride() {
        MessageTemplate environment = template("environment");
        DeathSettings settings = deathSettings(
                List.of(DEFAULT),
                List.of(new DeathOverride(List.of("vip"), List.of(), List.of(), List.of(),
                        List.of(environment), List.of()))
        );

        assertThat(MessageOverrideResolver.resolveDeath(
                settings,
                "fire",
                new PlayerIdentity("Brov3r", 1L, "vip")
        )).containsExactly(environment);
    }

    @Test
    void deathUsesFallbackWhenCauseListIsEmpty() {
        MessageTemplate fallback = template("fallback");
        DeathSettings settings = new DeathSettings(
                true,
                true,
                List.of(DEFAULT),
                List.of(),
                List.of(DEFAULT),
                List.of(fallback),
                List.of()
        );

        assertThat(MessageOverrideResolver.resolveDeath(
                settings,
                "zombie",
                new PlayerIdentity("Brov3r", 1L, "vip")
        )).containsExactly(fallback);
    }

    private static DeathSettings deathSettings(List<MessageTemplate> zombie, List<DeathOverride> overrides) {
        return new DeathSettings(
                true,
                true,
                List.of(DEFAULT),
                zombie,
                List.of(DEFAULT),
                List.of(DEFAULT),
                overrides
        );
    }

    private static MessageTemplate template(String text) {
        return new MessageTemplate(text, "");
    }
}
