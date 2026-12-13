package io.github.brov3r.survivex.command;

import com.avrix.api.commands.Command;
import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandDescriptor;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.avrix.api.config.Config;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for the {@code /sx reload} command against the real Avrix command manager.
 * <p>
 * The production book is created over a temporary {@code config.yml} that is saved and edited like
 * a live server file. The tests cover message and command reloads, disabled and re-enabled built-ins,
 * alias and custom-command changes, transactional rollback and preservation of the original handler
 * instances. No game runtime or player instance is used.
 */
@DisplayName("SurviveX management command and live reload")
class CommandBookReloadTest {

    private static final CommandSource CONSOLE = CommandSource.serverConsole();

    @TempDir
    Path directory;

    private Object owner;
    private Config<CommentedConfigurationNode> config;
    private CommandBook book;
    private CountingCommand home;
    private CountingCommand warp;
    private CountingCommand spawn;

    /**
     * Creates a temporary configuration and registers three built-in commands plus the management command.
     */
    @BeforeEach
    void setUp() {
        owner = new Object();
        config = new Config<>(directory.resolve("config.yml"), CommentedConfigurationNode.class).load();
        book = new CommandBook(owner, config.node());
        home = new CountingCommand("home");
        warp = new CountingCommand("warp");
        spawn = new CountingCommand("spawn");
        book.add("home", "h", "/home", "survivex.home", 5, home);
        book.add("warp", "w", "/warp", "survivex.warp", 5, warp);
        book.add("spawn", "sp", "/spawn", "survivex.spawn", 5, spawn);
        book.registerManagement(config);
        config.node().node("unrelated", "value").raw("keep");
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
    @DisplayName("Reloads messages, aliases, disabled commands and custom commands")
    void reloadsLiveConfiguration() throws IOException {
        Command spawnBefore = installed("spawn");
        CommentedConfigurationNode liveRoot = book.root();

        config.node().node("messages", "unknown").raw("No such command: {0}");
        config.node().node("commands", "home", "enabled").raw(false);
        config.node().node("commands", "warp", "aliases").raw(List.of("w", "jumpwarp"));
        config.node().node("custom-commands", "website", "text").raw("Website ready");
        config.save();
        String saved = Files.readString(config.getFile());

        String reply = dispatch("sx reload");
        assertTrue(reply.contains("reloaded"), reply);

        assertEquals(saved, Files.readString(config.getFile()), "A reload must not write to config.yml");
        assertNull(CommandManager.getDescriptor("home"), "The disabled command is still registered");
        assertNull(CommandManager.getDescriptor("h"), "The alias of the disabled command is still registered");
        assertEquals("warp", CommandManager.getDescriptor("jumpwarp").name());
        assertSame(spawnBefore, installed("spawn"), "An unchanged command must keep its live registration");
        assertEquals("Website ready", CommandManager.dispatchCommand("website", CONSOLE));
        assertEquals("No such command: x", book.text("unknown", "x"));
        assertSame(liveRoot, book.root(), "A reload must keep the same live configuration node");
        assertEquals("keep", book.root().node("unrelated", "value").raw());

        Command warpAfterReload = installed("warp");
        Command websiteAfterReload = installed("website");

        config.node().node("commands", "home", "enabled").raw(true);
        config.node().node("commands", "home", "aliases").raw(List.of("hh"));
        config.save();
        assertTrue(dispatch("sx reload").contains("reloaded"));

        assertNotNull(CommandManager.getDescriptor("home"), "The re-enabled command is not registered");
        assertEquals("home", CommandManager.getDescriptor("hh").name());
        assertNull(CommandManager.getDescriptor("h"), "The replaced alias is still registered");
        assertSame(spawnBefore, installed("spawn"));
        assertSame(warpAfterReload, installed("warp"), "A command with unchanged settings was re-registered");
        assertSame(websiteAfterReload, installed("website"), "An unchanged custom command was re-registered");
        assertEquals("home", CommandManager.dispatchCommand("home", CONSOLE));
        assertEquals(1, home.executions, "Reload must keep the original handler instance");
    }

    @Test
    @DisplayName("Keeps the live command set when a reload is invalid")
    void rollsBackInvalidReload() {
        config.node().node("custom-commands", "website", "text").raw("Website ready");
        config.save();
        assertTrue(dispatch("sx reload").contains("reloaded"));

        Command homeBefore = installed("home");
        Command websiteBefore = installed("website");

        config.node().node("commands", "home", "aliases").raw(List.of("w"));
        config.save();
        String collision = dispatch("sx reload");
        assertTrue(collision.contains("previous configuration is still active"), collision);
        assertSame(homeBefore, installed("home"));
        assertSame(websiteBefore, installed("website"));
        assertTrue(CommandManager.getDescriptor("home").aliases().contains("h"));

        config.node().node("commands", "home", "aliases").raw(List.of("h", "cardinfo"));
        config.save();
        String invalidAlias = dispatch("sx reload");
        assertTrue(invalidAlias.contains("previous configuration is still active"), invalidAlias);
        assertSame(homeBefore, installed("home"));

        config.node().node("commands", "home", "aliases").raw(List.of("h"));
        config.node().node("custom-commands", "website", "text").raw(List.of("not", "a", "string"));
        config.save();
        String invalidCustom = dispatch("sx reload");
        assertTrue(invalidCustom.contains("previous configuration is still active"), invalidCustom);
        assertSame(websiteBefore, installed("website"));
        assertEquals("Website ready", CommandManager.dispatchCommand("website", CONSOLE));
    }

    @Test
    @DisplayName("Keeps the same handler when settings force re-registration")
    void keepsHandlersWhenCommandsAreReRegistered() {
        Command before = installed("home");

        config.node().node("commands", "home", "cooldown-seconds").raw(42);
        config.save();
        assertTrue(dispatch("sx reload").contains("reloaded"));

        assertNotSame(before, installed("home"), "Changed metadata must replace the live registration");
        assertEquals(42L, CommandManager.getDescriptor("home").cooldown());
        assertEquals("home", CommandManager.dispatchCommand("home", CONSOLE));
        assertEquals(1, home.executions, "Re-registration must keep the original handler instance");
    }

    @Test
    @DisplayName("Exchanges aliases between two commands in a single reload")
    void exchangesAliasesBetweenCommands() {
        Config<CommentedConfigurationNode> onDisk =
                new Config<>(config.getFile(), CommentedConfigurationNode.class).load();
        onDisk.node().node("commands", "home", "aliases").raw(List.of("w"));
        onDisk.node().node("commands", "warp", "aliases").raw(List.of("h"));
        onDisk.save();

        assertTrue(dispatch("sx reload").contains("reloaded"));

        assertEquals("home", CommandManager.getDescriptor("w").name());
        assertEquals("warp", CommandManager.getDescriptor("h").name());
        assertEquals("home", CommandManager.dispatchCommand("w", CONSOLE));
        assertEquals("warp", CommandManager.dispatchCommand("h", CONSOLE));
        assertEquals(1, home.executions, "The w alias must reach the home handler");
        assertEquals(1, warp.executions, "The h alias must reach the warp handler");
    }

    @Test
    @DisplayName("Exposes info, commands and the survivex alias")
    void exposesManagementActions() {
        CommandDescriptor descriptor = CommandManager.getDescriptor("sx");
        assertNotNull(descriptor);
        assertEquals(List.of("survivex.sx"), descriptor.permissions());
        assertEquals("sx", CommandManager.getDescriptor("survivex").name());

        String usage = dispatch("sx");
        assertTrue(usage.contains("/sx"), usage);

        String info = dispatch("sx info");
        assertTrue(info.contains("built-in"), info);
        assertTrue(info.contains("server restart"), info);
        assertEquals(info, dispatch("survivex info"));

        String commands = dispatch("sx commands");
        assertTrue(commands.contains("/home"), commands);
        assertTrue(commands.contains("aliases"), commands);

        String unknown = dispatch("sx nope");
        assertTrue(unknown.contains("Unknown subcommand"), unknown);
    }

    /**
     * Returns the installed wrapper for a command trigger.
     *
     * @param trigger primary name or alias
     * @return installed command instance, or {@code null} when the trigger is not registered
     */
    private static Command installed(String trigger) {
        return CommandManager.getCommands().get(trigger);
    }

    /**
     * Dispatches a command from the server console and checks that a reply was produced.
     *
     * @param input command line without the leading slash
     * @return non-null command reply
     */
    private static String dispatch(String input) {
        String reply = CommandManager.dispatchCommand(input, CONSOLE);
        assertNotNull(reply, "No reply for: " + input);
        return reply;
    }

    /**
     * Handler that counts executions so a test can verify that reloads keep the original instance.
     */
    private static final class CountingCommand implements Command {

        private final String reply;
        private int executions;

        /**
         * Creates a counting handler.
         *
         * @param reply text returned by every execution
         */
        private CountingCommand(String reply) {
            this.reply = reply;
        }

        /**
         * Counts the execution and returns the configured reply.
         *
         * @param context execution context
         * @return configured reply
         */
        @Override
        public String execute(CommandContext context) {
            executions++;
            return reply;
        }
    }
}
