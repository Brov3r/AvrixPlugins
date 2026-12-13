package io.github.brov3r.chatx.ui;

import com.lixui.geometry.Rect;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WindowPlacementTest {
    private static final float MINIMUM_WIDTH = 407;
    private static final float MINIMUM_HEIGHT = 150;
    private static final Rect VIEWPORT = new Rect(0, 0, 1920, 1080);

    @Test
    void placesTheDefaultWindowAtTheBottomLeftMargin() {
        WindowPlacement placement = new WindowPlacement(Rect.EMPTY);

        Rect bounds = placement.fit(VIEWPORT, MINIMUM_WIDTH, MINIMUM_HEIGHT);

        assertThat(bounds).isEqualTo(new Rect(24, 756, 460, 300));
    }

    @Test
    void keepsTheStoredGeometryWhenItFitsTheViewport() {
        Rect saved = new Rect(120, 200, 500, 350);
        WindowPlacement placement = new WindowPlacement(saved);

        Rect bounds = placement.fit(VIEWPORT, MINIMUM_WIDTH, MINIMUM_HEIGHT);

        assertThat(bounds).isEqualTo(saved);
        assertThat(placement.preferred()).isEqualTo(saved);
    }

    @Test
    void clampsOversizedOffscreenGeometryToANonZeroViewport() {
        Rect viewport = new Rect(10, 20, 1000, 800);
        WindowPlacement placement = new WindowPlacement(new Rect(-500, -500, 2000, 1600));

        Rect bounds = placement.fit(viewport, MINIMUM_WIDTH, MINIMUM_HEIGHT);

        assertThat(bounds).isEqualTo(new Rect(10, 20, 1000, 800));
    }

    @Test
    void restoresThePreferredGeometryAfterATemporaryViewportShrink() {
        Rect saved = new Rect(640, 360, 500, 350);
        WindowPlacement placement = new WindowPlacement(saved);

        Rect shrunk = placement.fit(new Rect(0, 0, 300, 200), MINIMUM_WIDTH, MINIMUM_HEIGHT);

        assertThat(shrunk).isEqualTo(new Rect(0, 0, 300, 200));
        assertThat(placement.preferred()).isEqualTo(saved);
        assertThat(placement.fit(VIEWPORT, MINIMUM_WIDTH, MINIMUM_HEIGHT)).isEqualTo(saved);
    }

    @Test
    void recordsUserMovesAndResizesWithoutDuplicatingUnchangedBounds() {
        WindowPlacement placement = new WindowPlacement(new Rect(100, 200, 500, 350));
        placement.fit(VIEWPORT, MINIMUM_WIDTH, MINIMUM_HEIGHT);

        Rect moved = new Rect(300, 400, 500, 350);
        assertThat(placement.capture(moved, VIEWPORT, MINIMUM_WIDTH, MINIMUM_HEIGHT)).isTrue();
        assertThat(placement.preferred()).isEqualTo(moved);

        Rect resized = new Rect(300, 400, 620, 420);
        assertThat(placement.capture(resized, VIEWPORT, MINIMUM_WIDTH, MINIMUM_HEIGHT)).isTrue();
        assertThat(placement.preferred()).isEqualTo(resized);
        assertThat(placement.fit(VIEWPORT, MINIMUM_WIDTH, MINIMUM_HEIGHT)).isEqualTo(resized);
        assertThat(placement.capture(resized, VIEWPORT, MINIMUM_WIDTH, MINIMUM_HEIGHT)).isFalse();
    }

    @Test
    void keepsPreferredWidthAndOffsetWhenTheWindowOnlyMovesVerticallyInAShrunkViewport() {
        WindowPlacement placement = new WindowPlacement(new Rect(900, 200, 800, 500));
        placement.fit(VIEWPORT, MINIMUM_WIDTH, MINIMUM_HEIGHT);

        Rect shrunk = placement.fit(new Rect(0, 0, 700, 1080), MINIMUM_WIDTH, MINIMUM_HEIGHT);
        assertThat(shrunk).isEqualTo(new Rect(0, 200, 700, 500));

        Rect moved = new Rect(0, 320, 700, 500);
        assertThat(placement.capture(moved, new Rect(0, 0, 700, 1080), MINIMUM_WIDTH, MINIMUM_HEIGHT)).isTrue();
        assertThat(placement.preferred()).isEqualTo(new Rect(900, 320, 800, 500));
        assertThat(placement.capture(moved, new Rect(0, 0, 700, 1080), MINIMUM_WIDTH, MINIMUM_HEIGHT)).isFalse();
        assertThat(placement.fit(VIEWPORT, MINIMUM_WIDTH, MINIMUM_HEIGHT)).isEqualTo(new Rect(900, 320, 800, 500));
    }

    @Test
    void ignoresAnEmptyViewport() {
        Rect saved = new Rect(120, 200, 500, 350);
        WindowPlacement placement = new WindowPlacement(saved);

        assertThat(placement.fit(Rect.EMPTY, MINIMUM_WIDTH, MINIMUM_HEIGHT)).isEqualTo(Rect.EMPTY);
        assertThat(placement.preferred()).isEqualTo(saved);
    }
}
