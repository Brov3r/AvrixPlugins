package com.avrix.api.ui;

import com.lixui.input.InputState;
import com.lixui.input.Key;
import com.lixui.input.Modifiers;
import com.lixui.input.MouseButton;
import com.lixui.input.event.CharTyped;
import com.lixui.input.event.InputEvent;
import com.lixui.input.event.KeyPressed;
import com.lixui.input.event.PointerPressed;
import com.lixui.input.event.PointerReleased;
import com.lixui.input.event.PointerScrolled;
import com.lixui.input.event.TextComposition;
import com.lixui.render.RenderBackend;
import com.lixui.widget.Widget;
import com.lixui.widget.WidgetManager;
import com.lixui.widget.control.Button;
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
        when(manager.processInput(overlayPress)).thenReturn(true);

        assertThat(route(overlayPress, -1)).isTrue();
        assertThat(route(gamePress, -1)).isFalse();
        assertThat(router.ownsButton(MouseButton.LEFT.ordinal())).isTrue();
        assertThat(router.ownsButton(MouseButton.RIGHT.ordinal())).isFalse();
        assertThat(router.blocksGameHover(true)).isFalse();

        assertThat(route(overlayRelease, -1)).isTrue();
        assertThat(route(gameRelease, -1)).isFalse();
        assertThat(router.keepsAdapter()).isFalse();
        assertThat(router.blocksGameHover(true)).isTrue();
        verify(manager).processInput(overlayRelease);
        verify(manager).processInput(gameRelease);
    }

    @Test
    void forwardsOnlyWheelEventsThatLixUiDidNotConsume() {
        var consumed = new PointerScrolled(10, 10, 0, 1);
        var unconsumed = new PointerScrolled(10, 10, 0, -1);
        when(manager.processInput(consumed)).thenReturn(true);

        assertThat(route(consumed, -1)).isTrue();
        assertThat(route(unconsumed, -1)).isFalse();
        verify(manager).processInput(consumed);
        verify(manager).processInput(unconsumed);
    }

    @Test
    void routesCompositionOnlyWhileTheOverlayHasKeyboardFocus() {
        var preview = new TextComposition("", "ka", 2);
        var commit = new TextComposition("か", "", 0);
        input.focusChanged(true);
        when(manager.processInput(preview)).thenReturn(true);

        assertThat(route(preview, -1)).isTrue();
        verify(manager).processInput(preview);

        input.focusChanged(false);
        assertThat(route(commit, -1)).isFalse();
        verify(manager, never()).processInput(commit);
    }

    @Test
    void suppressesFollowUpTextAndKeyReleaseAfterTheOverlayLosesFocus() {
        int key = 65;
        input.focusChanged(true);
        when(manager.processInput(new KeyPressed(Key.A, Modifiers.NONE, false))).thenReturn(true);
        input.keyPressed(Key.A, Modifiers.NONE, false);

        assertThat(router.drain(input, manager, key)).isTrue();
        assertThat(router.ownsKey(key)).isTrue();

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

        when(manager.wantsKeyboard()).thenReturn(true);
        input.keyPressed(Key.A, Modifiers.NONE, true);
        assertThat(router.drain(input, manager, key)).isFalse();
        var repeatText = new CharTyped('a');
        assertThat(route(repeatText, -1)).isTrue();
        verify(manager, never()).processInput(repeatText);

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
        }).when(manager).processInput(press);

        assertThat(route(press, -1)).isTrue();
        assertThat(router.takeFailure()).isSameAs(failure);
        assertThat(router.keepsAdapter()).isTrue();
        input.pointerReleased(100, 100, MouseButton.LEFT, Modifiers.NONE);
        assertThat(router.drain(input, null, -1)).isTrue();
        assertThat(router.keepsAdapter()).isFalse();
    }

    @Test
    void tabNavigatesWithoutReservingUnrelatedGameKeys() {
        try (var widgets = new WidgetManager(input, mock(RenderBackend.class))) {
            var button = new Button();
            widgets.add(button);
            input.focusChanged(true);
            input.keyPressed(Key.TAB, Modifiers.NONE, false);
            assertThat(router.drain(input, widgets, 258)).isTrue();
            assertThat(widgets.focused()).isSameAs(button);
            assertThat(router.hasFocus(widgets)).isFalse();
            input.keyReleased(Key.TAB, Modifiers.NONE);
            assertThat(router.drain(input, widgets, 258)).isTrue();
            input.keyPressed(Key.A, Modifiers.NONE, false);
            assertThat(router.drain(input, widgets, 65)).isFalse();
        }
    }

    @Test
    void modalBlocksKeyboardAndPointerEvenWithoutAHoveredOrFocusedWidget() {
        try (var widgets = new WidgetManager(input, mock(RenderBackend.class))) {
            var modal = new Widget() {
                /**
                 * Reserves host input while this modal is interactive.
                 *
                 * @return true to block input outside the modal
                 */
                @Override
                protected boolean blocksHostInput() {
                    return true;
                }
            };
            widgets.add(modal);
            input.focusChanged(true);
            input.pointerScrolled(100, 100, 0, 1);
            assertThat(router.drain(input, widgets, -1)).isTrue();
            assertThat(router.hasFocus(widgets)).isTrue();
            assertThat(router.blocksPointer(widgets)).isTrue();
            modal.setVisible(false);
            assertThat(router.hasFocus(widgets)).isFalse();
            assertThat(router.blocksPointer(widgets)).isFalse();
        }
    }

    private boolean route(InputEvent event, int key) {
        input.add(event);
        return router.drain(input, manager, key);
    }
}
