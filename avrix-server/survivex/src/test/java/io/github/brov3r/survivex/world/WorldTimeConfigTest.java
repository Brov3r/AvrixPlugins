package io.github.brov3r.survivex.world;

import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests the configurable day and night hours used by the world time commands.
 */
class WorldTimeConfigTest {

    @Test
    void writesMissingHoursAndReadsThemBack() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommandBook book = new CommandBook(new Object(), root);

        assertEquals(8, WorldCommands.configuredHour(book, "day-hour", 8));
        assertEquals(8, root.node("world", "day-hour").getInt());
        assertEquals(22, WorldCommands.configuredHour(book, "night-hour", 22));
        assertEquals(22, root.node("world", "night-hour").getInt());
    }

    @Test
    void keepsExplicitHoursAndFallsBackForInvalidValues() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("world", "day-hour").raw(6);
        root.node("world", "night-hour").raw(20);
        CommandBook book = new CommandBook(new Object(), root);

        assertEquals(6, WorldCommands.configuredHour(book, "day-hour", 8));
        assertEquals(20, WorldCommands.configuredHour(book, "night-hour", 22));

        root.node("world", "day-hour").raw(6.5);
        root.node("world", "night-hour").raw(24);
        assertEquals(8, WorldCommands.configuredHour(book, "day-hour", 8));
        assertEquals(22, WorldCommands.configuredHour(book, "night-hour", 22));

        root.node("world", "day-hour").raw("late");
        root.node("world", "night-hour").raw(-1);
        assertEquals(8, WorldCommands.configuredHour(book, "day-hour", 8));
        assertEquals(22, WorldCommands.configuredHour(book, "night-hour", 22));
    }

    @Test
    void acceptsMidnightAndTheLastHour() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("world", "day-hour").raw(0);
        root.node("world", "night-hour").raw(23);
        CommandBook book = new CommandBook(new Object(), root);

        assertEquals(0, WorldCommands.configuredHour(book, "day-hour", 8));
        assertEquals(23, WorldCommands.configuredHour(book, "night-hour", 22));
    }
}
