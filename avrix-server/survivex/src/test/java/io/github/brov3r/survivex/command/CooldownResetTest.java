package io.github.brov3r.survivex.command;

import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.avrix.api.config.Config;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Console dispatch tests for {@code /resetcooldowns} through the real Avrix command manager.
 */
@DisplayName("SurviveX cooldown reset command")
class CooldownResetTest {

    private static final CommandSource CONSOLE = CommandSource.serverConsole();
    private static final String PLAYER = "Alice Smith";

    @TempDir
    Path directory;

    private Object owner;
    private CommandBook book;

    @BeforeEach
    void setUp() {
        owner = new Object();
        Config<CommentedConfigurationNode> config =
                new Config<>(directory.resolve("config.yml"), CommentedConfigurationNode.class).load();
        book = new CommandBook(owner, config.node());
        book.registerManagement(config);
    }

    @AfterEach
    void tearDown() {
        CommandManager.unregisterAll(owner);
    }

    @Test
    void reportsEmptyResetForSpacedPlayer() {
        assertEquals(PlainMessages.plain(book.text("resetcooldowns-all-none", PLAYER)),
                CommandManager.dispatchCommand("resetcooldowns \"Alice Smith\" all", CONSOLE));
        assertEquals(PlainMessages.plain(book.text("resetcooldowns-path-none", "store buy", PLAYER)),
                CommandManager.dispatchCommand("resetcooldown \"Alice Smith\" store buy", CONSOLE));
    }

    @Test
    void answersMalformedInputWithUsage() {
        String usage = PlainMessages.plain(book.text("resetcooldowns-usage", book.syntax("resetcooldowns")));

        for (String input : List.of(
                "resetcooldowns",
                "resetcooldowns \"Alice Smith\"",
                "resetcooldowns \"Alice Smith\" all extra",
                "resetcooldowns \"Alice Smith\" store buy extra"
        )) {
            assertEquals(usage, CommandManager.dispatchCommand(input, CONSOLE), input);
        }
    }
}
