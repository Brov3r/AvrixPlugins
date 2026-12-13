package io.github.brov3r.survivex.world;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the strict radius parsing and the tile circle traversal of the cleanup commands.
 */
class CleanupCommandsTest {

    @Test
    void parseRadiusAcceptsOnlyWholeValuesInsideTheSupportedRange() {
        assertEquals(OptionalInt.of(1), CleanupCommands.parseRadius("1"));
        assertEquals(OptionalInt.of(50), CleanupCommands.parseRadius("50"));
        assertEquals(OptionalInt.of(7), CleanupCommands.parseRadius(" 7 "));
    }

    @Test
    void parseRadiusRejectsOutOfRangeAndNonWholeValues() {
        List<String> invalid = List.of("0", "51", "-1", "+2", "1.5", "", " ", "abc", "12t");
        for (String value : invalid) {
            assertTrue(CleanupCommands.parseRadius(value).isEmpty(), value);
        }
        assertTrue(CleanupCommands.parseRadius(null).isEmpty());
    }

    @Test
    void withinRadiusFollowsTheInclusiveTileCircle() {
        assertTrue(CleanupCommands.withinRadius(0, 0, 1));
        assertTrue(CleanupCommands.withinRadius(1, 0, 1));
        assertTrue(CleanupCommands.withinRadius(-1, 0, 1));
        assertTrue(CleanupCommands.withinRadius(0, 1, 1));
        assertTrue(CleanupCommands.withinRadius(0, -1, 1));
        assertFalse(CleanupCommands.withinRadius(1, 1, 1));
        assertFalse(CleanupCommands.withinRadius(2, 0, 1));

        assertTrue(CleanupCommands.withinRadius(2, 0, 2));
        assertTrue(CleanupCommands.withinRadius(1, 1, 2));
        assertFalse(CleanupCommands.withinRadius(2, 1, 2));
        assertFalse(CleanupCommands.withinRadius(2, 2, 2));

        assertTrue(CleanupCommands.withinRadius(50, 0, 50));
        assertTrue(CleanupCommands.withinRadius(35, 35, 50));
        assertFalse(CleanupCommands.withinRadius(50, 1, 50));
    }

    @Test
    void withinRadiusSelectsEveryTileOfTheCircleExactlyOnce() {
        List<String> visited = new ArrayList<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                if (CleanupCommands.withinRadius(dx, dy, 2)) {
                    visited.add(dx + "," + dy);
                }
            }
        }

        assertEquals(13, visited.size());
        assertEquals(List.of(
                "-2,0", "-1,-1", "-1,0", "-1,1", "0,-2", "0,-1", "0,0", "0,1", "0,2",
                "1,-1", "1,0", "1,1", "2,0"), visited);
    }
}
