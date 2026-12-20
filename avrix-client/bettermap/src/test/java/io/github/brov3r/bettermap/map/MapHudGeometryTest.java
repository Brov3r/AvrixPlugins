package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.HudProjection.Geometry;
import io.github.brov3r.bettermap.map.HudProjection.Geometry.Placement;
import io.github.brov3r.bettermap.map.HudProjection.Geometry.ScreenPoint;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapHudGeometryTest {
    private static final float TOLERANCE = 1.0e-4f;

    @Test
    void scaledOverlayUsesTheSameCoordinatesForCameraTargetAndSplitScreenEdges() {
        HudProjection camera = new HudProjection(100f, 200f, 1440f, 540f, 64f, 32f, -64f, 32f,
                960f, 0f, 960f, 1080f, 1920, 1080);
        HudProjection ui = camera.inOverlay(10f, 20f, 960f, 810f);
        assertNotNull(ui);
        assertEquals(490f, ui.viewportLeft(), TOLERANCE);
        assertEquals(20f, ui.viewportTop(), TOLERANCE);
        assertEquals(480f, ui.viewportWidth(), TOLERANCE);
        assertEquals(810f, ui.viewportHeight(), TOLERANCE);
        assertEquals(730f, ui.originX(), TOLERANCE);
        assertEquals(425f, ui.originY(), TOLERANCE);
        ScreenPoint target = Geometry.project(ui.anchorX(), ui.anchorY(), ui.originX(), ui.originY(),
                ui.stepXX(), ui.stepXY(), ui.stepYX(), ui.stepYY(), 103, 201);
        assertNotNull(target);
        assertEquals(794f, target.x(), TOLERANCE);
        assertEquals(521f, target.y(), TOLERANCE);
        assertNull(camera.inOverlay(0f, 0f, 0f, 810f));
    }

    @Test
    void projectsIsometricPreviewAxesFromPlayerOrigin() {
        float anchorX = 10.0f;
        float anchorY = 20.0f;
        float originX = 200.0f;
        float originY = 150.0f;

        ScreenPoint center = Geometry.project(anchorX, anchorY, originX, originY,
                Geometry.ISO_STEP_XX, Geometry.ISO_STEP_XY,
                Geometry.ISO_STEP_YX, Geometry.ISO_STEP_YY,
                anchorX, anchorY);
        ScreenPoint plusX = Geometry.project(anchorX, anchorY, originX, originY,
                Geometry.ISO_STEP_XX, Geometry.ISO_STEP_XY,
                Geometry.ISO_STEP_YX, Geometry.ISO_STEP_YY,
                anchorX + 1.0, anchorY);
        ScreenPoint plusY = Geometry.project(anchorX, anchorY, originX, originY,
                Geometry.ISO_STEP_XX, Geometry.ISO_STEP_XY,
                Geometry.ISO_STEP_YX, Geometry.ISO_STEP_YY,
                anchorX, anchorY + 1.0);

        assertNotNull(center);
        assertNotNull(plusX);
        assertNotNull(plusY);
        assertEquals(originX, center.x(), TOLERANCE);
        assertEquals(originY, center.y(), TOLERANCE);
        assertEquals(originX + 64.0f, plusX.x(), TOLERANCE);
        assertEquals(originY + 32.0f, plusX.y(), TOLERANCE);
        assertEquals(originX - 64.0f, plusY.x(), TOLERANCE);
        assertEquals(originY + 32.0f, plusY.y(), TOLERANCE);
        assertNull(Geometry.project(anchorX, anchorY, originX, originY,
                Geometry.ISO_STEP_XX, Geometry.ISO_STEP_XY,
                Geometry.ISO_STEP_YX, Geometry.ISO_STEP_YY,
                Double.NaN, anchorY));
    }

    @Test
    void edgePointerClampsToEachAllowedEdgeAndKeepsDirection() {
        float left = 0.0f;
        float top = 0.0f;
        float width = 640.0f;
        float height = 480.0f;
        float originX = 320.0f;
        float originY = 240.0f;
        float[][] cases = {
                {10000.0f, 240.0f, 1.0f, 0.0f},
                {-10000.0f, 240.0f, -1.0f, 0.0f},
                {320.0f, 10000.0f, 0.0f, 1.0f},
                {320.0f, -10000.0f, 0.0f, -1.0f}
        };
        float margin = Geometry.EDGE_MARGIN;
        for (float[] values : cases) {
            Placement placement = Geometry.place(left, top, width, height,
                    originX, originY, values[0], values[1], 48.0f, 20.0f);
            assertNotNull(placement);
            assertFalse(placement.onScreen());
            assertEquals(values[2], placement.dirX(), TOLERANCE);
            assertEquals(values[3], placement.dirY(), TOLERANCE);
            assertTrue(placement.arrowX() >= left + margin - TOLERANCE);
            assertTrue(placement.arrowX() <= left + width - margin + TOLERANCE);
            assertTrue(placement.arrowY() >= top + margin - TOLERANCE);
            assertTrue(placement.arrowY() <= top + height - margin + TOLERANCE);
            assertTrue(placement.labelX() >= left + margin - TOLERANCE);
            assertTrue(placement.labelY() >= top + margin - TOLERANCE);
            assertTrue(placement.labelX() + 48.0f <= left + width - margin + TOLERANCE);
            assertTrue(placement.labelY() + 20.0f <= top + height - margin + TOLERANCE);
            assertTrue(placement.arrowLength() > 0.0f);
            assertTrue(placement.arrowHalfWidth() > 0.0f);
        }

        Placement right = Geometry.place(left, top, width, height,
                originX, originY, 10000.0f, 240.0f, 48.0f, 20.0f);
        assertEquals(left + width - margin, right.arrowX(), TOLERANCE);
        assertEquals(originY, right.arrowY(), TOLERANCE);
        Placement topEdge = Geometry.place(left, top, width, height,
                originX, originY, 320.0f, -10000.0f, 48.0f, 20.0f);
        assertEquals(top + margin, topEdge.arrowY(), TOLERANCE);
        assertEquals(originX, topEdge.arrowX(), TOLERANCE);
    }

    @Test
    void diagonalDirectionIsNormalisedAndReachesTheEdge() {
        float left = 0.0f;
        float top = 0.0f;
        float width = 640.0f;
        float height = 480.0f;
        float originX = 320.0f;
        float originY = 240.0f;
        Placement placement = Geometry.place(left, top, width, height,
                originX, originY, 10320.0f, 10240.0f, 52.0f, 20.0f);

        assertNotNull(placement);
        assertFalse(placement.onScreen());
        assertEquals(1.0f, Math.hypot(placement.dirX(), placement.dirY()), TOLERANCE);
        assertTrue(placement.dirX() > 0.0f);
        assertTrue(placement.dirY() > 0.0f);
        assertEquals(placement.dirX(), placement.dirY(), TOLERANCE);
        float margin = Geometry.EDGE_MARGIN;
        assertEquals(top + height - margin, placement.arrowY(), TOLERANCE);
        assertEquals(originX + (originY - top - margin), placement.arrowX(), TOLERANCE);
        assertTrue(placement.labelX() >= left + margin - TOLERANCE);
        assertTrue(placement.labelY() >= top + margin - TOLERANCE);
        assertTrue(placement.labelX() + 52.0f <= left + width - margin + TOLERANCE);
        assertTrue(placement.labelY() + 20.0f <= top + height - margin + TOLERANCE);
    }

    @Test
    void onScreenTargetsUseMarkerAndKeepLabelInsideViewport() {
        Placement center = Geometry.place(0.0f, 0.0f, 640.0f, 480.0f,
                320.0f, 240.0f, 320.0f, 240.0f, 48.0f, 20.0f);
        assertNotNull(center);
        assertTrue(center.onScreen());
        assertEquals(320.0f, center.targetX(), TOLERANCE);
        assertEquals(240.0f, center.targetY(), TOLERANCE);

        float margin = Geometry.EDGE_MARGIN;
        Placement corner = Geometry.place(0.0f, 0.0f, 640.0f, 480.0f,
                320.0f, 240.0f, 640.0f, 480.0f, 80.0f, 20.0f);
        assertNotNull(corner);
        assertTrue(corner.onScreen());
        assertTrue(corner.labelX() >= margin - TOLERANCE);
        assertTrue(corner.labelX() + 80.0f <= 640.0f - margin + TOLERANCE);
        assertTrue(corner.labelY() >= margin - TOLERANCE);
        assertTrue(corner.labelY() + 20.0f <= 480.0f - margin + TOLERANCE);

        Placement outside = Geometry.place(0.0f, 0.0f, 640.0f, 480.0f,
                320.0f, 240.0f, 640.5f, 240.0f, 48.0f, 20.0f);
        assertNotNull(outside);
        assertFalse(outside.onScreen());
    }

    @Test
    void viewportEdgesAreOnScreenBoundaries() {
        Placement topLeft = Geometry.place(0.0f, 0.0f, 320.0f, 200.0f,
                160.0f, 100.0f, 0.0f, 0.0f, 40.0f, 16.0f);
        Placement bottomRight = Geometry.place(0.0f, 0.0f, 320.0f, 200.0f,
                160.0f, 100.0f, 320.0f, 200.0f, 40.0f, 16.0f);
        Placement below = Geometry.place(0.0f, 0.0f, 320.0f, 200.0f,
                160.0f, 100.0f, 160.0f, 200.1f, 40.0f, 16.0f);

        assertNotNull(topLeft);
        assertNotNull(bottomRight);
        assertNotNull(below);
        assertTrue(topLeft.onScreen());
        assertTrue(bottomRight.onScreen());
        assertFalse(below.onScreen());
    }

    @Test
    void smallViewportsKeepPlacementFiniteAndInside() {
        float[][] viewports = {
                {120.0f, 80.0f, 40.0f, 12.0f},
                {60.0f, 40.0f, 20.0f, 8.0f},
                {24.0f, 18.0f, 8.0f, 4.0f}
        };
        for (float[] viewport : viewports) {
            float width = viewport[0];
            float height = viewport[1];
            float labelWidth = viewport[2];
            float labelHeight = viewport[3];
            float margin = Math.min(Geometry.EDGE_MARGIN, Math.min(width, height) * 0.25f);
            Placement placement = Geometry.place(0.0f, 0.0f, width, height,
                    width * 0.5f, height * 0.5f, width * 100.0f, height * 0.5f,
                    labelWidth, labelHeight);
            assertNotNull(placement);
            assertFalse(placement.onScreen());
            assertTrue(Float.isFinite(placement.arrowX()));
            assertTrue(Float.isFinite(placement.arrowY()));
            assertTrue(Float.isFinite(placement.labelX()));
            assertTrue(Float.isFinite(placement.labelY()));
            assertTrue(Float.isFinite(placement.dirX()));
            assertTrue(Float.isFinite(placement.dirY()));
            assertEquals(1.0f, Math.hypot(placement.dirX(), placement.dirY()), TOLERANCE);
            assertTrue(placement.arrowX() >= margin - TOLERANCE);
            assertTrue(placement.arrowX() <= width - margin + TOLERANCE);
            assertTrue(placement.arrowY() >= margin - TOLERANCE);
            assertTrue(placement.arrowY() <= height - margin + TOLERANCE);
            assertTrue(placement.labelX() >= margin - TOLERANCE);
            assertTrue(placement.labelY() >= margin - TOLERANCE);
            assertTrue(placement.labelX() + labelWidth <= width - margin + TOLERANCE);
            assertTrue(placement.labelY() + labelHeight <= height - margin + TOLERANCE);
            assertTrue(placement.arrowLength() > 0.0f);
        }

        assertNull(Geometry.place(0.0f, 0.0f, 0.0f, 80.0f,
                0.0f, 0.0f, 10.0f, 10.0f, 40.0f, 12.0f));
        assertNull(Geometry.place(0.0f, 0.0f, 80.0f, 0.0f,
                0.0f, 0.0f, 10.0f, 10.0f, 40.0f, 12.0f));
        assertNull(Geometry.place(0.0f, 0.0f, -10.0f, 80.0f,
                0.0f, 0.0f, 10.0f, 10.0f, 40.0f, 12.0f));
        assertNull(Geometry.place(0.0f, 0.0f, 80.0f, 80.0f,
                0.0f, 0.0f, Float.NaN, 10.0f, 40.0f, 12.0f));
    }

    @Test
    void distanceFormattingSwitchesUnitsAtOneKilometre() {
        assertEquals("0 m", Geometry.formatDistance(0.0));
        assertEquals("999 m", Geometry.formatDistance(999.4));
        assertEquals("1.0 km", Geometry.formatDistance(999.6));
        assertEquals("1.0 km", Geometry.formatDistance(1000.0));
        assertEquals("1.5 km", Geometry.formatDistance(1500.0));
        assertEquals("10 km", Geometry.formatDistance(10000.0));
        assertEquals("0 m", Geometry.formatDistance(-5.0));
        assertEquals("0 m", Geometry.formatDistance(Double.NaN));
    }
}
