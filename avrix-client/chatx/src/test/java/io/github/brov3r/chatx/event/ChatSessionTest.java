package io.github.brov3r.chatx.event;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ChatSessionTest {
    @Test
    void endedSessionDropsStaleStartsAndEventsBeforeTheNextActivation() {
        ChatSession session = new ChatSession();
        AtomicInteger activations = new AtomicInteger();
        AtomicInteger appends = new AtomicInteger();

        Runnable startA = session.start(activations::incrementAndGet);
        assertThat(session.ready()).isFalse();
        startA.run();
        assertThat(session.ready()).isTrue();
        assertThat(activations).hasValue(1);

        Runnable staleEventA = session.guard(appends::incrementAndGet);
        session.end();
        assertThat(session.ready()).isFalse();

        startA.run();
        staleEventA.run();
        assertThat(session.ready()).isFalse();
        assertThat(activations).hasValue(1);
        assertThat(appends).hasValue(0);

        Runnable lateEventA = session.guard(appends::incrementAndGet);
        Runnable startB = session.start(activations::incrementAndGet);
        assertThat(session.ready()).isFalse();

        startA.run();
        lateEventA.run();
        assertThat(session.ready()).isFalse();
        assertThat(activations).hasValue(1);

        startB.run();
        assertThat(session.ready()).isTrue();
        assertThat(activations).hasValue(2);

        Runnable eventB = session.guard(appends::incrementAndGet);
        eventB.run();
        assertThat(appends).hasValue(1);
    }

    @Test
    void duplicateStartActivatesTheSessionOnlyOnce() {
        ChatSession session = new ChatSession();
        AtomicInteger activations = new AtomicInteger();

        Runnable first = session.start(activations::incrementAndGet);
        Runnable duplicate = session.start(activations::incrementAndGet);

        duplicate.run();
        first.run();
        duplicate.run();

        assertThat(activations).hasValue(1);
        assertThat(session.ready()).isTrue();
    }

    @Test
    void startScheduledBeforeEndDoesNotActivateAndTheNextStartIsAllowed() {
        ChatSession session = new ChatSession();
        AtomicInteger activations = new AtomicInteger();

        Runnable delayedStartA = session.start(activations::incrementAndGet);
        session.end();
        assertThat(session.started()).isFalse();
        assertThat(session.ready()).isFalse();

        delayedStartA.run();
        assertThat(activations).hasValue(0);
        assertThat(session.ready()).isFalse();

        Runnable startB = session.start(activations::incrementAndGet);
        startB.run();
        assertThat(activations).hasValue(1);
        assertThat(session.ready()).isTrue();
    }

    @Test
    void replayPendingRunsQueuedSessionAndTabTasksInOrderOnce() {
        ChatSession session = new ChatSession();
        List<String> order = new ArrayList<>();

        Runnable activation = session.schedule(session.start(() -> order.add("start")));
        Runnable tabAdded = session.schedule(session.guard(() -> order.add("add")));
        Runnable tabRemoved = session.schedule(session.guard(() -> order.add("remove")));

        session.replayPending();
        assertThat(order).containsExactly("start", "add", "remove");

        activation.run();
        tabAdded.run();
        tabRemoved.run();
        session.replayPending();
        assertThat(order).containsExactly("start", "add", "remove");
    }

    @Test
    void endDiscardsQueuedSessionTasks() {
        ChatSession session = new ChatSession();
        AtomicInteger runs = new AtomicInteger();

        Runnable activation = session.schedule(session.start(runs::incrementAndGet));
        Runnable tabTask = session.schedule(runs::incrementAndGet);

        session.end();
        session.replayPending();
        activation.run();
        tabTask.run();

        assertThat(runs).hasValue(0);
        assertThat(session.started()).isFalse();
    }
}
