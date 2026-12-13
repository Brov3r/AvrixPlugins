package io.github.brov3r.survivex.command;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests that only exact legacy defaults of built-in commands are upgraded.
 */
@DisplayName("SurviveX command help upgrades")
class CommandHelpUpgradeTest {

    @Test
    @DisplayName("Upgrades exact legacy help and usage of built-in commands")
    void shouldUpgradeExactLegacyBuiltInText() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("commands", "tpr", "help")
                .raw("Teleports you to a random safe location in the world.");
        root.node("commands", "resetcooldowns", "help")
                .raw("Clears active command cooldowns for one player.");
        root.node("commands", "resetcooldowns", "usage")
                .raw("/resetcooldowns <player> <all|command [subcommand]>");

        new CommandSettings(root, "tpr", "tprandom,rtp,wild", "/tpr", "survivex.tpr", 300)
                .ensureDefaults();
        new CommandSettings(root, "resetcooldowns", "resetcooldown,rcd",
                "/resetcooldowns <player> <all|kit [id]|command [subcommand]>",
                "survivex.resetcooldowns", 0).ensureDefaults();

        assertEquals("Teleports you to a safe outdoor spot in a random town.",
                root.node("commands", "tpr", "help").getString());
        assertEquals("Clears active command cooldowns and kit claim delays for one player.",
                root.node("commands", "resetcooldowns", "help").getString());
        assertEquals("/resetcooldowns <player> <all|kit [id]|command [subcommand]>",
                root.node("commands", "resetcooldowns", "usage").getString());
    }

    @Test
    @DisplayName("Keeps manual and custom command text")
    void shouldKeepManualAndCustomText() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("commands", "tpr", "help").raw("My custom tpr help.");
        root.node("commands", "tpr", "usage").raw("/tpr <town>");
        root.node("custom-commands", "resetcooldowns", "help")
                .raw("Clears active command cooldowns for one player.");
        root.node("custom-commands", "resetcooldowns", "usage")
                .raw("/resetcooldowns <player> <all|command [subcommand]>");

        new CommandSettings(root, "tpr", null, "/tpr", "survivex.tpr", 300).ensureDefaults();
        CommandSettings.forNode(root.node("custom-commands", "resetcooldowns"), "resetcooldowns",
                "/resetcooldowns <player>", "", 0).ensureDefaults();

        assertEquals("My custom tpr help.", root.node("commands", "tpr", "help").getString());
        assertEquals("/tpr <town>", root.node("commands", "tpr", "usage").getString());
        assertEquals("Clears active command cooldowns for one player.",
                root.node("custom-commands", "resetcooldowns", "help").getString());
        assertEquals("/resetcooldowns <player> <all|command [subcommand]>",
                root.node("custom-commands", "resetcooldowns", "usage").getString());
    }
}
