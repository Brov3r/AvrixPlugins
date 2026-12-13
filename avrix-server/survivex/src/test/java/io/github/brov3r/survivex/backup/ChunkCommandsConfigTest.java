package io.github.brov3r.survivex.backup;

import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the configurable chunk rectangle limit and its hard safety bound.
 */
class ChunkCommandsConfigTest {

    @Test
    void materializesTheDefaultLimit() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommandBook book = new CommandBook(new Object(), root);

        assertEquals(64, ChunkCommands.maxCount(book));
        assertEquals(64, root.node("chunks", "max-count").getInt());
    }

    @Test
    void acceptsConfiguredValuesWithinTheHardLimit() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("chunks", "max-count").raw(32);
        CommandBook book = new CommandBook(new Object(), root);

        assertEquals(32, ChunkCommands.maxCount(book));
    }

    @Test
    void clampsValuesAboveTheHardLimit() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("chunks", "max-count").raw(10_000);
        CommandBook book = new CommandBook(new Object(), root);

        assertEquals(256, ChunkCommands.maxCount(book));
    }

    @Test
    void fallsBackForZeroNegativeAndNonNumericValues() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommandBook book = new CommandBook(new Object(), root);

        root.node("chunks", "max-count").raw(0);
        assertEquals(64, ChunkCommands.maxCount(book));

        root.node("chunks", "max-count").raw(-3);
        assertEquals(64, ChunkCommands.maxCount(book));

        root.node("chunks", "max-count").raw(12.5);
        assertEquals(64, ChunkCommands.maxCount(book));

        root.node("chunks", "max-count").raw("many");
        assertEquals(64, ChunkCommands.maxCount(book));
    }
}
