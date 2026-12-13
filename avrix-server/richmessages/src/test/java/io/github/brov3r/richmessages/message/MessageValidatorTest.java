package io.github.brov3r.richmessages.message;

import io.github.brov3r.richmessages.config.AdvertisementSettings;
import io.github.brov3r.richmessages.config.DeathOverride;
import io.github.brov3r.richmessages.config.DeathSettings;
import io.github.brov3r.richmessages.config.GeneralSettings;
import io.github.brov3r.richmessages.config.MessageOverride;
import io.github.brov3r.richmessages.config.MessageSection;
import io.github.brov3r.richmessages.config.MessageTemplate;
import io.github.brov3r.richmessages.config.MotdSettings;
import io.github.brov3r.richmessages.config.RichMessagesConfig;
import io.github.brov3r.richmessages.text.TextChunker;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MessageValidatorTest {

    @Test
    void removesBlankTemplatesButPreservesIdentitiesAndSections() {
        MessageSection join = new MessageSection(
                true,
                List.of(template(" "), template("kept"), template("")),
                List.of(new MessageOverride(
                        List.of("vip"),
                        List.of("Brov3r"),
                        List.of(template(""), template("override"))
                ))
        );

        RichMessagesConfig validated = MessageValidator.validate(
                new RichMessagesConfig(general("%.1f"), join, null, null, null, null, null));

        assertThat(validated.join().enabled()).isTrue();
        assertThat(validated.join().messages()).extracting(MessageTemplate::text).containsExactly("kept");
        assertThat(validated.join().overrides()).hasSize(1);
        MessageOverride override = validated.join().overrides().getFirst();
        assertThat(override.roles()).containsExactly("vip");
        assertThat(override.players()).containsExactly("Brov3r");
        assertThat(override.messages()).extracting(MessageTemplate::text).containsExactly("override");
    }

    @Test
    void blankOverrideMessagesFallBackToSectionDefaults() {
        MessageSection join = new MessageSection(
                true,
                List.of(template("default")),
                List.of(new MessageOverride(List.of(), List.of("Brov3r"), List.of(template(" "))))
        );

        RichMessagesConfig validated = MessageValidator.validate(
                new RichMessagesConfig(null, join, null, null, null, null, null));

        assertThat(validated.join().overrides().getFirst().messages()).isEmpty();
        assertThat(MessageOverrideResolver.resolve(
                validated.join().overrides(),
                validated.join().messages(),
                new PlayerIdentity("Brov3r", 1L, "user")
        )).extracting(MessageTemplate::text).containsExactly("default");
    }

    @Test
    void blankCauseMessagesFallBackToConfiguredDeathFallback() {
        DeathSettings death = new DeathSettings(
                true,
                true,
                List.of(template("pvp")),
                List.of(template(" ")),
                List.of(template("")),
                List.of(template("fallback")),
                List.of(),
                List.of(template("")),
                List.of(template(" "))
        );

        RichMessagesConfig validated = MessageValidator.validate(
                new RichMessagesConfig(null, null, null, death, null, null, null));

        assertThat(validated.death().zombie()).isEmpty();
        assertThat(validated.death().environment()).isEmpty();
        assertThat(validated.death().fire()).isEmpty();
        assertThat(validated.death().fall()).isEmpty();
        assertThat(validated.death().fallback()).extracting(MessageTemplate::text)
                .containsExactly("fallback");
        assertThat(MessageOverrideResolver.resolveDeath(validated.death(), "zombie", null))
                .extracting(MessageTemplate::text).containsExactly("fallback");
    }

    @Test
    void blankDeathOverrideCauseUsesTheOverrideFallback() {
        DeathOverride override = new DeathOverride(
                List.of("vip"),
                List.of(),
                List.of(template("pvp")),
                List.of(template(" ")),
                List.of(),
                List.of(template("override fallback")),
                List.of(),
                List.of(template(""))
        );
        DeathSettings death = new DeathSettings(
                true,
                true,
                List.of(),
                List.of(),
                List.of(),
                List.of(template("section fallback")),
                List.of(override),
                List.of(),
                List.of()
        );

        RichMessagesConfig validated = MessageValidator.validate(
                new RichMessagesConfig(null, null, null, death, null, null, null));

        DeathOverride normalized = validated.death().overrides().getFirst();
        assertThat(normalized.roles()).containsExactly("vip");
        assertThat(normalized.zombie()).isEmpty();
        assertThat(normalized.fall()).isEmpty();
        assertThat(MessageOverrideResolver.resolveDeath(
                validated.death(),
                "zombie",
                new PlayerIdentity("Brov3r", 1L, "vip")
        )).extracting(MessageTemplate::text).containsExactly("override fallback");
    }

    @Test
    void legacyConfigurationReportsOnlyZombieUncoveredWhileFireAndFallUseEnvironment() {
        DeathSettings legacy = new DeathSettings(
                true,
                true,
                List.of(template("pvp")),
                List.of(),
                List.of(template("environment")),
                List.of()
        );

        assertThat(MessageValidator.uncoveredCauses(legacy)).containsExactly("zombie");
    }

    @Test
    void selectorlessOverridesAreDroppedAndDoNotSuppressVanilla() {
        MessageSection join = new MessageSection(
                true,
                List.of(template("join")),
                List.of(new MessageOverride(List.of(" "), List.of(), List.of(template("ignored"))))
        );
        DeathSettings death = new DeathSettings(
                true,
                true,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new DeathOverride(List.of(), List.of(), List.of(template("ignored")),
                        List.of(), List.of(), List.of(), List.of(), List.of())),
                List.of(),
                List.of()
        );

        RichMessagesConfig validated = MessageValidator.validate(
                new RichMessagesConfig(null, join, null, death, null, null, null));

        assertThat(MessageValidator.uncoveredCauses(death)).isEmpty();
        assertThat(validated.join().overrides()).isEmpty();
        assertThat(validated.death().overrides()).isEmpty();
        assertThat(MessageValidator.uncoveredCauses(validated.death())).isEmpty();
    }

    @Test
    void preservesUnrelatedSettingsAndReplacesOnlyTheDistanceFormat() {
        GeneralSettings general = general("%d");
        MotdSettings motd = new MotdSettings(true, true, false, List.of(template("motd")));
        AdvertisementSettings advertisements = new AdvertisementSettings(
                true, 15, 5, "sequential", List.of(template("advertisement")));

        RichMessagesConfig validated = MessageValidator.validate(
                new RichMessagesConfig(general, null, null, null, null, motd, advertisements));

        assertThat(validated.general().colorsEnabled()).isTrue();
        assertThat(validated.general().defaultColor()).isEqualTo("#FFFFFF");
        assertThat(validated.general().bareHands()).isEqualTo("Bare hands");
        assertThat(validated.general().unknownAttacker()).isEqualTo("Unknown");
        assertThat(validated.general().zombieAttacker()).isEqualTo("Zombie");
        assertThat(validated.general().environmentAttacker()).isEqualTo("Environment");
        assertThat(validated.general().distanceFormat()).isEqualTo("%.1f");
        assertThat(validated.motd().disableVanilla()).isTrue();
        assertThat(validated.motd().sendAll()).isFalse();
        assertThat(validated.advertisements().intervalSeconds()).isEqualTo(15);
        assertThat(validated.advertisements().initialDelaySeconds()).isEqualTo(5);
        assertThat(validated.advertisements().order()).isEqualTo("sequential");
        assertThat(validated.advertisements().messages()).extracting(MessageTemplate::text)
                .containsExactly("advertisement");
    }

    @Test
    void acceptsSingleFloatingPointConversionsWithLiteralsAndEscapedPercents() {
        assertThat(MessageValidator.normalizeDistanceFormat("%.1f")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%1$.2f")).isEqualTo("%1$.2f");
        assertThat(MessageValidator.normalizeDistanceFormat("tiles: %.1f")).isEqualTo("tiles: %.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%+08.2e")).isEqualTo("%+08.2e");
        assertThat(MessageValidator.normalizeDistanceFormat("%.3g")).isEqualTo("%.3g");
        assertThat(MessageValidator.normalizeDistanceFormat("%.3E")).isEqualTo("%.3E");
        assertThat(MessageValidator.normalizeDistanceFormat("distance %.1f%%")).isEqualTo("distance %.1f%%");
    }

    @Test
    void boundsDistanceWidthAndPrecisionBeforeFormatting() {
        assertThat(MessageValidator.normalizeDistanceFormat("%128.32f")).isEqualTo("%128.32f");
        assertThat(MessageValidator.normalizeDistanceFormat("%129.1f")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%.33f")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%999999999.1f")).isEqualTo("%.1f");
    }

    @Test
    void fallsBackFromRepeatedMissingOrNonFloatingConversions() {
        assertThat(MessageValidator.normalizeDistanceFormat("%s")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%%f")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%.1f %.1f")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%1$.1f %1$.1f")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%2$f")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%.1f %<.2f")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("100% off %.1f")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("%")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("tiles")).isEqualTo("%.1f");
        assertThat(MessageValidator.normalizeDistanceFormat("line\n%.1f")).isEqualTo("%.1f");
    }

    @Test
    void placeholderWarningsAllowDocumentedPlaceholdersPerSection() {
        assertThat(MessageValidator.templateWarnings(
                "join",
                "join.messages[1].text",
                "<PLAYER> <ROLE> <PING> <STEAMID> <SERVERNAME> <ONLINE> <MAXPLAYERS> <DATE> <TIME>"
        )).isEmpty();
        assertThat(MessageValidator.templateWarnings(
                "death",
                "death.pvp[1].text",
                "<VICTIM> <ATTACKER> <KILLER> <WEAPON> <DISTANCE> <CAUSE> "
                        + "<VICTIM_STEAMID> <ATTACKER_PING>"
        )).isEmpty();
        assertThat(MessageValidator.templateWarnings(
                "advertisements",
                "advertisements.messages[1].text",
                "<SERVERNAME> <ONLINE> <MAXPLAYERS> <DATE> <TIME>"
        )).isEmpty();
    }

    @Test
    void placeholderWarningsIgnoreNativeMarkupCaseInsensitively() {
        assertThat(MessageValidator.templateWarnings(
                "join",
                "join.messages[1].text",
                "<LINE> <line> <H1> <H2> <TEXT> <CENTRE> <LEFT> <RIGHT> <SPACE> <BR> "
                        + "<GHC> <BHC> <POPRGB> <COLOR:#FFAA00>text</COLOR>"
        )).isEmpty();
    }

    @Test
    void placeholderWarningsReportUnknownAndUnavailableNamesOnce() {
        List<String> warnings = MessageValidator.templateWarnings(
                "join",
                "join.messages[2].text",
                "<WEAPON> <FOO> <foo>"
        );

        assertThat(warnings).hasSize(2);
        assertThat(warnings).anyMatch(warning ->
                warning.contains("<WEAPON>") && warning.contains("not available")
                        && warning.contains("join.messages[2].text"));
        assertThat(warnings).anyMatch(warning ->
                warning.contains("<FOO>") && warning.contains("Unknown")
                        && warning.contains("join.messages[2].text"));
    }

    @Test
    void advertisementsRejectPlayerScopedPlaceholders() {
        List<String> warnings = MessageValidator.templateWarnings(
                "advertisements",
                "advertisements.messages[3].text",
                "<PLAYER> <ROLE> <SERVERNAME>"
        );

        assertThat(warnings).hasSize(2);
        assertThat(warnings).allMatch(warning -> warning.contains("not available"));
        assertThat(warnings).anyMatch(warning -> warning.contains("<PLAYER>"));
        assertThat(warnings).anyMatch(warning -> warning.contains("<ROLE>"));
    }

    @Test
    void byteLengthWarningIncludesTheTemplatePath() {
        String text = "x".repeat(TextChunker.MAX_MESSAGE_BYTES + 1);

        List<String> warnings = MessageValidator.templateWarnings(
                "join",
                "join.messages[4].text",
                text
        );

        assertThat(warnings).hasSize(1);
        assertThat(warnings.getFirst())
                .contains("join.messages[4].text")
                .contains(Integer.toString(TextChunker.MAX_MESSAGE_BYTES + 1))
                .contains("bytes");
    }

    private static GeneralSettings general(String distanceFormat) {
        return new GeneralSettings(
                true,
                "#FFFFFF",
                "Bare hands",
                "Unknown",
                "Zombie",
                "Environment",
                distanceFormat
        );
    }

    private static MessageTemplate template(String text) {
        return new MessageTemplate(text, "");
    }
}
