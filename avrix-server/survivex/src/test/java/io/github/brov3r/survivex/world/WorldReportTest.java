package io.github.brov3r.survivex.world;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandSource;
import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import static io.github.brov3r.survivex.command.PlainMessages.plain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the chunk and world report helpers without a running game.
 */
class WorldReportTest {

    @Test
    void chunkCoordinatesUseFloorForNegativeTiles() {
        assertEquals(-1, WorldCommands.chunkCoordinate(-1));
        assertEquals(-1, WorldCommands.chunkCoordinate(-8));
        assertEquals(-2, WorldCommands.chunkCoordinate(-9));
        assertEquals(0, WorldCommands.chunkCoordinate(0));
        assertEquals(0, WorldCommands.chunkCoordinate(7));
        assertEquals(1, WorldCommands.chunkCoordinate(8));
    }

    @Test
    void chunkBoundsCoverEightTilesForPositiveAndNegativeChunks() {
        WorldCommands.ChunkBounds origin = WorldCommands.chunkBounds(0, 0);
        assertEquals(0, origin.minTileX());
        assertEquals(7, origin.maxTileX());
        assertEquals(0, origin.minTileY());
        assertEquals(7, origin.maxTileY());

        WorldCommands.ChunkBounds negative = WorldCommands.chunkBounds(-1, -2);
        assertEquals(-8, negative.minTileX());
        assertEquals(-1, negative.maxTileX());
        assertEquals(-16, negative.minTileY());
        assertEquals(-9, negative.maxTileY());

        WorldCommands.ChunkBounds positive = WorldCommands.chunkBounds(2, 3);
        assertEquals(16, positive.minTileX());
        assertEquals(23, positive.maxTileX());
        assertEquals(24, positive.minTileY());
        assertEquals(31, positive.maxTileY());
    }

    @Test
    void chunkReportListsBoundsLevelsAndContents() {
        CommandBook book = book();

        String report = WorldCommands.chunkReport(book, WorldCommands.chunkBounds(-1, -2),
                -32, 31, 2, 5, 1, 3, 7);

        assertEquals("Chunk -1,-2 covers tiles -8..-1, -16..-9 at levels -32..31: players 2, "
                + "zombies 5, vehicles 1, corpses 3, floor items 7.", plain(report));
    }

    @Test
    void worldReportListsAgeUtilitiesAndCurrentWeather() {
        CommandBook book = book();

        String report = WorldCommands.worldReport(book, "TestWorld", 2, 3, 2026, 9, 5,
                12.5, false, true, true, 0.4f, 12.0f, 7.5f);

        assertEquals("World TestWorld | date 2/3/2026 | time 09:05 | age 12.5 day(s) | water off | "
                + "electricity on | weather: raining yes, intensity 0.4, wind 12.0 km/h, "
                + "temperature 7.5 C.", plain(report));
    }

    @Test
    void worldReportEscapesWorldNameAndKeepsStatusMarkup() {
        CommandBook book = book();
        book.root().node("messages", "world-info-on").raw("<green>on</green>");
        book.root().node("messages", "world-info-off").raw("<yellow>off</yellow>");

        String report = WorldCommands.worldReport(book, "<red>World</red>", 2, 3, 2026, 9, 5,
                12.5, true, false, false, 0.0f, 0.0f, 0.0f);

        assertFalse(report.contains("<red>World</red>"));
        assertTrue(report.contains("\uFF1Cred\uFF1EWorld\uFF1C/red\uFF1E"));
        assertTrue(report.contains("<green>on</green>"));
        assertTrue(report.contains("<yellow>off</yellow>"));
    }

    @Test
    void chunkInfoFromConsoleDoesNotReadTheWorld() {
        CommandBook book = book();

        assertEquals(book.text("player-only"),
                WorldCommands.chunkInfo(book, console("chunkinfo")));
    }

    private static CommandBook book() {
        CommandBook book = new CommandBook(new Object(), CommentedConfigurationNode.root());
        book.messages(WorldCommands.worldMessages());
        return book;
    }

    private static CommandContext console(String command, String... args) {
        String raw = args.length == 0 ? command : command + " " + String.join(" ", args);
        return new CommandContext("Tester", CommandSource.serverConsole(), null, null, raw, args);
    }
}
