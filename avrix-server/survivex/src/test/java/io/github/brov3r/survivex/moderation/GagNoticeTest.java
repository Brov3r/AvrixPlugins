package io.github.brov3r.survivex.moderation;

import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.avrix.api.config.Config;
import io.github.brov3r.survivex.DatabaseTest;
import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Verifies the personal notice of a blocked text chat attempt and its live configuration.
 * <p>
 * Only moderation commands are registered through the real command manager, so the test needs no
 * running game or player instance.
 */
class GagNoticeTest extends DatabaseTest {

    @TempDir
    Path directory;

    private Object owner;

    /**
     * Removes every command registered by this test from the shared command registry.
     */
    @AfterEach
    void releaseCommands() {
        if (owner != null) {
            CommandManager.unregisterAll(owner);
            owner = null;
        }
    }

    @Test
    @DisplayName("Seeds the blocked text chat notice and reads its reloaded value")
    void seedsAndReloadsBlockedTextNotice() {
        owner = new Object();
        Config<CommentedConfigurationNode> config =
                new Config<>(directory.resolve("config.yml"), CommentedConfigurationNode.class).load();
        CommandBook book = new CommandBook(owner, config.node());
        Restrictions restrictions = new Restrictions(open(directory.resolve("state.db")));
        ModerationCommands.register(book, restrictions);
        book.registerManagement(config);
        config.save();

        String expected =
                "<color:#FF8585>You are muted in text chat and cannot send messages.</color>";
        assertEquals(expected, config.node().node("messages", "mod-gag-blocked").raw(),
                "The blocked notice must be generated into the message defaults");
        assertEquals(expected, book.text("mod-gag-blocked"));

        Config<CommentedConfigurationNode> edited =
                new Config<>(config.getFile(), CommentedConfigurationNode.class).load();
        edited.node().node("messages", "mod-gag-blocked").raw("Blocked by a live reload.");
        edited.save();

        String reply = CommandManager.dispatchCommand("sx reload", CommandSource.serverConsole());
        assertNotNull(reply, "The reload command produced no reply");
        assertEquals("Blocked by a live reload.", book.text("mod-gag-blocked"),
                "The block notice must read the reloaded configuration");
    }
}
