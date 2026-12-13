package io.github.brov3r.survivex.command;

import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.avrix.api.config.Config;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the standard message palette and its one-time configuration upgrade.
 * <p>
 * The tests need no game runtime: they exercise the pure palette function and the configuration
 * book over a temporary file.
 */
@DisplayName("Standard message colors")
class MessageColorsTest {

    @TempDir
    Path directory;

    @Test
    @DisplayName("Wraps templates in the palette color and accents every placeholder")
    void wrapsTemplatesWithPaletteColor() {
        assertEquals("<color:#FF8585>You do not have permission to use this command.</color>",
                MessageColors.style("denied", "You do not have permission to use this command."));
        assertEquals("<color:#FF8585>You are muted in text chat and cannot send messages.</color>",
                MessageColors.style("mod-gag-blocked",
                        "You are muted in text chat and cannot send messages."));
        assertEquals("<color:#83E6A3>Command executed successfully.</color>",
                MessageColors.style("success", "Command executed successfully."));
        assertEquals("<color:#FFD479>Vote with /vote yes or /vote no.</color>",
                MessageColors.style("social-poll-vote-hint", "Vote with /vote yes or /vote no."));
        assertEquals("<color:#79CBFF>Registered SurviveX commands "
                        + "(<color:#FFD479>{0}</color>):</color>",
                MessageColors.style("sx-commands-header", "Registered SurviveX commands ({0}):"));
        assertEquals("<color:#79CBFF>Random town location</color>",
                MessageColors.style("landing-target-random", "Random town location"));
        assertEquals("<color:#83E6A3>Claimed kit <color:#FFD479>{0}</color>: "
                        + "<color:#FFD479>{1}</color> item(s) delivered.</color>",
                MessageColors.style("kit-claimed", "Claimed kit {0}: {1} item(s) delivered."));
        assertEquals("<color:#FFD479>Today's reward (day <color:#79CBFF>{0}</color>) is ready. "
                        + "Use /daily to claim it.</color>",
                MessageColors.style("daily-status-ready",
                        "Today's reward (day {0}) is ready. Use /daily to claim it."));
        assertEquals("<color:#D6E6F5>World time is <color:#FFD479>{0}</color> on "
                        + "<color:#FFD479>{1}</color>/<color:#FFD479>{2}</color>/"
                        + "<color:#FFD479>{3}</color>.</color>",
                MessageColors.style("world-time-report", "World time is {0} on {1}/{2}/{3}."));
    }

    @Test
    @DisplayName("Colors command syntax and leaves manual markup untouched")
    void colorsSyntaxAndKeepsManualMarkup() {
        assertEquals("<color:#FFD479>lastdeath</color>",
                MessageColors.style("history-usage-lastdeath", "lastdeath"));
        assertEquals("<color:#FFD479>playtime [user]</color>",
                MessageColors.style("history-usage-playtime", "playtime [user]"));
        assertEquals("<color:#FFD479>seen <user></color>",
                MessageColors.style("history-usage-seen", "seen <user>"));
        assertEquals("<color:#FFD479>safehouse [info|members]</color>",
                MessageColors.style("history-usage-safehouse", "safehouse [info|members]"));

        assertEquals("<color:#00FF00>Manual</color>",
                MessageColors.style("success", "<color:#00FF00>Manual</color>"));
        String wrapped = MessageColors.style("success", "Command executed successfully.");
        assertEquals(wrapped, MessageColors.style("success", wrapped));
        String coloredTemplate = MessageColors.style("world-time-report", "World time is {0}.");
        assertEquals(coloredTemplate, MessageColors.style("world-time-report", coloredTemplate));
        assertEquals("<color:#D6E6F5>Use <player> now.</color>",
                MessageColors.style("world-time-report", "Use <player> now."));
    }

    @Test
    @DisplayName("Upgrades only exact old plain defaults on the first start")
    void upgradesOnlyExactLegacyDefaults() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("messages", "success").raw("Command executed successfully.");
        root.node("messages", "denied").raw("Access denied by an administrator.");
        root.node("messages", "landing-target-random").raw("Random location");
        root.node("messages", "landing-random-failed").raw("No safe random landing spot was found.");
        root.node("messages", "landing-random-wait").raw("Searching for a safe landing spot.");

        CommandBook book = new CommandBook(new Object(), root);
        book.messages(Map.of(
                "landing-target-random", "Random town location",
                "landing-random-failed", "No safe landing spot was found in a town.",
                "landing-random-wait", "Searching for a safe landing spot in a town."));

        assertEquals("<color:#83E6A3>Command executed successfully.</color>", book.text("success"));
        assertEquals("Access denied by an administrator.", book.text("denied"));
        assertEquals("<color:#79CBFF>Random town location</color>", book.text("landing-target-random"));
        assertEquals("<color:#FF8585>No safe landing spot was found in a town.</color>",
                book.text("landing-random-failed"));
        assertEquals("<color:#FFD479>Searching for a safe landing spot in a town.</color>",
                book.text("landing-random-wait"));
        assertEquals(1, root.node("message-color-version").getInt());
    }

    @Test
    @DisplayName("Keeps an explicit plain value and fills only missing keys on reload")
    void keepsExplicitPlainValueOnReload() {
        Config<CommentedConfigurationNode> config =
                new Config<>(directory.resolve("config.yml"), CommentedConfigurationNode.class).load();
        config.node().node("message-color-version").raw(1);
        config.node().node("messages", "success").raw("Command executed successfully.");
        config.save();

        Object owner = new Object();
        CommandBook book = new CommandBook(owner, config.node());
        book.registerManagement(config);
        try {
            assertEquals("Command executed successfully.", book.text("success"));
            assertEquals("<color:#FF8585>You do not have permission to use this command.</color>",
                    book.text("denied"));
            config.save();

            Config<CommentedConfigurationNode> edited =
                    new Config<>(config.getFile(), CommentedConfigurationNode.class).load();
            edited.node().node("messages", "denied")
                    .raw("You do not have permission to use this command.");
            edited.node().node("messages").removeChild("failed");
            edited.save();

            String reply = CommandManager.dispatchCommand("sx reload", CommandSource.serverConsole());
            assertNotNull(reply, "The reload command produced no reply");
            assertTrue(reply.contains("reloaded"), reply);
            assertEquals("You do not have permission to use this command.", book.text("denied"));
            assertEquals("<color:#FF8585>The command failed. Check the server log for details.</color>",
                    book.text("failed"));
            assertEquals("Command executed successfully.", book.text("success"));
        } finally {
            CommandManager.unregisterAll(owner);
        }
    }
}
