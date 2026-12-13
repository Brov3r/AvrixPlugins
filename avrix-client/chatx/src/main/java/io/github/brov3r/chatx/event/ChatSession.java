package io.github.brov3r.chatx.event;

import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Tracks one multiplayer chat session across the game and render threads.
 * <p>
 * Game-thread code calls {@link #start(Runnable)} and {@link #end()} and schedules the returned
 * runnables on the render thread. Render-thread actions only take effect while their captured
 * generation is still current, so a late event from a finished session can neither reopen nor
 * append to the session that replaced it.
 */
final class ChatSession {
    private final Queue<Runnable> pending = new ConcurrentLinkedQueue<>();
    private volatile long generation;
    private volatile long readyGeneration = -1;
    private volatile boolean started;

    /**
     * Starts a session and returns its activation task for the render thread.
     * <p>
     * A duplicate start while the session is active keeps the current generation, and a repeated
     * activation task runs the callback only once.
     *
     * @param onStart render-thread action that activates the chat window
     * @return guarded activation task to schedule on the render thread
     * @throws NullPointerException if {@code onStart} is null
     */
    Runnable start(Runnable onStart) {
        Objects.requireNonNull(onStart, "onStart");
        if (!started) {
            // Advance before capturing so actions created after the previous end() cannot leak in.
            ++generation;
            started = true;
        }
        long captured = generation;
        return () -> {
            if (!started || generation != captured || readyGeneration == captured) {
                return;
            }
            onStart.run();
            readyGeneration = captured;
        };
    }

    /**
     * Ends the session immediately and invalidates every task obtained from this instance.
     * <p>
     * Tasks that never reached the render thread are discarded before the caller schedules the
     * session cleanup.
     */
    void end() {
        ++generation;
        started = false;
        pending.clear();
    }

    /**
     * Reports whether the activation task of the current session already ran on the render thread.
     *
     * @return true when the current session is started and activated
     */
    boolean ready() {
        return started && readyGeneration == generation;
    }

    /**
     * Reports whether a session is started, even before its render-thread activation.
     *
     * @return true after {@link #start(Runnable)} and before {@link #end()}
     */
    boolean started() {
        return started;
    }

    /**
     * Remembers a lifecycle or tab operation until the render thread runs it.
     * <p>
     * The returned wrapper removes and runs the operation only once. When {@code AvrixUi.run}
     * discards the wrapper because the overlay is unavailable, the operation stays queued for
     * {@link #replayPending()} after the next attachment.
     *
     * @param action render-thread operation originating from the game thread
     * @return wrapper that runs the operation once, or not at all when it is replayed first
     * @throws NullPointerException if {@code action} is null
     */
    Runnable schedule(Runnable action) {
        Objects.requireNonNull(action, "action");
        pending.add(action);
        return () -> {
            if (pending.remove(action)) {
                action.run();
            }
        };
    }

    /**
     * Runs the operations still queued from an unavailable overlay in their original order.
     * <p>
     * Must be called on the render thread after the widgets are attached again. Operations that
     * already ran are no longer queued and are not repeated.
     */
    void replayPending() {
        Runnable task;
        while ((task = pending.poll()) != null) {
            task.run();
        }
    }

    /**
     * Wraps a game-thread event so it is dropped once its session is no longer current.
     * <p>
     * The guard does not require the session to be activated because the activation task is always
     * scheduled before the events it enables.
     *
     * @param action render-thread action produced by the current game-thread event
     * @return guarded task that runs only while the captured session remains started
     * @throws NullPointerException if {@code action} is null
     */
    Runnable guard(Runnable action) {
        Objects.requireNonNull(action, "action");
        long captured = generation;
        return () -> {
            if (started && generation == captured) {
                action.run();
            }
        };
    }
}
