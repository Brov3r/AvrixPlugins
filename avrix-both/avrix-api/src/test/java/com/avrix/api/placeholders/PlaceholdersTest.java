package com.avrix.api.placeholders;

import com.avrix.api.utils.PlayerLookupUtils;
import com.avrix.core.Metadata;
import com.avrix.plugins.PluginData;
import com.avrix.utils.Constants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import zombie.characters.IsoPlayer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

class PlaceholdersTest {

    @AfterEach
    void resetRegistry() {
        Placeholders.shutdown();
    }

    @Test
    void resolvesPlainTextAndEmptyInput() {
        PlaceholderContext context = PlaceholderContext.empty();

        assertThat(Placeholders.resolve("", context)).isEmpty();
        assertThat(Placeholders.resolve("plain text", context)).isEqualTo("plain text");
        assertThat(Placeholders.compile("compiled text").resolve(context)).isEqualTo("compiled text");
    }

    @Test
    void preservesEscapesAndMalformedPercentSequences() {
        PluginData owner = plugin("malformed");
        Placeholders.register(owner, "a", context -> "value");
        PlaceholderContext context = PlaceholderContext.empty();

        assertThat(Placeholders.resolve("100%%", context)).isEqualTo("100%");
        assertThat(Placeholders.resolve("%%a%%", context)).isEqualTo("%a%");
        assertThat(Placeholders.resolve("%a%%a%", context)).isEqualTo("valuevalue");
        assertThat(Placeholders.resolve("%a-b%", context)).isEqualTo("%a-b%");
        assertThat(Placeholders.resolve("%naïve%", context)).isEqualTo("%naïve%");
        assertThat(Placeholders.resolve("100% done", context)).isEqualTo("100% done");
        assertThat(Placeholders.resolve("end %", context)).isEqualTo("end %");
        assertThat(Placeholders.resolve("%!", context)).isEqualTo("%!");
        assertThat(Placeholders.resolve("%0", context)).isEqualTo("%0");
    }

    @Test
    void resolvesAdjacentNamedPlaceholders() {
        PluginData owner = plugin("adjacent");
        Placeholders.register(owner, "a", context -> "A");
        Placeholders.register(owner, "b", context -> "B");
        PlaceholderContext context = PlaceholderContext.empty();

        assertThat(Placeholders.resolve("%a%%b%", context)).isEqualTo("AB");
        assertThat(Placeholders.resolve("%a%%1", context, "positional")).isEqualTo("Apositional");
        assertThat(Placeholders.resolve("%a%_%b%", context)).isEqualTo("A_B");
    }

    @Test
    void acceptsOnlyAsciiIdentifierNames() {
        PluginData owner = plugin("identifiers");
        Placeholders.register(owner, "_private9", context -> "underscore");
        Placeholders.register(owner, "Player_2", context -> "mixed");
        PlaceholderContext context = PlaceholderContext.empty();

        assertThat(Placeholders.resolve("%_private9%", context)).isEqualTo("underscore");
        assertThat(Placeholders.resolve("%Player_2%", context)).isEqualTo("mixed");
        assertThat(Placeholders.resolve("%Player-2%", context)).isEqualTo("%Player-2%");
    }

    @Test
    void resolvesPositionalArguments() {
        PlaceholderContext context = PlaceholderContext.empty();

        assertThat(Placeholders.resolve("%1-%2-%3", context, "one", null, 3)).isEqualTo("one--3");
        assertThat(Placeholders.resolve("%1%2", context, "a", "b")).isEqualTo("ab");
        assertThat(Placeholders.resolve("%9", context)).isEqualTo("%9");
        assertThat(Placeholders.resolve("%1", context, (Object) null)).isEmpty();
        assertThat(Placeholders.resolve("%1", context, 42.0)).isEqualTo("42");
        assertThat(Placeholders.resolve("%1", context, 42.5)).isEqualTo("42.5");
        assertThat(Placeholders.resolve("%1", context, 42)).isEqualTo("42");
        assertThat(Placeholders.resolve("x", context, "ignored")).isEqualTo("x");
    }

    @Test
    void resolvesPlayerNameBuiltinFromContextPlayer() {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn("Alice");
        PlaceholderContext context = PlaceholderContext.of(player);

        assertThat(context.player()).isSameAs(player);
        assertThat(Placeholders.resolve("Hello, %player_name%!", context)).isEqualTo("Hello, Alice!");
    }

    @Test
    void resolvesServerOnlineBuiltin() {
        try (MockedStatic<PlayerLookupUtils> lookup = mockStatic(PlayerLookupUtils.class)) {
            lookup.when(PlayerLookupUtils::getOnlinePlayerCount).thenReturn(7);

            assertThat(Placeholders.resolve("online: %server_online%", PlaceholderContext.empty()))
                    .isEqualTo("online: 7");
            lookup.verify(PlayerLookupUtils::getOnlinePlayerCount);
        }
    }

    @Test
    void contextOverridesWinOverBuiltinsAndRegisteredResolvers() {
        PluginData owner = plugin("overrides");
        Placeholders.register(owner, "balance", context -> "registered");

        try (MockedStatic<PlayerLookupUtils> lookup = mockStatic(PlayerLookupUtils.class)) {
            lookup.when(PlayerLookupUtils::getOnlinePlayerCount).thenReturn(99);
            PlaceholderContext context = PlaceholderContext.empty()
                    .with("player_name", "Local")
                    .with("server_online", "3")
                    .with("balance", "local");

            assertThat(Placeholders.resolve("%player_name% %server_online% %balance%", context))
                    .isEqualTo("Local 3 local");
            lookup.verify(PlayerLookupUtils::getOnlinePlayerCount, never());
        }
    }

    @Test
    void contextIsImmutableAndNullValuesLeaveEarlierValuesIntact() {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn("Alice");
        PlaceholderContext empty = PlaceholderContext.empty();
        PlaceholderContext base = PlaceholderContext.of(player);
        PlaceholderContext named = base.with("x", "1");
        PlaceholderContext changed = named.with("x", "2").with("y", "3");
        PlaceholderContext cleared = named.with("x", null);
        PlaceholderContext blankNull = empty.with("absent", null);

        assertThat(empty.player()).isNull();
        assertThat(PlaceholderContext.of(null).player()).isNull();
        assertThat(PlaceholderContext.of(null).value("absent")).isNull();
        assertThat(base.player()).isSameAs(player);
        assertThat(base.value("x")).isNull();
        assertThat(named.value("x")).isEqualTo("1");
        assertThat(named.value("y")).isNull();
        assertThat(changed.value("x")).isEqualTo("2");
        assertThat(changed.value("y")).isEqualTo("3");
        assertThat(changed.player()).isSameAs(player);
        assertThat(named.value("x")).isEqualTo("1");
        assertThat(cleared.value("x")).isEqualTo("1");
        assertThat(blankNull.value("absent")).isNull();
        assertThat(Placeholders.resolve("%player_name%", base.with("player_name", null)))
                .isEqualTo("Alice");
    }

    @Test
    void compiledTemplateSeesLaterRegistrationsAndForgetsUnregisteredOnes() {
        PluginData owner = plugin("dynamic");
        PlaceholderTemplate template = Placeholders.compile("[%late%]");

        assertThat(template.resolve(PlaceholderContext.empty())).isEqualTo("[%late%]");
        Placeholders.register(owner, "late", context -> "ready");
        assertThat(template.resolve(PlaceholderContext.empty())).isEqualTo("[ready]");
        assertThat(Placeholders.unregister(owner, "late")).isTrue();
        assertThat(template.resolve(PlaceholderContext.empty())).isEqualTo("[%late%]");
    }

    @Test
    void rejectsDuplicateNamesAndReservedBuiltins() {
        PluginData first = plugin("duplicate-first");
        PluginData second = plugin("duplicate-second");
        Placeholders.register(first, "shared", context -> "first");

        assertThatThrownBy(() -> Placeholders.register(first, "shared", context -> "again"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> Placeholders.register(second, "shared", context -> "second"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> Placeholders.register(first, "player_name", context -> "x"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> Placeholders.register(first, "server_online", context -> "x"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(Placeholders.resolve("%shared%", PlaceholderContext.empty())).isEqualTo("first");
    }

    @Test
    void rejectsNamesOutsideTheAsciiIdentifierPatternAndNullArguments() {
        PluginData owner = plugin("invalid");

        assertThatThrownBy(() -> Placeholders.register(owner, "", context -> "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Placeholders.register(owner, "1st", context -> "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Placeholders.register(owner, "with-dash", context -> "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Placeholders.register(owner, "é", context -> "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Placeholders.register(null, "valid", context -> "x"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Placeholders.register(owner, null, context -> "x"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Placeholders.register(owner, "valid", null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Placeholders.unregister(null, "valid"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Placeholders.unregisterAll(null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Placeholders.compile(null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Placeholders.resolve(null, PlaceholderContext.empty()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> PlaceholderContext.empty().with(null, "x"))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void unregisterIsScopedToTheOwningPlugin() {
        PluginData owner = plugin("unregister-owner");
        PluginData stranger = plugin("unregister-stranger");
        Placeholders.register(owner, "owned", context -> "value");

        assertThat(Placeholders.unregister(stranger, "owned")).isFalse();
        assertThat(Placeholders.unregister(owner, "missing")).isFalse();
        assertThat(Placeholders.resolve("%owned%", PlaceholderContext.empty())).isEqualTo("value");
        assertThat(Placeholders.unregister(owner, "owned")).isTrue();
        assertThat(Placeholders.unregister(owner, "owned")).isFalse();
        assertThat(Placeholders.resolve("%owned%", PlaceholderContext.empty())).isEqualTo("%owned%");
    }

    @Test
    void unregisterAllCountsOnlyTheExactOwnerIdentity() {
        PluginData owner = plugin("identity-owner");
        PluginData equalOwner = plugin("identity-owner");
        PluginData other = plugin("identity-other");
        assertThat(equalOwner).isNotSameAs(owner);
        assertThat(equalOwner.id()).isEqualTo(owner.id());

        Placeholders.register(owner, "owner_one", context -> "1");
        Placeholders.register(owner, "owner_two", context -> "2");
        Placeholders.register(equalOwner, "equal_one", context -> "3");
        Placeholders.register(other, "other_one", context -> "4");

        assertThat(Placeholders.unregisterAll(owner)).isEqualTo(2);
        assertThat(Placeholders.resolve("%owner_one%|%owner_two%", PlaceholderContext.empty()))
                .isEqualTo("%owner_one%|%owner_two%");
        assertThat(Placeholders.resolve("%equal_one%", PlaceholderContext.empty())).isEqualTo("3");
        assertThat(Placeholders.resolve("%other_one%", PlaceholderContext.empty())).isEqualTo("4");
        assertThat(Placeholders.unregisterAll(equalOwner)).isEqualTo(1);
    }

    @Test
    void keepsLiteralTextForUnknownFailingAndNullResolvers() {
        PluginData owner = plugin("failures");
        Placeholders.register(owner, "boom", context -> {
            throw new IllegalStateException("boom");
        });
        Placeholders.register(owner, "nothing", context -> null);
        Placeholders.register(owner, "blank", context -> "");
        PlaceholderContext context = PlaceholderContext.empty();

        assertThat(Placeholders.resolve("%missing%", context)).isEqualTo("%missing%");
        assertThat(Placeholders.resolve("%boom%", context)).isEqualTo("%boom%");
        assertThat(Placeholders.resolve("%nothing%", context)).isEqualTo("%nothing%");
        assertThat(Placeholders.resolve("[%blank%]", context)).isEqualTo("[]");
    }

    @Test
    void replacementsAreInert() {
        PluginData owner = plugin("inert");
        Placeholders.register(owner, "outer", context -> "%inner%");
        Placeholders.register(owner, "inner", context -> "expanded");
        PlaceholderContext context = PlaceholderContext.empty();

        assertThat(Placeholders.resolve("%outer%", context)).isEqualTo("%inner%");
        assertThat(Placeholders.resolve("%1", context, "%inner%")).isEqualTo("%inner%");
        assertThat(Placeholders.resolve("%outer%%inner%", context)).isEqualTo("%inner%expanded");
    }

    @Test
    void oneRenderUsesACoherentRegistrySnapshot() {
        PluginData owner = plugin("snapshot");
        Placeholders.register(owner, "b", context -> "B");
        Placeholders.register(owner, "a", context -> {
            Placeholders.unregister(owner, "b");
            return "A";
        });
        PlaceholderTemplate template = Placeholders.compile("%a%%b%");

        assertThat(template.resolve(PlaceholderContext.empty())).isEqualTo("AB");
        assertThat(template.resolve(PlaceholderContext.empty())).isEqualTo("A%b%");
    }

    @Test
    void shutdownClearsRegistrationsAndAllowsFreshRegistration() {
        PluginData owner = plugin("shutdown");
        Placeholders.register(owner, "temporary", context -> "value");
        assertThat(Placeholders.resolve("%temporary%", PlaceholderContext.empty())).isEqualTo("value");

        Placeholders.shutdown();

        assertThat(Placeholders.resolve("%temporary%", PlaceholderContext.empty()))
                .isEqualTo("%temporary%");
        assertThat(Placeholders.unregisterAll(owner)).isZero();

        Placeholders.register(owner, "temporary", context -> "again");
        assertThat(Placeholders.resolve("%temporary%", PlaceholderContext.empty())).isEqualTo("again");
    }

    @Test
    void resolveConvenienceMatchesCompiledTemplate() {
        PluginData owner = plugin("convenience");
        Placeholders.register(owner, "name", context -> context.value("suffix"));
        PlaceholderContext context = PlaceholderContext.empty().with("suffix", "value");
        PlaceholderTemplate template = Placeholders.compile("%name%=[%1]");

        assertThat(Placeholders.resolve("%name%=[%1]", context, "arg"))
                .isEqualTo("value=[arg]")
                .isEqualTo(template.resolve(context, "arg"));
    }

    private static PluginData plugin(String id) {
        Metadata metadata = new Metadata.Builder()
                .schema(Constants.METADATA_SCHEMA)
                .id(id)
                .name("Placeholder Test")
                .version("1.0.0")
                .build();
        return new PluginData(metadata);
    }
}
