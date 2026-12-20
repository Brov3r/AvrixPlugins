package io.github.brov3r.bettermap.map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapCameraTest {
    private static final double TOLERANCE = 1e-8;

    @Test
    void scaleBarUsesReadableWorldDistancesAcrossZoomLevels() {
        MapCamera camera = new MapCamera(0.0, 0.0, 1.0);
        assertEquals(50, camera.scaleBarDistance());
        camera.setScale(4.2);
        assertEquals(20, camera.scaleBarDistance());
        camera.setScale(4.21);
        assertEquals(10, camera.scaleBarDistance());
        camera.setScale(16.0);
        assertEquals(5, camera.scaleBarDistance());
        camera.setScale(0.015625);
        assertEquals(5000, camera.scaleBarDistance());
    }

    @Test
    void roundTripsRotatedFractionalPointWithNegativeOffset() {
        MapCamera camera = new MapCamera(100.5, -50.25, 2.5);
        double radians = Math.toRadians(37.0);
        camera.setAngle(radians);
        double worldX = -318.75;
        double worldY = 92.125;

        double screenX = camera.screenX(worldX, worldY);
        double screenY = camera.screenY(worldX, worldY);
        double relX = worldX - camera.x();
        double relY = worldY - camera.y();
        double expectedScreenX = camera.scale() * (Math.cos(radians) * relX - Math.sin(radians) * relY);
        double expectedScreenY = camera.scale() * (Math.sin(radians) * relX + Math.cos(radians) * relY);

        assertEquals(expectedScreenX, screenX, TOLERANCE);
        assertEquals(expectedScreenY, screenY, TOLERANCE);
        assertTrue(screenX < 0.0);
        assertTrue(screenY < 0.0);
        assertEquals(worldX, camera.worldX(screenX, screenY), TOLERANCE);
        assertEquals(worldY, camera.worldY(screenX, screenY), TOLERANCE);
    }

    @Test
    void panMakesContentFollowCursorAtNinetyDegrees() {
        MapCamera camera = new MapCamera(12.5, -7.25, 2.0);
        camera.setAngle(Math.PI / 2.0);
        double cursorX = 35.5;
        double cursorY = -22.25;
        double worldX = camera.worldX(cursorX, cursorY);
        double worldY = camera.worldY(cursorX, cursorY);
        double startX = camera.x();
        double startY = camera.y();
        double dragX = 18.5;
        double dragY = -9.75;

        camera.pan(dragX, dragY);

        assertEquals(startX - dragY / 2.0, camera.x(), TOLERANCE);
        assertEquals(startY + dragX / 2.0, camera.y(), TOLERANCE);
        assertEquals(cursorX + dragX, camera.screenX(worldX, worldY), TOLERANCE);
        assertEquals(cursorY + dragY, camera.screenY(worldX, worldY), TOLERANCE);
    }

    @Test
    void zoomClampsAndKeepsCursorWorldPointFixed() {
        MapCamera camera = new MapCamera(-25.0, 80.0, 8.0);
        camera.setAngle(Math.PI / 3.0);
        double cursorX = 140.5;
        double cursorY = -73.25;
        double anchorX = camera.worldX(cursorX, cursorY);
        double anchorY = camera.worldY(cursorX, cursorY);

        camera.zoomAt(cursorX, cursorY, 4.0);

        assertEquals(16.0, camera.scale(), 0.0);
        assertEquals(cursorX, camera.screenX(anchorX, anchorY), TOLERANCE);
        assertEquals(cursorY, camera.screenY(anchorX, anchorY), TOLERANCE);

        anchorX = camera.worldX(cursorX, cursorY);
        anchorY = camera.worldY(cursorX, cursorY);

        camera.zoomAt(cursorX, cursorY, 1e-4);

        assertEquals(0.015625, camera.scale(), 0.0);
        assertEquals(cursorX, camera.screenX(anchorX, anchorY), TOLERANCE);
        assertEquals(cursorY, camera.screenY(anchorX, anchorY), TOLERANCE);

        double centerX = camera.x();
        double centerY = camera.y();
        camera.zoomAt(cursorX, cursorY, 0.5);

        assertEquals(0.015625, camera.scale(), 0.0);
        assertEquals(centerX, camera.x(), 0.0);
        assertEquals(centerY, camera.y(), 0.0);
    }

    @Test
    void rotatesAroundNonzeroCursorAnchor() {
        MapCamera camera = new MapCamera(42.5, -18.25, 1.75);
        camera.setAngle(2.5);
        double cursorX = 120.0;
        double cursorY = -45.5;
        double anchorX = camera.worldX(cursorX, cursorY);
        double anchorY = camera.worldY(cursorX, cursorY);
        double otherX = camera.worldX(cursorX + 100.0, cursorY);
        double otherY = camera.worldY(cursorX + 100.0, cursorY);
        double rotation = 4.0;

        camera.rotateAt(cursorX, cursorY, rotation);

        assertEquals(2.5 + rotation - 2.0 * Math.PI, camera.angle(), 1e-12);
        assertEquals(cursorX, camera.screenX(anchorX, anchorY), TOLERANCE);
        assertEquals(cursorY, camera.screenY(anchorX, anchorY), TOLERANCE);
        assertEquals(cursorX + 100.0 * Math.cos(rotation), camera.screenX(otherX, otherY), TOLERANCE);
        assertEquals(cursorY + 100.0 * Math.sin(rotation), camera.screenY(otherX, otherY), TOLERANCE);
    }

    @Test
    void rejectsInvalidScaleAndAngleWithoutPoisoningState() {
        MapCamera camera = new MapCamera(5.5, -3.25, 2.0);
        camera.setAngle(0.75);
        double x = camera.x();
        double y = camera.y();
        double scale = camera.scale();
        double angle = camera.angle();
        double sampleX = camera.screenX(9.0, 4.0);
        double sampleY = camera.screenY(9.0, 4.0);

        assertThrows(IllegalArgumentException.class, () -> camera.setScale(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> camera.setScale(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> camera.setScale(0.0));
        assertThrows(IllegalArgumentException.class, () -> camera.setScale(-2.0));
        assertThrows(IllegalArgumentException.class, () -> camera.setAngle(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> camera.setAngle(Double.NEGATIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> camera.zoomAt(10.0, 20.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> camera.zoomAt(10.0, 20.0, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> camera.rotateAt(10.0, 20.0, Double.POSITIVE_INFINITY));

        assertEquals(x, camera.x(), 0.0);
        assertEquals(y, camera.y(), 0.0);
        assertEquals(scale, camera.scale(), 0.0);
        assertEquals(angle, camera.angle(), 0.0);
        assertEquals(sampleX, camera.screenX(9.0, 4.0), 0.0);
        assertEquals(sampleY, camera.screenY(9.0, 4.0), 0.0);
    }
}
