package com.avrix.api.ui;

import com.lixui.input.InputState;
import com.lixui.input.Key;
import com.lixui.input.Modifiers;
import com.lixui.input.MouseButton;
import com.lixui.input.event.CharTyped;
import com.lixui.input.event.InputEvent;
import com.lixui.input.event.PointerPressed;
import com.lixui.input.event.PointerReleased;
import com.lixui.input.event.PointerScrolled;
import com.lixui.widget.Widget;
import com.lixui.widget.WidgetManager;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UiInputRouterTest {
    private final UiInputRouter router = new UiInputRouter();
    private final InputState input = new InputState();
    private final WidgetManager manager = mock(WidgetManager.class);

    @Test
    void routesEachButtonReleaseToTheOwnerOfItsPress() {
        var overlayPress = new PointerPressed(10, 10, MouseButton.LEFT, Modifiers.NONE);
        var gamePress = new PointerPressed(100, 100, MouseButton.RIGHT, Modifiers.NONE);
        var overlayRelease = new PointerReleased(100, 100, MouseButton.LEFT, Modifiers.NONE);
        var gameRelease = new PointerReleased(10, 10, MouseButton.RIGHT, Modifiers.NONE);
        reportConsumption(overlayPress, true);

        assertThat(route(overlayPress, -1)).isTrue();
        assertThat(route(gamePress, -1)).isFalse();
        assertThat(router.ownsButton(MouseButton.LEFT.ordinal())).isTrue();
        assertThat(router.ownsButton(MouseButton.RIGHT.ordinal())).isFalse();
        assertThat(router.blocksGameHover(true)).isFalse();

        assertThat(route(overlayRelease, -1)).isTrue();
        assertThat(route(gameRelease, -1)).isFalse();
        assertThat(router.keepsAdapter()).isFalse();
        assertThat(router.blocksGameHover(true)).isTrue();
        verify(manager).handle(overlayRelease);
        verify(manager, never()).handle(gameRelease);
    }

    @Test
    void forwardsOnlyWheelEventsThatLixUiDidNotConsume() {
        var consumed = new PointerScrolled(10, 10, 0, 1);
        var unconsumed = new PointerScrolled(10, 10, 0, -1);
        reportConsumption(consumed, true);
        reportConsumption(unconsumed, false);

        assertThat(route(consumed, -1)).isTrue();
        assertThat(route(unconsumed, -1)).isFalse();
        verify(manager).handle(consumed);
        verify(manager).handle(unconsumed);
    }

    @Test
    void suppressesFollowUpTextAndKeyReleaseAfterTheOverlayLosesFocus() {
        var field = mock(Widget.class);
        int key = 65;
        input.focusChanged(true);
        when(manager.focused()).thenReturn(field);
        input.keyPressed(Key.A, Modifiers.NONE, false);

        assertThat(router.drain(input, manager, key)).isTrue();
        assertThat(router.ownsKey(key)).isTrue();

        when(manager.focused()).thenReturn(null);
        input.charTyped('a');
        assertThat(router.drain(input, manager, -1)).isTrue();
        input.keyReleased(Key.A, Modifiers.NONE);
        assertThat(router.drain(input, manager, key)).isTrue();
        assertThat(router.ownsKey(key)).isFalse();

        router.finishPoll();
        input.charTyped('b');
        assertThat(router.drain(input, manager, -1)).isFalse();
    }

    @Test
    void doesNotTypeRepeatsOfAGameKeyIntoANewlyFocusedOverlay() {
        int key = 65;
        input.focusChanged(true);
        input.keyPressed(Key.A, Modifiers.NONE, false);
        assertThat(router.drain(input, manager, key)).isFalse();

        when(manager.focused()).thenReturn(mock(Widget.class));
        input.keyPressed(Key.A, Modifiers.NONE, true);
        assertThat(router.drain(input, manager, key)).isFalse();
        var repeatText = new CharTyped('a');
        assertThat(route(repeatText, -1)).isTrue();
        verify(manager, never()).handle(repeatText);

        input.keyReleased(Key.A, Modifiers.NONE);
        assertThat(router.drain(input, manager, key)).isFalse();
    }

    @Test
    void keepsAnAlreadyConsumedPressPairedWhenItsWidgetThrows() {
        var press = new PointerPressed(10, 10, MouseButton.LEFT, Modifiers.NONE);
        var failure = new IllegalStateException("Widget action failed");
        doAnswer(call -> {
            router.recordConsumption(manager, call.getArgument(0), true);
            throw failure;
        }).when(manager).handle(press);

        assertThat(route(press, -1)).isTrue();
        assertThat(router.takeFailure()).isSameAs(failure);
        assertThat(router.keepsAdapter()).isTrue();
        input.pointerReleased(100, 100, MouseButton.LEFT, Modifiers.NONE);
        assertThat(router.drain(input, null, -1)).isTrue();
        assertThat(router.keepsAdapter()).isFalse();
    }

    private boolean route(InputEvent event, int key) {
        input.add(event);
        return router.drain(input, manager, key);
    }

    private void reportConsumption(InputEvent event, boolean consumed) {
        // The application mixin reports this result from inside WidgetManager.handle.
        doAnswer(call -> {
            router.recordConsumption(manager, call.getArgument(0), consumed);
            return null;
        }).when(manager).handle(event);
    }
}
