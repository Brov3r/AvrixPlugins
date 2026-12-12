package com.avrix.api.ui;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.api.ui.OverlayLifecycle.State;
import com.lixui.render.Viewport;
import com.lixui.widget.WidgetManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

@Isolated
class OverlayLifecycleTest {
    private final OverlayLifecycle lifecycle = new OverlayLifecycle();
    private final WidgetManager manager = mock(WidgetManager.class);
    private final Listener listener = new Listener();

    @BeforeEach
    void registerListener() {
        EventManager.register(listener);
    }

    @AfterEach
    void unregisterListener() {
        EventManager.unregister(listener);
    }

    @Test
    void firstSubscriberSeesAReadyManagerAfterItsInitialViewportWithoutAResizeEvent() {
        var viewport = new Viewport(1600, 900, 800, 450);
        doAnswer(call -> {
            assertThat(lifecycle.state()).isEqualTo(State.WAITING);
            assertThat(listener.availability).isEmpty();
            return null;
        }).when(manager).resize(viewport);

        apply(0, 0, 800, 450);
        assertThat(lifecycle.ready()).isNull();
        apply(1600, 900, 800, 450);
        OverlayLifecycle.publishAvailability(lifecycle.ready());
        OverlayLifecycle.publishAvailability(lifecycle.ready());

        verify(manager).resize(viewport);
        verifyNoMoreInteractions(manager);
        assertThat(listener.availability).containsExactly(change(true, OverlayAvailabilityReason.INITIALIZED, 1));
        assertThat(listener.resize).isEmpty();
        assertThat(listener.callbackState).isEqualTo(State.AVAILABLE);
        assertThat(listener.callbackThread).isSameAs(Thread.currentThread());
        assertThat(listener.callbackHeldLock).isFalse();
    }

    @Test
    void doesNotReportLossBeforeSuccessfulStartupAndPairsRecreationAndShutdownWithGeneration() {
        OverlayLifecycle.publishAvailability(lifecycle.unavailable(State.FAILED, OverlayAvailabilityReason.FAILED));
        OverlayLifecycle.publishAvailability(lifecycle.unavailable(State.WAITING, OverlayAvailabilityReason.RECREATED));
        assertThat(listener.availability).isEmpty();

        open();
        OverlayLifecycle.publishAvailability(lifecycle.unavailable(State.WAITING, OverlayAvailabilityReason.RECREATED));
        OverlayLifecycle.publishAvailability(lifecycle.unavailable(State.WAITING, OverlayAvailabilityReason.RECREATED));
        open();
        OverlayLifecycle.publishAvailability(lifecycle.unavailable(State.CLOSED, OverlayAvailabilityReason.SHUTDOWN));
        OverlayLifecycle.publishAvailability(lifecycle.unavailable(State.CLOSED, OverlayAvailabilityReason.SHUTDOWN));

        assertThat(listener.availability).containsExactly(
                change(true, OverlayAvailabilityReason.INITIALIZED, 1),
                change(false, OverlayAvailabilityReason.RECREATED, 1),
                change(true, OverlayAvailabilityReason.RECREATED, 2),
                change(false, OverlayAvailabilityReason.SHUTDOWN, 2)
        );
        assertThat(listener.resize).isEmpty();
        assertThat(listener.callbackState).isEqualTo(State.CLOSED);
    }

    @Test
    void reportsLogicalAndFramebufferChangesButNotMinimizationOrSameSizeRestore() {
        open();
        apply(1600, 900, 800, 450);
        apply(0, 0, 800, 450);
        apply(1600, 900, 800, 450);
        apply(1600, 900, 1000, 562);
        apply(2000, 1124, 1000, 562);

        var logicalChange = new Viewport(1600, 900, 1000, 562);
        var framebufferChange = new Viewport(2000, 1124, 1000, 562);
        assertThat(listener.resize).containsExactly(new Resize(1, logicalChange), new Resize(1, framebufferChange));
        assertThat(listener.availability).containsExactly(change(true, OverlayAvailabilityReason.INITIALIZED, 1));
        verify(manager).resize(new Viewport(1600, 900, 800, 450));
        verify(manager).resize(logicalChange);
        verify(manager).resize(framebufferChange);
        verifyNoMoreInteractions(manager);
    }

    @Test
    void failedViewportApplicationDoesNotPublishAndFailureRetiresOnlyAnAvailableGeneration() {
        open();
        var next = new Viewport(1920, 1080, 960, 540);
        doThrow(new IllegalStateException("resize failed")).doNothing().when(manager).resize(next);

        assertThatThrownBy(() -> apply(1920, 1080, 960, 540)).hasMessage("resize failed");
        assertThat(listener.resize).isEmpty();
        apply(1920, 1080, 960, 540);
        assertThat(listener.resize).containsExactly(new Resize(1, next));

        OverlayLifecycle.publishAvailability(lifecycle.unavailable(State.FAILED, OverlayAvailabilityReason.FAILED));
        OverlayLifecycle.publishAvailability(lifecycle.unavailable(State.CLOSED, OverlayAvailabilityReason.SHUTDOWN));
        assertThat(listener.availability).containsExactly(
                change(true, OverlayAvailabilityReason.INITIALIZED, 1),
                change(false, OverlayAvailabilityReason.FAILED, 1)
        );
    }

    private void open() {
        apply(1600, 900, 800, 450);
        OverlayLifecycle.publishAvailability(lifecycle.ready());
    }

    private void apply(int physicalWidth, int physicalHeight, int logicalWidth, int logicalHeight) {
        Viewport change = lifecycle.applyViewport(manager, physicalWidth, physicalHeight, logicalWidth, logicalHeight);
        lifecycle.publishResize(change);
    }

    private static OverlayLifecycle.Availability change(boolean ready, OverlayAvailabilityReason reason, long id) {
        return new OverlayLifecycle.Availability(ready, reason, id);
    }

    private record Resize(long generation, Viewport viewport) {
    }

    private final class Listener {
        private final List<OverlayLifecycle.Availability> availability = new ArrayList<>();
        private final List<Resize> resize = new ArrayList<>();
        private State callbackState;
        private Thread callbackThread;
        private boolean callbackHeldLock;

        @SubscribeEvent(AvrixEvents.OVERLAY_AVAILABILITY_CHANGED)
        void availability(boolean available, OverlayAvailabilityReason reason, long generation) {
            availability.add(change(available, reason, generation));
            callbackState = lifecycle.state();
            callbackThread = Thread.currentThread();
            callbackHeldLock = Thread.holdsLock(lifecycle);
        }

        @SubscribeEvent(AvrixEvents.OVERLAY_RESIZED)
        void resize(long generation, Viewport viewport) {
            resize.add(new Resize(generation, viewport));
        }
    }
}
