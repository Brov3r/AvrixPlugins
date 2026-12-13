package io.github.brov3r.chatx.ui.widget;

import com.lixui.input.Key;
import com.lixui.input.Modifiers;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class SoundInputTest {

    @Test
    void historyActionsConsumeOnlyUnmodifiedArrowKeys() {
        SoundInput input = new SoundInput();
        AtomicInteger previous = new AtomicInteger();
        AtomicInteger next = new AtomicInteger();
        input.setHistoryActions(previous::incrementAndGet, next::incrementAndGet);

        assertThat(input.onKeyPressed(Key.UP, Modifiers.NONE, false)).isTrue();
        assertThat(input.onKeyPressed(Key.DOWN, Modifiers.NONE, false)).isTrue();
        assertThat(previous).hasValue(1);
        assertThat(next).hasValue(1);

        assertThat(input.onKeyPressed(Key.UP, new Modifiers(true, false, false, false), false)).isFalse();
        assertThat(input.onKeyPressed(Key.DOWN, new Modifiers(false, true, false, false), false)).isFalse();
        assertThat(previous).hasValue(1);
        assertThat(next).hasValue(1);
    }

    @Test
    void inputWithoutHistoryActionsLeavesArrowKeysUnhandled() {
        SoundInput recipient = new SoundInput();

        assertThat(recipient.onKeyPressed(Key.UP, Modifiers.NONE, false)).isFalse();
        assertThat(recipient.onKeyPressed(Key.DOWN, Modifiers.NONE, false)).isFalse();
    }

    @Test
    void heldEscapeRunsTheActionOnlyOnce() {
        SoundInput input = new SoundInput();
        AtomicInteger escapes = new AtomicInteger();
        input.setOnEscape(escapes::incrementAndGet);

        assertThat(input.onKeyPressed(Key.ESCAPE, Modifiers.NONE, false)).isTrue();
        assertThat(input.onKeyPressed(Key.ESCAPE, Modifiers.NONE, true)).isTrue();
        assertThat(escapes).hasValue(1);
    }
}
