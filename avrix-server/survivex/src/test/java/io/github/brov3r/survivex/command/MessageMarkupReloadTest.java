package io.github.brov3r.survivex.command;

import com.avrix.api.commands.Command;
import com.avrix.api.commands.CommandContext;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reload tests for chat markup configured directly in the plugin YAML.
 * <p>
 * The test edits a temporary {@code config.yml} on disk, applies {@code /sx reload} and executes the
 * guarded commands through {@link CommandManager} for a CLIENT, console and RCON sender.
 */
@DisplayName("SurviveX message markup reload")
class MessageMarkupReloadTest {

    private static final CommandSource CONSOLE = CommandSource.serverConsole();
    private static final CommandSource RCON = CommandSource.rcon();
    private static final String GREETING =
            "<color:#00ff00>Hello <color:#ff0000>{0}</color>, welcome!</color>";
    private static final String ACCENT = "<color:#0000ff>welcome</color>";

    @TempDir
    Path directory;

    private Object owner;
    private Config<CommentedConfigurationNode> config;
    private CommandBook book;

    /**
     * Creates the temporary configuration and registers the test commands with the management command.
     */
    @BeforeEach
    void setUp() {
        owner = new Object();
        config = new Config<>(directory.resolve("config.yml"), CommentedConfigurationNode.class).load();
        book = new CommandBook(owner, config.node());
        book.add("markupdemo", null, "/markupdemo [name]", "", 0, context -> book.text("markup-greeting",
                context.length() > 0 ? context.args()[0] : "friend"));
        book.add("markupword", null, "/markupword", "", 0, context -> book.text("markup-word"));
        book.registerManagement(config);
        config.node().node("messages", "markup-greeting").raw("<color:#00ff00>Hello {0}</color>");
        config.node().node("messages", "markup-word").raw("welcome");
        config.save();
    }

    /**
     * Removes every command registered by this test from the shared command registry.
     */
    @AfterEach
    void tearDown() {
        CommandManager.unregisterAll(owner);
    }

    @Test
    @DisplayName("Applies nested colors and placeholders after a reload")
    void reloadsNestedMessageMarkup() throws Exception {
        Config<CommentedConfigurationNode> onDisk =
                new Config<>(config.getFile(), CommentedConfigurationNode.class).load();
        onDisk.node().node("messages", "markup-greeting").raw(GREETING);
        onDisk.node().node("messages", "markup-word").raw(ACCENT);
        onDisk.save();

        assertTrue(dispatch(CONSOLE, "sx reload").contains("reloaded"));

        Command greeting = CommandManager.getCommands().get("markupdemo");
        assertNotNull(greeting);
        String rendered = greeting.execute(client("markupdemo", "Tester"));
        assertEquals(2, count(rendered, "<PUSHRGB:"));
        assertEquals(2, count(rendered, "<POPRGB>"));
        assertTrue(rendered.contains("<PUSHRGB:0,1,0>Hello<SPACE><PUSHRGB:1,0,0>Tester<POPRGB>, welcome!<POPRGB>"),
                rendered);

        Command accent = CommandManager.getCommands().get("markupword");
        assertNotNull(accent);
        String word = accent.execute(client("markupword"));
        assertEquals(1, count(word, "<PUSHRGB:"));
        assertEquals(1, count(word, "<POPRGB>"));
        assertTrue(word.contains("<PUSHRGB:0,0,1>welcome<POPRGB>"), word);

        String injected = greeting.execute(client("markupdemo", "<LINE>"));
        assertEquals(2, count(injected, "<PUSHRGB:"));
        assertEquals(2, count(injected, "<POPRGB>"));
        assertTrue(injected.contains("\uFF1CLINE\uFF1E"), injected);
        assertFalse(injected.contains("<LINE>"), injected);

        assertEquals("Hello Tester, welcome!", dispatch(CONSOLE, "markupdemo Tester"));
        assertEquals("Hello Tester, welcome!", dispatch(RCON, "markupdemo Tester"));
        assertEquals("welcome", dispatch(CONSOLE, "markupword"));
        assertEquals("welcome", dispatch(RCON, "markupword"));
    }

    /**
     * Builds a client execution context for the guarded command.
     *
     * @param rawCommand command line used for help detection
     * @param args       command arguments
     * @return client command context
     */
    private static CommandContext client(String rawCommand, String... args) {
        CommandSource source = new CommandSource(CommandSource.Type.CLIENT, "Tester", null, null, "Client");
        return new CommandContext("Tester", source, null, null, rawCommand, args);
    }

    /**
     * Dispatches a command from the given source and checks that a reply was produced.
     *
     * @param source sender used for the dispatch
     * @param input  command line without the leading slash
     * @return non-null command reply
     */
    private static String dispatch(CommandSource source, String input) {
        String reply = CommandManager.dispatchCommand(input, source);
        assertNotNull(reply, "No reply for: " + input);
        return reply;
    }

    /**
     * Counts non-overlapping occurrences of a fragment.
     *
     * @param text     text to search
     * @param fragment fragment to count
     * @return number of occurrences
     */
    private static int count(String text, String fragment) {
        int total = 0;
        int index = text.indexOf(fragment);
        while (index >= 0) {
            total++;
            index = text.indexOf(fragment, index + fragment.length());
        }
        return total;
    }
}
