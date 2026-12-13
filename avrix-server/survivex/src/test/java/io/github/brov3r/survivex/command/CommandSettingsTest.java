package io.github.brov3r.survivex.command;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandMetadata;
import com.avrix.api.commands.CommandScope;
import com.avrix.api.commands.CommandSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests command configuration generation, validation and message handling without a running game.
 */
@DisplayName("SurviveX command settings")
class CommandSettingsTest {

    @Test
    @DisplayName("Generates the default command block")
    void shouldGenerateDefaultCommandBlock() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommandSettings settings = new CommandSettings(root, "home", " h, hm ,,h", "home [player]",
                "survivex.home", 15);

        settings.ensureDefaults();

        CommentedConfigurationNode command = root.node("commands", "home");
        assertEquals(Boolean.TRUE, command.node("enabled").raw());
        assertEquals(List.of("h", "hm"), command.node("aliases").raw());
        assertEquals("home [player]", command.node("usage").raw());
        assertEquals("survivex.home", command.node("permission").raw());
        assertEquals(15, ((Number) command.node("cooldown-seconds").raw()).intValue());

        CommandMetadata metadata = settings.metadata();
        assertEquals("home", metadata.name());
        assertEquals(Set.of("h", "hm"), Set.copyOf(metadata.aliases()));
        assertEquals(List.of("survivex.home"), metadata.permissions());
        assertEquals(15L, metadata.cooldown());
        assertEquals(CommandScope.BOTH, metadata.scope());
        assertFalse(metadata.overrideVanilla());
    }

    @Test
    @DisplayName("Keeps explicit configuration overrides")
    void shouldKeepExplicitOverrides() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("commands", "home", "enabled").raw(false);
        root.node("commands", "home", "aliases").raw(List.of("Base"));
        root.node("commands", "home", "usage").raw("custom usage");
        root.node("commands", "home", "permission").raw("custom.perm");
        root.node("commands", "home", "cooldown-seconds").raw(30);

        CommandSettings settings = new CommandSettings(root, "home", "h", "default usage",
                "default.perm", 5);
        settings.ensureDefaults();

        assertFalse(settings.enabled());
        assertEquals(List.of("base"), settings.aliases());
        assertEquals("custom usage", settings.usage());

        CommandMetadata metadata = settings.metadata();
        assertEquals(List.of("custom.perm"), metadata.permissions());
        assertEquals(30L, metadata.cooldown());
        assertEquals("custom usage", metadata.usage());
    }

    @Test
    @DisplayName("Enables vanilla override only for kick and thunder")
    void shouldEnableVanillaOverrideOnlyForKickAndThunder() {
        assertTrue(metadataFor("kick").overrideVanilla());
        assertTrue(metadataFor("thunder").overrideVanilla());
        assertFalse(metadataFor("home").overrideVanilla());
        assertFalse(metadataFor("kickuser").overrideVanilla());
    }

    @Test
    @DisplayName("Disables a command with a malformed enabled value")
    void shouldDisableCommandWithMalformedEnabledValue() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("commands", "home", "enabled").raw("yes");
        CommandSettings settings = new CommandSettings(root, "home", null, null, null, 5);

        assertFalse(settings.enabled());
    }

    @Test
    @DisplayName("Falls back for malformed or negative cooldowns")
    void shouldFallBackForInvalidCooldowns() {
        CommentedConfigurationNode textRoot = CommentedConfigurationNode.root();
        textRoot.node("commands", "home", "cooldown-seconds").raw("soon");
        CommandSettings textSettings = new CommandSettings(textRoot, "home", null, null, null, 12);
        assertEquals(12, textSettings.metadata().cooldown());

        CommentedConfigurationNode negativeRoot = CommentedConfigurationNode.root();
        negativeRoot.node("commands", "home", "cooldown-seconds").raw(-4);
        CommandSettings negativeSettings = new CommandSettings(negativeRoot, "home", null, null, null, 12);
        assertEquals(12, negativeSettings.metadata().cooldown());

        CommentedConfigurationNode fractionalRoot = CommentedConfigurationNode.root();
        fractionalRoot.node("commands", "home", "cooldown-seconds").raw(2.5D);
        CommandSettings fractionalSettings = new CommandSettings(fractionalRoot, "home", null, null, null, 12);
        assertEquals(12, fractionalSettings.metadata().cooldown());

        CommentedConfigurationNode nanRoot = CommentedConfigurationNode.root();
        nanRoot.node("commands", "home", "cooldown-seconds").raw(Double.NaN);
        CommandSettings nanSettings = new CommandSettings(nanRoot, "home", null, null, null, 12);
        assertEquals(12, nanSettings.metadata().cooldown());

        CommentedConfigurationNode infiniteRoot = CommentedConfigurationNode.root();
        infiniteRoot.node("commands", "home", "cooldown-seconds").raw(Double.POSITIVE_INFINITY);
        CommandSettings infiniteSettings = new CommandSettings(infiniteRoot, "home", null, null, null, 12);
        assertEquals(12, infiniteSettings.metadata().cooldown());

        CommentedConfigurationNode integralRoot = CommentedConfigurationNode.root();
        integralRoot.node("commands", "home", "cooldown-seconds").raw(2.0D);
        CommandSettings integralSettings = new CommandSettings(integralRoot, "home", null, null, null, 12);
        assertEquals(2, integralSettings.metadata().cooldown());
    }

    @Test
    @DisplayName("Fails closed for malformed permissions")
    void shouldFailClosedForMalformedPermissions() {
        CommentedConfigurationNode listRoot = CommentedConfigurationNode.root();
        listRoot.node("commands", "home", "permission").raw(List.of("survivex.home"));
        CommandSettings listSettings = new CommandSettings(listRoot, "home", null, null, null, 0);
        assertEquals(List.of(CommandSettings.MALFORMED_PERMISSION_PREFIX + "home"),
                listSettings.metadata().permissions());

        CommentedConfigurationNode spacedRoot = CommentedConfigurationNode.root();
        spacedRoot.node("commands", "home", "permission").raw("bad permission");
        CommandSettings spacedSettings = new CommandSettings(spacedRoot, "home", null, null, null, 0);
        assertEquals(List.of(CommandSettings.MALFORMED_PERMISSION_PREFIX + "home"),
                spacedSettings.metadata().permissions());

        CommentedConfigurationNode publicRoot = CommentedConfigurationNode.root();
        publicRoot.node("commands", "home", "permission").raw("");
        CommandSettings publicSettings = new CommandSettings(publicRoot, "home", null, null, null, 0);
        assertEquals(List.of(), publicSettings.metadata().permissions());

        CommentedConfigurationNode whitespaceRoot = CommentedConfigurationNode.root();
        whitespaceRoot.node("commands", "home", "permission").raw("   ");
        CommandSettings whitespaceSettings = new CommandSettings(whitespaceRoot, "home", null, null, null, 0);
        assertEquals(List.of(CommandSettings.MALFORMED_PERMISSION_PREFIX + "home"),
                whitespaceSettings.metadata().permissions());

        CommentedConfigurationNode defaultWhitespaceRoot = CommentedConfigurationNode.root();
        CommandSettings defaultWhitespaceSettings = new CommandSettings(defaultWhitespaceRoot, "home", null,
                null, "   ", 0);
        assertEquals(List.of(CommandSettings.MALFORMED_PERMISSION_PREFIX + "home"),
                defaultWhitespaceSettings.metadata().permissions());
    }

    @Test
    @DisplayName("Rejects invalid triggers")
    void shouldRejectInvalidTriggers() {
        assertThrows(IllegalArgumentException.class,
                () -> CommandSettings.normalizeTrigger("   ", "Command name"));
        assertThrows(IllegalArgumentException.class,
                () -> CommandSettings.normalizeTrigger("two words", "Command name"));
    }

    @Test
    @DisplayName("Rejects vanilla chat command prefixes")
    void shouldRejectVanillaChatPrefixes() {
        for (String trigger : List.of("roll", "rollsecret", "card", "cardinfo", "list", "listplayers")) {
            assertThrows(IllegalArgumentException.class,
                    () -> CommandSettings.normalizeTrigger(trigger, "Command name"), trigger);
            assertThrows(IllegalArgumentException.class,
                    () -> CommandSettings.parseAliases(trigger), trigger);
        }
    }

    @Test
    @DisplayName("Rejects aliases that break the Avrix argument parser")
    void shouldRejectParserBreakingAliases() {
        assertThrows(IllegalArgumentException.class, () -> CommandSettings.parseAliases("\"help\""));
        assertThrows(IllegalArgumentException.class, () -> CommandSettings.parseAliases("back\\slash"));

        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("commands", "home", "aliases").raw(List.of("say\"hi\""));
        CommandSettings settings = new CommandSettings(root, "home", null, null, null, 0);
        assertThrows(IllegalArgumentException.class, settings::aliases);
    }

    @Test
    @DisplayName("Rejects exact vanilla client commands")
    void shouldRejectExactVanillaClientCommands() {
        for (String trigger : List.of("changepwd", "dragons", "dance", "log")) {
            assertThrows(IllegalArgumentException.class,
                    () -> CommandSettings.normalizeTrigger(trigger, "Command name"), trigger);
            assertThrows(IllegalArgumentException.class,
                    () -> CommandSettings.parseAliases(trigger), trigger);
        }
    }

    @Test
    @DisplayName("Keeps safehouse primary and rejects it as an alias")
    void shouldKeepSafehousePrimaryAndRejectAlias() {
        assertEquals("safehouse", CommandSettings.normalizeTrigger("safehouse", "Command name"));
        assertEquals("safehouse", metadataFor("safehouse").name());

        assertThrows(IllegalArgumentException.class, () -> CommandSettings.parseAliases("safehouse"));
        assertThrows(IllegalArgumentException.class, () -> CommandSettings.parseAliases("home, safehouse"));

        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("commands", "home", "aliases").raw(List.of("safehouse"));
        CommandSettings settings = new CommandSettings(root, "home", null, null, null, 0);
        assertThrows(IllegalArgumentException.class, settings::aliases);
    }

    @Test
    @DisplayName("Allows normal unrelated triggers")
    void shouldAllowNormalUnrelatedTriggers() {
        assertEquals("home", CommandSettings.normalizeTrigger("/HOME", "Command name"));
        assertEquals("shelter", CommandSettings.normalizeTrigger("shelter", "Command name"));
        assertEquals(List.of("h", "hm"), CommandSettings.parseAliases("h, hm"));
    }

    @Test
    @DisplayName("Rejects malformed alias configuration")
    void shouldRejectMalformedAliasConfiguration() {
        CommentedConfigurationNode scalarRoot = CommentedConfigurationNode.root();
        scalarRoot.node("commands", "home", "aliases").raw("h");
        CommandSettings scalarSettings = new CommandSettings(scalarRoot, "home", null, null, null, 0);
        assertThrows(IllegalArgumentException.class, scalarSettings::aliases);

        CommentedConfigurationNode reservedRoot = CommentedConfigurationNode.root();
        reservedRoot.node("commands", "home", "aliases").raw(List.of("cardinfo"));
        CommandSettings reservedSettings = new CommandSettings(reservedRoot, "home", null, null, null, 0);
        assertThrows(IllegalArgumentException.class, reservedSettings::aliases);
    }

    @Test
    @DisplayName("Rejects duplicate triggers inside one book")
    void shouldRejectDuplicateTriggers() {
        Set<String> registered = new LinkedHashSet<>(Set.of("home", "h"));

        assertThrows(IllegalArgumentException.class,
                () -> CommandSettings.validateUniqueTriggers(registered, "home", List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> CommandSettings.validateUniqueTriggers(registered, "shelter", List.of("h")));
        CommandSettings.validateUniqueTriggers(registered, "shelter", List.of("s"));
    }

    @Test
    @DisplayName("Substitutes placeholders in a single literal pass")
    void shouldSubstitutePlaceholdersInSinglePass() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommandBook book = new CommandBook(new Object(), root);

        root.node("messages", "probe").raw("{0}->{1}");
        assertEquals("{1}->{2}", book.text("probe", "{1}", "{2}"));

        root.node("messages", "partial").raw("{0}/{1}/{0}");
        assertEquals("x/{1}/x", book.text("partial", "x"));
    }

    @Test
    @DisplayName("Fills missing messages without overwriting configured text")
    void shouldFillMissingMessagesOnly() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("messages", "denied").raw("Custom denial");

        CommandBook book = new CommandBook(new Object(), root);

        assertEquals("Custom denial", book.text("denied"));
        assertEquals("Player 'Bob' was not found.", PlainMessages.plain(book.text("not-found", "Bob")));
        assertEquals("Unknown command 'missing'.", PlainMessages.plain(book.usage("missing")));

        book.messages(Map.of("denied", "Ignored", "fresh", "Fresh {0}"));

        assertEquals("Custom denial", book.text("denied"));
        assertEquals("Fresh value", PlainMessages.plain(book.text("fresh", "value")));
    }

    @Test
    @DisplayName("Allows console and public actions but denies players without an entity")
    void shouldEvaluateAllowedAccess() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommandBook book = new CommandBook(new Object(), root);

        CommandContext console = new CommandContext("ServerConsole", CommandSource.serverConsole(),
                null, null, "", new String[0]);
        assertTrue(book.allowed(console, "survivex.kick"));
        assertTrue(book.allowed(console, ""));

        CommandSource playerSource = new CommandSource(CommandSource.Type.PLAYER, "Bob", null, null,
                "127.0.0.1");
        CommandContext missingPlayer = new CommandContext("Bob", playerSource, null, null, "/home",
                new String[0]);
        assertFalse(book.allowed(missingPlayer, "survivex.home"));
        assertTrue(book.allowed(missingPlayer, ""));
    }

    @Test
    @DisplayName("Exposes the owner and raw configuration root")
    void shouldExposeOwnerAndRoot() {
        Object owner = new Object();
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommandBook book = new CommandBook(owner, root);

        assertSame(owner, book.owner());
        assertSame(root, book.root());
    }

    private static CommandMetadata metadataFor(String name) {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommandSettings settings = new CommandSettings(root, name, null, null, null, 0);
        settings.ensureDefaults();
        return settings.metadata();
    }
}
