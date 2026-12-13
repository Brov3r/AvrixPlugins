package io.github.brov3r.chatx.ui;

import io.github.brov3r.chatx.ui.widget.SoundInput;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;

/**
 * In-memory chat composer history navigated with the Up and Down keys.
 */
final class ComposerHistory {
    private static final int MAX_ENTRIES = 50;
    private static final long NO_PENDING = -1;

    private final SoundInput input;
    private final List<String> entries = new ArrayList<>();
    private final ConcurrentLinkedQueue<Runnable> results = new ConcurrentLinkedQueue<>();
    private int cursor;
    private String draft = "";
    private long revision;
    private long session;
    private long pendingRevision = NO_PENDING;
    private boolean navigatingProgrammatically;

    /**
     * Creates a history bound to the supplied composer input.
     *
     * @param input composer input that receives history callbacks
     */
    ComposerHistory(SoundInput input) {
        this.input = input;
        input.setHistoryActions(this::previous, this::next);
        input.setOnChange(text -> onInputChanged());
    }

    /**
     * Selects the previous history entry, or does nothing at the oldest entry.
     */
    void previous() {
        if (entries.isEmpty()) {
            return;
        }
        if (cursor >= entries.size()) {
            draft = input.text();
            cursor = entries.size() - 1;
        } else if (cursor > 0) {
            cursor--;
        } else {
            return;
        }
        show(entries.get(cursor));
    }

    /**
     * Selects the next history entry, or restores the draft after the newest entry.
     */
    void next() {
        if (entries.isEmpty() || cursor >= entries.size()) {
            return;
        }
        if (cursor == entries.size() - 1) {
            cursor = entries.size();
            show(draft);
            return;
        }
        cursor++;
        show(entries.get(cursor));
    }

    /**
     * Creates a success callback that records the sent text once the send completes.
     * A text submitted unchanged from history restores the saved draft instead of clearing.
     *
     * @param text trimmed composer text passed to the successful send
     * @return callback to run after the send succeeds
     */
    Runnable submitted(String text) {
        String message = text == null ? "" : text.strip();
        long capturedSession = session;
        long capturedRevision = revision;
        boolean restoreDraft = cursor < entries.size();
        return () -> {
            if (session != capturedSession) {
                return;
            }
            boolean atEnd = cursor >= entries.size();
            int removed = message.isEmpty() ? 0 : remember(message);
            if (revision == capturedRevision) {
                cursor = entries.size();
                if (restoreDraft) {
                    show(draft);
                } else {
                    draft = "";
                    show("");
                }
                return;
            }
            if (atEnd) {
                cursor = entries.size();
            } else {
                cursor = Math.max(0, cursor - removed);
            }
        };
    }

    /**
     * Prepares a send whose result is applied later on the render thread.
     * The same revision stays pending until {@link #applyResults()} runs on that thread.
     *
     * @param text     trimmed composer text passed to the successful send
     * @param dispatch operation that sends the text and reports whether it succeeded
     * @return game-thread task, or null when this revision is already pending
     */
    Runnable prepareSend(String text, BooleanSupplier dispatch) {
        long capturedSession = session;
        long capturedRevision = revision;
        if (pendingRevision == capturedRevision) {
            return null;
        }
        pendingRevision = capturedRevision;
        Runnable submitted = submitted(text);
        return () -> {
            boolean success = false;
            try {
                success = dispatch.getAsBoolean();
            } finally {
                queueResult(capturedSession, capturedRevision, success, submitted);
            }
        };
    }

    /**
     * Runs every completed send result in completion order on the render thread.
     */
    void applyResults() {
        Runnable result;
        while ((result = results.poll()) != null) {
            result.run();
        }
    }

    /**
     * Drops every history entry and invalidates pending success callbacks.
     */
    void clear() {
        session++;
        pendingRevision = NO_PENDING;
        results.clear();
        entries.clear();
        cursor = 0;
        draft = "";
        navigatingProgrammatically = false;
    }

    private void onInputChanged() {
        revision++;
        if (!navigatingProgrammatically) {
            cursor = entries.size();
        }
    }

    private int remember(String message) {
        if (!entries.isEmpty() && entries.get(entries.size() - 1).equals(message)) {
            return 0;
        }
        entries.add(message);
        int removed = 0;
        while (entries.size() > MAX_ENTRIES) {
            entries.remove(0);
            removed++;
        }
        return removed;
    }

    private void queueResult(long capturedSession, long capturedRevision, boolean success,
                             Runnable callback) {
        results.add(() -> completeResult(capturedSession, capturedRevision, success, callback));
    }

    private void completeResult(long capturedSession, long capturedRevision, boolean success,
                                Runnable callback) {
        if (session != capturedSession) {
            return;
        }
        if (pendingRevision == capturedRevision) {
            pendingRevision = NO_PENDING;
        }
        if (success) {
            callback.run();
        }
    }

    private void show(String value) {
        navigatingProgrammatically = true;
        try {
            input.setText(value);
        } finally {
            navigatingProgrammatically = false;
        }
    }
}
