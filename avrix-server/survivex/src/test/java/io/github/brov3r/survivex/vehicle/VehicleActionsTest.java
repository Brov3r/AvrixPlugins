package io.github.brov3r.survivex.vehicle;

import io.github.brov3r.survivex.command.CommandBook;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.brov3r.survivex.command.PlainMessages.plain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the pure spawn search and message behavior of the vehicle actions.
 */
class VehicleActionsTest {

    /**
     * Checks that the spawn search is bounded, unique, excludes the player square and stays ordered
     * by distance.
     */
    @Test
    void spawnOffsetsAreUniqueAndOrderedByDistance() {
        List<VehicleActions.GridOffset> offsets = VehicleActions.spawnOffsets();

        assertEquals(80, offsets.size());
        Set<String> unique = new HashSet<>();
        int previousDistance = -1;
        for (VehicleActions.GridOffset offset : offsets) {
            assertTrue(Math.abs(offset.dx()) <= 4);
            assertTrue(Math.abs(offset.dy()) <= 4);
            assertFalse(offset.dx() == 0 && offset.dy() == 0);
            assertTrue(unique.add(offset.dx() + ":" + offset.dy()));
            assertTrue(previousDistance <= offset.distanceSquared());
            previousDistance = offset.distanceSquared();
        }
    }

    /**
     * Checks that the body footprint uses the model extents and center-of-mass offset.
     */
    @Test
    void coveredTilesUseExtentsAndCenterOfMass() {
        VehicleActions.TileArea center = VehicleActions.coveredTiles(
                10.5f, 20.5f, 0.75f, 2.0f, 0.0f, 0.0f);

        assertEquals(10, center.minX());
        assertEquals(10, center.maxX());
        assertEquals(19, center.minY());
        assertEquals(21, center.maxY());
        assertEquals(1, center.width());
        assertEquals(3, center.height());
        assertEquals(3, center.tileCount());
        assertTrue(center.contains(10, 20));
        assertFalse(center.contains(11, 20));

        VehicleActions.TileArea shifted = VehicleActions.coveredTiles(
                10.5f, 10.5f, 0.75f, 0.75f, 0.5f, -0.5f);

        assertEquals(10, shifted.minX());
        assertEquals(11, shifted.maxX());
        assertEquals(9, shifted.minY());
        assertEquals(10, shifted.maxY());
        assertTrue(shifted.contains(11, 10));
        assertFalse(shifted.contains(12, 10));
    }

    /**
     * Checks that the heading helper keeps cardinal directions and ignores the vertical component.
     */
    @Test
    void horizontalHeadingPreservesCardinalDirections() {
        float epsilon = 1.0E-6f;

        assertEquals(0.0f, VehicleActions.horizontalHeading(new Vector3f(0.0f, 0.0f, 1.0f)), epsilon);
        assertEquals((float) (Math.PI / 2.0),
                VehicleActions.horizontalHeading(new Vector3f(1.0f, 0.0f, 0.0f)), epsilon);
        assertEquals((float) Math.PI,
                VehicleActions.horizontalHeading(new Vector3f(0.0f, 0.0f, -1.0f)), epsilon);
        assertEquals((float) (-Math.PI / 2.0),
                VehicleActions.horizontalHeading(new Vector3f(-1.0f, 0.0f, 0.0f)), epsilon);
        assertEquals((float) (Math.PI / 4.0),
                VehicleActions.horizontalHeading(new Vector3f(1.0f, 9.0f, 1.0f)), epsilon);
    }

    /**
     * Checks that every action message is prefixed, nonblank and registered in the command book.
     */
    @Test
    void messagesArePrefixedAndRegistered() {
        Map<String, String> defaults = VehicleActions.defaults();
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommandBook book = new CommandBook(new Object(), root);

        VehicleActions.messages(book);

        assertFalse(defaults.isEmpty());
        defaults.forEach((key, value) -> {
            assertTrue(key.startsWith("vehicle-action-"));
            assertFalse(value.isBlank());
            assertEquals(plain(value), plain(root.node("messages", key).getString()));
        });
        assertEquals("Vehicle removed: 2 passenger(s) exited, 3 item(s) dropped.",
                plain(book.text("vehicle-action-remove-success", 2, 3)));
    }
}
