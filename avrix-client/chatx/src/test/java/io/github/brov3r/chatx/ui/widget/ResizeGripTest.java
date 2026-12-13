package io.github.brov3r.chatx.ui.widget;

import com.lixui.geometry.Point;
import com.lixui.geometry.Rect;
import com.lixui.widget.container.Window;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ResizeGripTest {
    private static final float START_X = 100;
    private static final float START_Y = 100;
    private static final float START_WIDTH = 300;
    private static final float START_HEIGHT = 200;
    private static final float GRIP_SIZE = 12;
    private static final float RIGHT_EDGE = START_X + START_WIDTH;

    @Test
    void verticalDragsAfterRightEdgeClampKeepTheWidth() {
        Window window = newWindow();
        ResizeGrip grip = newGrip(window);

        grip.startResize(6, 6);
        grip.resizeTo(22, 6);
        pinRightEdge(window, grip);
        assertThat(window.bounds().width()).isEqualTo(316f);

        float[] cursorY = {314f, 344f};
        float[] expectedHeight = {220f, 250f};
        for (int index = 0; index < cursorY.length; index++) {
            Point origin = grip.absolutePosition();
            grip.resizeTo(410 - origin.x(), cursorY[index] - origin.y());
            pinRightEdge(window, grip);

            assertThat(window.bounds().width()).isEqualTo(316f);
            assertThat(window.bounds().height()).isEqualTo(expectedHeight[index]);
        }
    }

    @Test
    void draggingBeyondTheMinimumKeepsTheMinimumSize() {
        Window window = newWindow();
        ResizeGrip grip = newGrip(window);

        grip.startResize(6, 6);
        grip.resizeTo(-200, -200);

        assertThat(window.bounds().width()).isEqualTo(120f);
        assertThat(window.bounds().height()).isEqualTo(60f);
    }

    private static Window newWindow() {
        Window window = new Window();
        window.setMinimumSize(120, 60);
        window.setBounds(new Rect(START_X, START_Y, START_WIDTH, START_HEIGHT));
        return window;
    }

    private static ResizeGrip newGrip(Window window) {
        ResizeGrip grip = new ResizeGrip(window);
        window.add(grip);
        grip.setBounds(new Rect(START_WIDTH - GRIP_SIZE, START_HEIGHT - GRIP_SIZE,
                GRIP_SIZE, GRIP_SIZE));
        return grip;
    }

    private static void pinRightEdge(Window window, ResizeGrip grip) {
        float width = window.bounds().width();
        float height = window.bounds().height();
        window.setBounds(new Rect(RIGHT_EDGE - width, START_Y, width, height));
        grip.setBounds(new Rect(width - GRIP_SIZE, height - GRIP_SIZE, GRIP_SIZE, GRIP_SIZE));
    }
}
