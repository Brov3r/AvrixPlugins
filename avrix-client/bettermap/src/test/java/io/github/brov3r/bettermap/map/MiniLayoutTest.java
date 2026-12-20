package io.github.brov3r.bettermap.map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiniLayoutTest {
    private static final float PIXEL_TOLERANCE = 0.001f;
    private static final double ANGLE_TOLERANCE = 1e-8;

    @Test
    void roundMapRevealsHandlesOnlyAfterEnteringTheVisibleMap() {
        MiniLayout.Box map = new MiniLayout.Box(20f, 60f, 200f);
        assertFalse(map.acceptsPointer(Float.NaN, Float.NaN, true, false));
        assertFalse(map.acceptsPointer(25f, 65f, true, false));
        assertTrue(map.acceptsPointer(120f, 160f, true, false));
        assertTrue(map.acceptsPointer(25f, 65f, true, true));
        assertTrue(map.acceptsPointer(25f, 65f, false, false));
        assertFalse(map.acceptsPointer(19f, 65f, true, true));
    }

    @Test
    void toolbarStaysReachableAcrossTheGapAndEndsAtItsVisibleEdge() {
        MiniLayout.Box map = new MiniLayout(false).bounds(1280f, 720f);
        MiniLayout.Toolbar bar = map.toolbar(1280f);
        float bottom = map.y() + map.size();
        float center = map.x() + map.size() / 2f;
        assertFalse(map.acceptsPointer(center, bar.y() + 10f, true, false));
        assertTrue(bar.contains(center, bottom));
        assertTrue(bar.contains(center, bottom + 3f));
        assertTrue(bar.contains(bar.x() + 4f + 5.5f * bar.step(), bar.y() + 10f));
        assertFalse(bar.contains(bar.x() - 1f, bottom + 3f));
        assertFalse(bar.contains(center, bar.bottom() + 1f));
        assertTrue(bar.bottom() <= 720f);
    }

    @Test
    void manualPanStaysPutAfterReleaseUntilFollowIsRestored() {
        MiniLayout layout = new MiniLayout(false);
        MapCamera camera = new MapCamera(10.0, 20.0, 1.0);
        MapScene.Point player = new MapScene.Point(40.0, 60.0);
        layout.pan(camera, 0.0, 0.0);
        assertTrue(layout.state().follow());
        layout.pan(camera, 5.0, -8.0);
        layout.apply(camera, player, 0.0, 0.0, false);
        assertEquals(5.0, camera.x(), 1e-6);
        assertEquals(28.0, camera.y(), 1e-6);
        layout.toggleFollow();
        layout.apply(camera, player, 0.0, 0.0, false);
        assertEquals(player.x(), camera.x(), 1e-6);
        assertEquals(player.y(), camera.y(), 1e-6);
    }

    @Test
    void initialStateAndAutoBoundsMatchPreviewAndLiveLayouts() {
        MiniLayout preview = new MiniLayout(true);
        MiniLayout.State previewState = preview.state();
        assertEquals(1.0, previewState.x(), 0.0);
        assertEquals(0.0, previewState.y(), 0.0);
        assertEquals(0f, previewState.size(), 0f);
        assertTrue(previewState.round());
        assertTrue(previewState.follow());
        assertFalse(previewState.rotate());
        assertFalse(previewState.autoZoom());
        assertEquals(0.62, previewState.scale(), 0.0);
        assertEquals(0.0, previewState.angle(), 0.0);

        MiniLayout.Box previewBox = preview.bounds(1000f, 800f);
        assertEquals(320f, previewBox.size(), PIXEL_TOLERANCE);
        assertEquals(1000f - 24f - 320f, previewBox.x(), PIXEL_TOLERANCE);
        assertEquals(24f, previewBox.y(), PIXEL_TOLERANCE);

        MiniLayout live = new MiniLayout(false);
        MiniLayout.Box liveBox = live.bounds(1000f, 800f);
        assertEquals(320f, liveBox.size(), PIXEL_TOLERANCE);
        assertEquals(1000f - 24f - 320f, liveBox.x(), PIXEL_TOLERANCE);
        assertEquals(800f - 24f - 58f - 320f, liveBox.y(), PIXEL_TOLERANCE);
    }

    @Test
    void autoSizeClampsAndSmallScreensStayInsideViewport() {
        MiniLayout layout = new MiniLayout(true);
        assertEquals(190f, layout.bounds(400f, 450f).size(), PIXEL_TOLERANCE);
        assertEquals(360f, layout.bounds(1920f, 1400f).size(), PIXEL_TOLERANCE);

        float[][] sizes = {{320f, 240f}, {200f, 180f}, {120f, 110f}, {0f, 0f}, {-10f, -10f}};
        for (float[] dimensions : sizes) {
            float width = dimensions[0];
            float height = dimensions[1];
            MiniLayout.Box box = layout.bounds(width, height);
            assertTrue(Float.isFinite(box.x()));
            assertTrue(Float.isFinite(box.y()));
            assertTrue(Float.isFinite(box.size()));
            assertTrue(box.size() >= 0f);
            if (width > 0f && height > 58f) {
                assertTrue(box.size() > 0f);
                assertTrue(box.x() >= 0f);
                assertTrue(box.y() >= 0f);
                assertTrue(box.x() + box.size() <= width + PIXEL_TOLERANCE);
                assertTrue(box.y() + box.size() <= height - 58f + PIXEL_TOLERANCE);
            }
        }
    }

    @Test
    void moveClampsBoxToAvailableEdgesAndRoundTripsPixelPosition() {
        MiniLayout layout = new MiniLayout(false);
        layout.bounds(1000f, 800f);

        layout.move(-100f, -100f, 1000f, 800f);
        assertEquals(0.0, layout.state().x(), 0.0);
        assertEquals(0.0, layout.state().y(), 0.0);
        MiniLayout.Box topLeft = layout.bounds(1000f, 800f);
        assertEquals(24f, topLeft.x(), PIXEL_TOLERANCE);
        assertEquals(24f, topLeft.y(), PIXEL_TOLERANCE);

        layout.move(5000f, 5000f, 1000f, 800f);
        assertEquals(1.0, layout.state().x(), 0.0);
        assertEquals(1.0, layout.state().y(), 0.0);
        MiniLayout.Box bottomRight = layout.bounds(1000f, 800f);
        assertEquals(1000f - 24f - 320f, bottomRight.x(), PIXEL_TOLERANCE);
        assertEquals(800f - 58f - 24f - 320f, bottomRight.y(), PIXEL_TOLERANCE);

        layout.move(200f, 150f, 1000f, 800f);
        MiniLayout.Box moved = layout.bounds(1000f, 800f);
        assertEquals(200f, moved.x(), PIXEL_TOLERANCE);
        assertEquals(150f, moved.y(), PIXEL_TOLERANCE);
    }

    @Test
    void resizeKeepsTopLeftAndPreservesPreferencesThenClampsToScreen() {
        MiniLayout layout = new MiniLayout(true);
        layout.bounds(1000f, 800f);
        layout.move(300f, 120f, 1000f, 800f);
        layout.toggleRound();
        layout.toggleFollow();
        layout.manualZoom(0.9);
        layout.manualRotation(0.25);
        layout.toggleRotate();
        layout.toggleAutoZoom();

        layout.resize(240f, 1000f, 800f);
        MiniLayout.Box resized = layout.bounds(1000f, 800f);
        assertEquals(240f, resized.size(), PIXEL_TOLERANCE);
        assertEquals(300f, resized.x(), PIXEL_TOLERANCE);
        assertEquals(120f, resized.y(), PIXEL_TOLERANCE);
        MiniLayout.State resizedState = layout.state();
        assertEquals(240f, resizedState.size(), PIXEL_TOLERANCE);
        assertFalse(resizedState.round());
        assertFalse(resizedState.follow());
        assertTrue(resizedState.rotate());
        assertTrue(resizedState.autoZoom());
        assertEquals(0.9, resizedState.scale(), 0.0);
        assertEquals(0.25, resizedState.angle(), 0.0);

        layout.resize(5000f, 1000f, 800f);
        MiniLayout.Box clamped = layout.bounds(1000f, 800f);
        assertEquals(694f, clamped.size(), PIXEL_TOLERANCE);
        assertTrue(clamped.x() >= 24f - PIXEL_TOLERANCE);
        assertTrue(clamped.y() >= 24f - PIXEL_TOLERANCE);
        assertTrue(clamped.x() + clamped.size() <= 1000f - 24f + PIXEL_TOLERANCE);
        assertTrue(clamped.y() + clamped.size() <= 800f - 58f - 24f + PIXEL_TOLERANCE);

        layout.resize(300f, 320f, 240f);
        MiniLayout.Box small = layout.bounds(320f, 240f);
        assertEquals(134f, small.size(), PIXEL_TOLERANCE);
        assertTrue(small.x() + small.size() <= 320f - 24f + PIXEL_TOLERANCE);
        assertTrue(small.y() + small.size() <= 240f - 58f - 24f + PIXEL_TOLERANCE);
        assertFalse(layout.state().round());
        assertEquals(0.9, layout.state().scale(), 0.0);
    }

    @Test
    void togglesAndResetRestoreDefaultsForEachMode() {
        MiniLayout preview = new MiniLayout(true);
        preview.toggleRound();
        assertFalse(preview.state().round());
        preview.toggleFollow();
        assertFalse(preview.state().follow());
        preview.toggleRotate();
        assertTrue(preview.state().rotate());
        preview.toggleAutoZoom();
        assertTrue(preview.state().autoZoom());
        preview.manualZoom(1.5);
        preview.manualRotation(1.2);
        preview.move(0f, 0f, 1000f, 800f);

        preview.reset();
        MiniLayout.State previewState = preview.state();
        assertEquals(1.0, previewState.x(), 0.0);
        assertEquals(0.0, previewState.y(), 0.0);
        assertTrue(previewState.round());
        assertTrue(previewState.follow());
        assertFalse(previewState.rotate());
        assertFalse(previewState.autoZoom());
        assertEquals(0f, previewState.size(), 0f);
        assertEquals(0.62, previewState.scale(), 0.0);
        assertEquals(0.0, previewState.angle(), 0.0);

        MiniLayout live = new MiniLayout(false);
        live.move(0f, 0f, 1000f, 800f);
        live.toggleRound();
        live.reset();
        assertEquals(1.0, live.state().x(), 0.0);
        assertEquals(1.0, live.state().y(), 0.0);
        assertTrue(live.state().round());
    }

    @Test
    void restoreAppliesValidStateAndRejectsInvalidWithoutMutation() {
        MiniLayout layout = new MiniLayout(false);
        layout.restore(new MiniLayout.State(0.25, 0.75, 250f, false, false, true, true, 1.25, -0.5));
        MiniLayout.State restored = layout.state();
        assertEquals(0.25, restored.x(), 0.0);
        assertEquals(0.75, restored.y(), 0.0);
        assertEquals(250f, restored.size(), 0.0);
        assertFalse(restored.round());
        assertFalse(restored.follow());
        assertTrue(restored.rotate());
        assertTrue(restored.autoZoom());
        assertEquals(1.25, restored.scale(), 0.0);
        assertEquals(-0.5, restored.angle(), 0.0);
        assertEquals(250f, layout.bounds(1000f, 800f).size(), PIXEL_TOLERANCE);

        layout.restore(new MiniLayout.State(0.5, 0.5, 0f, true, true, false, false, 0.62, 0.0));
        assertEquals(0f, layout.state().size(), 0.0);

        layout.restore(new MiniLayout.State(2.0, -1.0, 200f, true, true, false, false, 0.62, 0.0));
        assertEquals(1.0, layout.state().x(), 0.0);
        assertEquals(0.0, layout.state().y(), 0.0);

        MiniLayout.State before = layout.state();
        assertThrows(IllegalArgumentException.class, () -> layout.restore(null));
        assertThrows(IllegalArgumentException.class, () -> layout.restore(
                new MiniLayout.State(Double.NaN, 0.5, 0f, true, true, false, false, 0.62, 0.0)));
        assertThrows(IllegalArgumentException.class, () -> layout.restore(
                new MiniLayout.State(0.5, Double.POSITIVE_INFINITY, 0f, true, true, false, false, 0.62, 0.0)));
        assertThrows(IllegalArgumentException.class, () -> layout.restore(
                new MiniLayout.State(0.5, 0.5, Float.NaN, true, true, false, false, 0.62, 0.0)));
        assertThrows(IllegalArgumentException.class, () -> layout.restore(
                new MiniLayout.State(0.5, 0.5, Float.POSITIVE_INFINITY, true, true, false, false, 0.62, 0.0)));
        assertThrows(IllegalArgumentException.class, () -> layout.restore(
                new MiniLayout.State(0.5, 0.5, -1f, true, true, false, false, 0.62, 0.0)));
        assertThrows(IllegalArgumentException.class, () -> layout.restore(
                new MiniLayout.State(0.5, 0.5, 0f, true, true, false, false, Double.NaN, 0.0)));
        assertThrows(IllegalArgumentException.class, () -> layout.restore(
                new MiniLayout.State(0.5, 0.5, 0f, true, true, false, false, Double.POSITIVE_INFINITY, 0.0)));
        assertThrows(IllegalArgumentException.class, () -> layout.restore(
                new MiniLayout.State(0.5, 0.5, 0f, true, true, false, false, -0.5, 0.0)));
        assertThrows(IllegalArgumentException.class, () -> layout.restore(
                new MiniLayout.State(0.5, 0.5, 0f, true, true, false, false, 0.0, 0.0)));
        assertThrows(IllegalArgumentException.class, () -> layout.restore(
                new MiniLayout.State(0.5, 0.5, 0f, true, true, false, false, 0.62, Double.NaN)));
        assertThrows(IllegalArgumentException.class, () -> layout.restore(
                new MiniLayout.State(0.5, 0.5, 0f, true, true, false, false, 0.62, Double.NEGATIVE_INFINITY)));
        assertEquals(before, layout.state());
    }

    @Test
    void applyFollowsPlayerAndDoesNotRecenterDuringPan() {
        MiniLayout layout = new MiniLayout(false);
        MapCamera camera = new MapCamera(10.0, 20.0, 1.0);
        MapScene.Point player = new MapScene.Point(120.5, -45.25);

        layout.apply(camera, player, 0.0, 0.0, false);
        assertEquals(120.5, camera.x(), 0.0);
        assertEquals(-45.25, camera.y(), 0.0);
        assertEquals(0.62, camera.scale(), ANGLE_TOLERANCE);
        assertEquals(0.0, camera.angle(), ANGLE_TOLERANCE);

        layout.toggleFollow();
        camera.center(5.0, 6.0);
        layout.apply(camera, new MapScene.Point(900.0, 900.0), 0.0, 0.0, false);
        assertEquals(5.0, camera.x(), 0.0);
        assertEquals(6.0, camera.y(), 0.0);

        layout.toggleFollow();
        MapCamera panned = new MapCamera(10.0, 20.0, 1.0);
        panned.pan(6.0, -3.0);
        double pannedX = panned.x();
        double pannedY = panned.y();
        layout.apply(panned, new MapScene.Point(500.0, 500.0), 0.0, 0.0, true);
        assertEquals(pannedX, panned.x(), 0.0);
        assertEquals(pannedY, panned.y(), 0.0);
        assertTrue(Double.isFinite(panned.x()));
        assertTrue(Double.isFinite(panned.y()));
    }

    @Test
    void applyHeadingUpAndManualRotationPreserveChoice() {
        MiniLayout layout = new MiniLayout(false);
        MapCamera camera = new MapCamera(0.0, 0.0, 1.0);
        layout.toggleRotate();

        layout.apply(camera, null, 0.0, 0.0, false);
        assertEquals(-Math.PI / 2.0, camera.angle(), ANGLE_TOLERANCE);
        layout.apply(camera, null, Math.PI / 3.0, 0.0, false);
        assertEquals(-Math.PI / 2.0 - Math.PI / 3.0, camera.angle(), ANGLE_TOLERANCE);

        layout.toggleRotate();
        camera.setAngle(1.0);
        layout.apply(camera, null, Math.PI / 3.0, 0.0, false);
        assertEquals(0.0, camera.angle(), ANGLE_TOLERANCE);

        layout.toggleRotate();
        layout.manualRotation(0.35);
        assertFalse(layout.state().rotate());
        assertEquals(0.35, layout.state().angle(), 0.0);
        layout.apply(camera, null, Math.PI, 0.0, false);
        assertEquals(0.35, camera.angle(), ANGLE_TOLERANCE);

        layout.toggleRotate();
        layout.toggleRotate();
        assertEquals(0.35, layout.state().angle(), 0.0);
        assertThrows(IllegalArgumentException.class, () -> layout.manualRotation(Double.NaN));
    }

    @Test
    void applyAutoZoomIsSmoothBoundedAndUsesMinimapSize() {
        MiniLayout layout = new MiniLayout(false);
        layout.bounds(1920f, 1080f);
        layout.toggleAutoZoom();
        MapCamera camera = new MapCamera(0.0, 0.0, 1.0);

        layout.apply(camera, null, 0.0, 0.0, false);
        double stopped = camera.scale();
        assertEquals(0.62, stopped, ANGLE_TOLERANCE);
        layout.apply(camera, null, 0.0, 30.0, false);
        double slow = camera.scale();
        layout.apply(camera, null, 0.0, 60.0, false);
        double medium = camera.scale();
        layout.apply(camera, null, 0.0, 120.0, false);
        double fast = camera.scale();
        layout.apply(camera, null, 0.0, -120.0, false);
        double reverse = camera.scale();
        layout.apply(camera, null, 0.0, 240.0, false);
        double capped = camera.scale();
        assertTrue(slow < stopped);
        assertTrue(medium < slow);
        assertTrue(fast < medium);
        assertTrue(fast > 0.0);
        assertEquals(reverse, fast, 1e-12);
        assertEquals(fast, capped, 1e-12);

        MiniLayout smaller = new MiniLayout(false);
        smaller.resize(200f, 1920f, 1080f);
        smaller.toggleAutoZoom();
        MapCamera smallerCamera = new MapCamera(0.0, 0.0, 1.0);
        smaller.apply(smallerCamera, null, 0.0, 0.0, false);
        assertTrue(smallerCamera.scale() < stopped);

        layout.manualZoom(0.95);
        assertFalse(layout.state().autoZoom());
        layout.apply(camera, null, 0.0, 120.0, false);
        assertEquals(0.95, camera.scale(), ANGLE_TOLERANCE);
        assertThrows(IllegalArgumentException.class, () -> layout.manualZoom(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> layout.manualZoom(-1.0));
    }
}
