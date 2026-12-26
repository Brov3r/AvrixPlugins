package io.github.brov3r.bettermap.map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapPanTest {
    private static final double DT = 1.0 / 60.0;
    private static final double TOLERANCE = 1e-8;

    @Test
    void smoothsAlternatingBatchesWithoutDrift() {
        MapPan pan = new MapPan();
        MapCamera smooth = new MapCamera(0.0, 0.0, 1.0);
        MapCamera raw = new MapCamera(0.0, 0.0, 1.0);
        double rawJitter = 0.0;
        double smoothJitter = 0.0;
        double previousRaw = 0.0;
        double previousSmooth = 0.0;
        double total = 0.0;

        for (int frame = 0; frame < 40; frame++) {
            double batch = frame % 2 == 0 ? 18.0 : 0.0;
            if (batch != 0.0) {
                pan.add(batch, 0.0);
                total += batch;
            }

            double rawBefore = raw.x();
            raw.pan(batch, 0.0);
            double rawDelta = rawBefore - raw.x();

            double smoothBefore = smooth.x();
            pan.advance(smooth, DT);
            double smoothDelta = smoothBefore - smooth.x();

            if (frame == 0) {
                assertTrue(smoothDelta > 0.0);
            } else {
                rawJitter += Math.abs(rawDelta - previousRaw);
                smoothJitter += Math.abs(smoothDelta - previousSmooth);
            }
            previousRaw = rawDelta;
            previousSmooth = smoothDelta;
        }

        assertTrue(smoothJitter < rawJitter);
        pan.finish(smooth);
        assertEquals(-total, smooth.x(), TOLERANCE);
        assertEquals(raw.x(), smooth.x(), TOLERANCE);

        double finishedX = smooth.x();
        pan.advance(smooth, DT);
        pan.finish(smooth);
        assertEquals(finishedX, smooth.x(), 0.0);
    }

    @Test
    void finishPreservesTotalShiftWithRotationAndScale() {
        MapPan pan = new MapPan();
        MapCamera smooth = camera(120.5, -80.25, 2.75, Math.toRadians(53.0));
        MapCamera expected = camera(120.5, -80.25, 2.75, Math.toRadians(53.0));
        double totalX = 0.0;
        double totalY = 0.0;

        for (int index = 0; index < 12; index++) {
            double dx = index % 3 == 0 ? 11.5 : -4.25;
            double dy = index % 2 == 0 ? -7.5 : 3.25;
            pan.add(dx, dy);
            totalX += dx;
            totalY += dy;
            if (index % 3 == 2) {
                pan.advance(smooth, DT);
            }
        }

        pan.finish(smooth);
        expected.pan(totalX, totalY);

        assertEquals(expected.x(), smooth.x(), TOLERANCE);
        assertEquals(expected.y(), smooth.y(), TOLERANCE);
        assertEquals(expected.angle(), smooth.angle(), 0.0);
        assertEquals(expected.scale(), smooth.scale(), 0.0);
        assertFalse(pan.hasPending());
    }

    @Test
    void capsRemainderAndFinishesTinyOrInvalidFrames() {
        MapPan pan = new MapPan();
        MapCamera camera = new MapCamera(0.0, 0.0, 1.0);
        pan.add(100.0, 0.0);

        pan.advance(camera, DT);

        double moved = -camera.x();
        assertTrue(moved > 0.0);
        assertTrue(100.0 - moved <= 6.0 + TOLERANCE);
        assertEquals(94.0, moved, TOLERANCE);

        pan.finish(camera);
        assertEquals(-100.0, camera.x(), TOLERANCE);

        MapPan tiny = new MapPan();
        MapCamera tinyCamera = new MapCamera(0.0, 0.0, 1.0);
        tiny.add(0.2, 0.0);
        tiny.advance(tinyCamera, DT);
        assertEquals(-0.2, tinyCamera.x(), TOLERANCE);
        assertFalse(tiny.hasPending());

        double[] invalidSteps = {0.0, -0.1, Double.NaN, Double.POSITIVE_INFINITY};
        for (double step : invalidSteps) {
            MapPan invalid = new MapPan();
            MapCamera invalidCamera = new MapCamera(0.0, 0.0, 1.0);
            invalid.add(5.0, -3.0);
            invalid.advance(invalidCamera, step);
            assertEquals(-5.0, invalidCamera.x(), TOLERANCE);
            assertEquals(3.0, invalidCamera.y(), TOLERANCE);
            assertFalse(invalid.hasPending());
        }
    }

    @Test
    void resetDiscardsPendingWithoutMovingCamera() {
        MapPan pan = new MapPan();
        MapCamera camera = new MapCamera(10.0, 20.0, 1.0);
        pan.add(20.0, 0.0);
        pan.advance(camera, DT);
        double x = camera.x();
        double y = camera.y();
        assertTrue(pan.hasPending());

        pan.reset();

        assertFalse(pan.hasPending());
        pan.advance(camera, DT);
        pan.finish(camera);
        assertEquals(x, camera.x(), 0.0);
        assertEquals(y, camera.y(), 0.0);
    }

    @Test
    void dragRemainsDistinctFromAClickUntilTheNextPress() {
        MapPan pan = new MapPan();
        MapCamera camera = new MapCamera(0, 0, 1);
        pan.add(0, 0);
        assertFalse(pan.dragged());

        pan.add(12, -5);
        pan.advance(camera, DT);
        pan.add(-12, 5);
        pan.finish(camera);

        assertFalse(pan.hasPending());
        assertTrue(pan.dragged());
        pan.reset();
        assertFalse(pan.dragged());
    }

    private static MapCamera camera(double x, double y, double scale, double angle) {
        MapCamera camera = new MapCamera(x, y, scale);
        camera.setAngle(angle);
        return camera;
    }
}
