package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * Tests for {@link MapCommand}.
 */
class MapCommandTest {
    @Test
    void noneDisablesEveryActionAndBuilder() {
        MapCommand command = MapCommand.none();

        assertFalse(command.coordinates());
        assertFalse(command.toPlayer());
        assertFalse(command.bringPlayer());
        assertFalse(command.zones());
        assertNull(command.buildCoordinates(new MapScene.Point(1.0, 2.0), 0, 0, 10, 10));
        assertNull(command.buildToPlayer("Alice"));
        assertNull(command.buildBringPlayer("Alice", "Admin"));
    }

    @Test
    void coordinatesCommandFloorsPointsAndSupportsNegativeTiles() {
        MapCommand command = new MapCommand(true, false, false, false);

        assertEquals("/teleportto 10,20,0",
                command.buildCoordinates(new MapScene.Point(10.9, 20.99), 0, 0, 100, 100));
        assertEquals("/teleportto 100,100,0",
                command.buildCoordinates(new MapScene.Point(100.9, 100.9), 0, 0, 100, 100));
        assertEquals("/teleportto -1,-2,0",
                command.buildCoordinates(new MapScene.Point(-0.01, -1.1), -500, -500, 500, 500));
        assertEquals("/teleportto -500,-500,0",
                command.buildCoordinates(new MapScene.Point(-500.0, -500.0), -500, -500, 500, 500));
    }

    @Test
    void coordinatesCommandRejectsPointsOutsideBoundsAndNonFiniteValues() {
        MapCommand command = new MapCommand(true, false, false, false);

        assertNull(command.buildCoordinates(new MapScene.Point(-0.1, 5.0), 0, 0, 100, 100));
        assertNull(command.buildCoordinates(new MapScene.Point(101.0, 5.0), 0, 0, 100, 100));
        assertNull(command.buildCoordinates(new MapScene.Point(5.0, -0.1), 0, 0, 100, 100));
        assertNull(command.buildCoordinates(new MapScene.Point(5.0, 101.0), 0, 0, 100, 100));
        assertNull(command.buildCoordinates(new MapScene.Point(-500.1, 5.0), -500, -500, 500, 500));
        assertNull(command.buildCoordinates(new MapScene.Point(Double.NaN, 5.0), 0, 0, 100, 100));
        assertNull(command.buildCoordinates(new MapScene.Point(5.0, Double.POSITIVE_INFINITY), 0, 0, 100, 100));
        assertNull(command.buildCoordinates(new MapScene.Point(5.0, Double.NEGATIVE_INFINITY), 0, 0, 100, 100));
        assertNull(command.buildCoordinates(new MapScene.Point(5.0, 5.0), 10, 0, 0, 100));
        assertNull(command.buildCoordinates(new MapScene.Point(5.0, 5.0), 0, 10, 100, 0));
        assertNull(command.buildCoordinates(null, 0, 0, 100, 100));
    }

    @Test
    void playerCommandsQuoteNamesAndPreserveSpaces() {
        MapCommand command = new MapCommand(false, true, true, false);

        assertEquals("/teleport \"Alice Smith\"", command.buildToPlayer("Alice Smith"));
        assertEquals("/teleport \"  Alice  \"", command.buildToPlayer("  Alice  "));
        assertEquals("/teleportplayer \"Target Name\" \"Admin Name\"",
                command.buildBringPlayer("Target Name", "Admin Name"));
        assertEquals("/teleportplayer \" Target \" \" Admin \"",
                command.buildBringPlayer(" Target ", " Admin "));
    }

    @Test
    void playerCommandsRejectBlankQuotedAndControlCharacterNames() {
        MapCommand command = new MapCommand(false, true, true, false);

        assertNull(command.buildToPlayer(null));
        assertNull(command.buildToPlayer(""));
        assertNull(command.buildToPlayer("   "));
        assertNull(command.buildToPlayer("Alice\" Bob"));
        assertNull(command.buildToPlayer("Alice\nBob"));
        assertNull(command.buildToPlayer("Alice\rBob"));
        assertNull(command.buildToPlayer("Alice\tBob"));
        assertNull(command.buildToPlayer("Alice\u0000Bob"));
        assertNull(command.buildToPlayer("Alice\u001fBob"));
        assertNull(command.buildToPlayer("Alice\u007fBob"));
        assertNull(command.buildToPlayer("Alice\u2028Bob"));
        assertNull(command.buildToPlayer("Alice\u2029Bob"));
        assertNull(command.buildBringPlayer("Target\"", "Admin"));
        assertNull(command.buildBringPlayer("Target", "Admin\nBob"));
        assertNull(command.buildBringPlayer("Target", ""));
        assertNull(command.buildBringPlayer(null, "Admin"));
    }
}
