package io.github.brov3r.chatx.ui;

import io.github.brov3r.chatx.ui.widget.SoundInput;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ComposerHistoryTest {
    private final SoundInput input = new SoundInput();
    private final ComposerHistory history = new ComposerHistory(input);

    @Test
    void navigatesFromNewestToOldestWithoutWrapping() {
        history.submitted("first").run();
        history.submitted("second").run();

        history.previous();
        assertThat(input.text()).isEqualTo("second");
        history.previous();
        assertThat(input.text()).isEqualTo("first");
        history.previous();
        assertThat(input.text()).isEqualTo("first");

        history.next();
        assertThat(input.text()).isEqualTo("second");
        history.next();
        assertThat(input.text()).isEmpty();
        history.next();
        assertThat(input.text()).isEmpty();
    }

    @Test
    void restoresTheDraftExactlyAndRecallsCommands() {
        history.submitted("/command").run();
        input.setText("  exact draft  ");

        history.previous();
        assertThat(input.text()).isEqualTo("/command");
        history.next();
        assertThat(input.text()).isEqualTo("  exact draft  ");
    }

    @Test
    void emptyHistoryLeavesTheInputUntouched() {
        input.setText("draft");

        history.previous();
        history.next();

        assertThat(input.text()).isEqualTo("draft");
    }

    @Test
    void consecutiveDuplicatesAreNotStored() {
        history.submitted("before").run();
        history.submitted("same").run();
        history.submitted("same").run();

        history.previous();
        assertThat(input.text()).isEqualTo("same");
        history.previous();
        assertThat(input.text()).isEqualTo("before");
    }

    @Test
    void keepsOnlyTheLatestFiftyMessages() {
        for (int index = 0; index < 51; index++) {
            history.submitted("m" + index).run();
        }

        for (int index = 50; index >= 1; index--) {
            history.previous();
            assertThat(input.text()).isEqualTo("m" + index);
        }
        history.previous();
        assertThat(input.text()).isEqualTo("m1");
    }

    @Test
    void successClearsTheInputWhenNothingChanged() {
        input.setText("sending");

        history.submitted("sending").run();

        assertThat(input.text()).isEmpty();
    }

    @Test
    void successfulHistorySubmissionRestoresTheDraft() {
        history.submitted("sent").run();
        input.setText("  exact draft  ");
        history.previous();

        Runnable send = history.prepareSend("sent", () -> true);
        assertThat(send).isNotNull();
        send.run();

        assertThat(input.text()).isEqualTo("sent");
        assertThat(history.prepareSend("sent", () -> true)).isNull();

        history.applyResults();

        assertThat(input.text()).isEqualTo("  exact draft  ");
    }

    @Test
    void sameRevisionCannotBeSentTwiceBeforeResultIsApplied() {
        input.setText("hello");
        AtomicInteger dispatches = new AtomicInteger();
        Runnable first = history.prepareSend("hello", () -> {
            dispatches.incrementAndGet();
            return true;
        });
        assertThat(first).isNotNull();

        assertThat(history.prepareSend("hello", () -> {
            dispatches.incrementAndGet();
            return true;
        })).isNull();
        assertThat(dispatches).hasValue(0);

        first.run();
        assertThat(dispatches).hasValue(1);
    }

    @Test
    void failedSendCanBeRetriedWithoutEditing() {
        input.setText("hello");
        Runnable rejected = history.prepareSend("hello", () -> false);
        assertThat(rejected).isNotNull();
        rejected.run();
        history.applyResults();

        assertThat(input.text()).isEqualTo("hello");
        Runnable retry = history.prepareSend("hello", () -> true);
        assertThat(retry).isNotNull();
        retry.run();
        history.applyResults();

        assertThat(input.text()).isEmpty();
    }

    @Test
    void lateResultFromPreviousSessionDoesNotAffectNewSend() {
        input.setText("old");
        Runnable oldSend = history.prepareSend("old", () -> true);
        assertThat(oldSend).isNotNull();
        history.clear();

        input.setText("new");
        Runnable newSend = history.prepareSend("new", () -> true);
        assertThat(newSend).isNotNull();
        oldSend.run();
        history.applyResults();

        assertThat(input.text()).isEqualTo("new");
        assertThat(history.prepareSend("new", () -> true)).isNull();

        newSend.run();
        history.applyResults();
        assertThat(input.text()).isEmpty();
    }

    @Test
    void lateSuccessKeepsAnEditedDraftAtTheEnd() {
        history.submitted("sent").run();
        Runnable late = history.submitted("late");
        input.setText("edited");

        late.run();

        assertThat(input.text()).isEqualTo("edited");
        history.previous();
        assertThat(input.text()).isEqualTo("late");
    }

    @Test
    void lateSuccessKeepsTextEditedBackToTheSameValue() {
        Runnable late = history.submitted("same");
        input.setText("same");
        input.setText("other");
        input.setText("same");

        late.run();

        assertThat(input.text()).isEqualTo("same");
    }

    @Test
    void lateSuccessKeepsAnOlderSelection() {
        history.submitted("one").run();
        history.submitted("two").run();
        history.submitted("three").run();
        history.previous();
        history.previous();
        Runnable late = history.submitted("late");
        history.previous();

        late.run();

        assertThat(input.text()).isEqualTo("one");
        history.next();
        assertThat(input.text()).isEqualTo("two");
    }

    @Test
    void unconfirmedMessagesAreNotRecalled() {
        history.submitted("sent").run();
        history.submitted("unsent");

        history.previous();

        assertThat(input.text()).isEqualTo("sent");
    }

    @Test
    void clearCancelsPendingCallbacksAndKeepsInput() {
        input.setText("draft");
        Runnable pending = history.submitted("late");

        history.clear();
        pending.run();

        assertThat(input.text()).isEqualTo("draft");
        history.previous();
        assertThat(input.text()).isEqualTo("draft");
    }
}
