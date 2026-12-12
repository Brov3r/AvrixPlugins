package com.avrix.api.scheduler;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SchedulerTest {

    private static final Duration FIVE_NANOS = Duration.ofNanos(5);
    private static final Duration TEN_NANOS = Duration.ofNanos(10);

    private final AtomicLong clock = new AtomicLong();
    private final Scheduler scheduler = new Scheduler(clock::get, true);
    private final Object owner = new Object();

    @Test
    void runsDueWorkInDeadlineOrderAndKeepsFifoForEqualDeadlines() {
        List<String> calls = new ArrayList<>();
        scheduler.runLaterOnTick(owner, TEN_NANOS, () -> calls.add("last"));
        scheduler.runLaterOnTick(owner, FIVE_NANOS, () -> calls.add("first at five"));
        scheduler.runLaterOnTick(owner, FIVE_NANOS, () -> calls.add("second at five"));
        ScheduledTask immediate = scheduler.runNextTick(owner, () -> calls.add("immediate"));

        assertThat(calls).isEmpty();
        scheduler.runTick();
        assertThat(calls).containsExactly("immediate");
        assertThat(immediate.isDone()).isTrue();
        assertThat(immediate.isCancelled()).isFalse();
        assertThat(immediate.cancel()).isFalse();

        clock.set(4);
        scheduler.runTick();
        assertThat(calls).containsExactly("immediate");

        clock.set(10);
        scheduler.runTick();
        assertThat(calls).containsExactly("immediate", "first at five", "second at five", "last");
    }

    @Test
    void reentrantPassDoesNotRunQueuedWorkOrAdmitTasksThatBecomeDueMidPass() {
        List<String> calls = new ArrayList<>();
        scheduler.runNextTick(owner, () -> {
            calls.add("outer start");
            scheduler.runNextTick(owner, () -> calls.add("added inside callback"));
            clock.set(10);
            scheduler.runTick();
            calls.add("outer end");
        });
        scheduler.runNextTick(owner, () -> calls.add("existing ready task"));
        scheduler.runLaterOnTick(owner, FIVE_NANOS, () -> calls.add("became due"));

        scheduler.runTick();
        assertThat(calls).containsExactly("outer start", "outer end", "existing ready task");
        scheduler.runTick();
        assertThat(calls).containsExactly(
                "outer start", "outer end", "existing ready task", "added inside callback", "became due"
        );
    }

    @Test
    void repeatsUsingCompletionTimeWithoutReplayAfterAStall() {
        List<Long> starts = new ArrayList<>();
        ScheduledTask handle = scheduler.runRepeatingOnTick(owner, FIVE_NANOS, TEN_NANOS, () -> {
            starts.add(clock.get());
            clock.addAndGet(3);
        });

        clock.set(4);
        scheduler.runTick();
        assertThat(starts).isEmpty();
        clock.set(5);
        scheduler.runTick();
        assertThat(starts).containsExactly(5L);

        clock.set(17);
        scheduler.runTick();
        assertThat(starts).containsExactly(5L);
        clock.set(18);
        scheduler.runTick();
        assertThat(starts).containsExactly(5L, 18L);

        clock.set(1000);
        scheduler.runTick();
        scheduler.runTick();
        assertThat(starts).containsExactly(5L, 18L, 1000L);
        assertThat(handle.isDone()).isFalse();
    }

    @Test
    void delayedAndRepeatingRenderTasksOnlyAdvanceOnFrames() {
        List<String> calls = new ArrayList<>();
        ScheduledTask repeating = scheduler.runRepeatingOnRender(owner, Duration.ZERO, TEN_NANOS,
                () -> calls.add("repeat"));
        ScheduledTask delayed = scheduler.runLaterOnRender(owner, FIVE_NANOS, () -> calls.add("delayed"));

        scheduler.runRenderFrame();
        assertThat(calls).containsExactly("repeat");
        clock.set(10);
        scheduler.runTick();
        assertThat(calls).containsExactly("repeat");
        scheduler.runRenderFrame();

        assertThat(calls).containsExactly("repeat", "delayed", "repeat");
        assertThat(repeating.isDone()).isFalse();
        assertThat(delayed.isDone()).isTrue();
    }

    @Test
    void followsMonotonicTimeAcrossTheClocksSignedRollover() {
        clock.set(Long.MAX_VALUE - 2);
        Scheduler wrapping = new Scheduler(clock::get, true);
        List<String> calls = new ArrayList<>();
        wrapping.runLaterOnTick(owner, FIVE_NANOS, () -> calls.add("later"));
        clock.addAndGet(3);
        wrapping.runNextTick(owner, () -> calls.add("next tick"));
        wrapping.runTick();
        assertThat(calls).containsExactly("next tick");

        clock.addAndGet(2);
        wrapping.runTick();
        assertThat(calls).containsExactly("next tick", "later");
    }

    @Test
    void cancelsWaitingWorkAndWorkAlreadyInTheCurrentPass() {
        AtomicInteger calls = new AtomicInteger();
        ScheduledTask delayed = scheduler.runLaterOnTick(owner, FIVE_NANOS, calls::incrementAndGet);
        assertThat(delayed.cancel()).isTrue();
        assertThat(delayed.cancel()).isFalse();

        AtomicReference<ScheduledTask> ready = new AtomicReference<>();
        AtomicBoolean cancelledInPass = new AtomicBoolean();
        scheduler.runNextTick(owner, () -> cancelledInPass.set(ready.get().cancel()));
        ready.set(scheduler.runNextTick(owner, calls::incrementAndGet));

        clock.set(10);
        scheduler.runTick();
        assertThat(calls).hasValue(0);
        assertThat(cancelledInPass).isTrue();
        assertThat(ready.get().isDone()).isTrue();
        assertThat(ready.get().isCancelled()).isTrue();
        assertThat(delayed.isCancelled()).isTrue();
    }

    @Test
    void cancelAllUsesOwnerIdentityAcrossBothQueuesAndAllowsNewWork() {
        String firstOwner = new String("equal value");
        String secondOwner = new String(firstOwner);
        List<String> calls = new ArrayList<>();
        ScheduledTask tick = scheduler.runNextTick(firstOwner, () -> calls.add("cancelled tick"));
        ScheduledTask frame = scheduler.runNextFrame(firstOwner, () -> calls.add("cancelled frame"));
        scheduler.runNextTick(secondOwner, () -> calls.add("other owner"));

        assertThat(firstOwner).isEqualTo(secondOwner).isNotSameAs(secondOwner);
        assertThat(scheduler.cancelAll(firstOwner)).isEqualTo(2);
        assertThat(scheduler.cancelAll(firstOwner)).isZero();
        scheduler.runNextTick(firstOwner, () -> calls.add("new task"));
        scheduler.runTick();
        scheduler.runRenderFrame();

        assertThat(tick.isCancelled()).isTrue();
        assertThat(frame.isCancelled()).isTrue();
        assertThat(calls).containsExactly("other owner", "new task");
    }

    @Test
    void letsAnotherThreadCancelAnExecutingTaskAndSubmitWorkForTheNextPass() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        AtomicBoolean interrupted = new AtomicBoolean();
        AtomicBoolean finished = new AtomicBoolean();
        ScheduledTask repeating = scheduler.runRepeatingOnTick(owner, Duration.ZERO, TEN_NANOS, () -> {
            runs.incrementAndGet();
            entered.countDown();
            try {
                finished.set(release.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException exception) {
                interrupted.set(true);
                Thread.currentThread().interrupt();
            }
        });

        AtomicInteger laterRuns = new AtomicInteger();
        try (ExecutorService gameThread = Executors.newSingleThreadExecutor();
             ExecutorService worker = Executors.newSingleThreadExecutor()) {
            Future<?> pass = gameThread.submit(scheduler::runTick);
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(worker.submit(() -> {
                    scheduler.runNextTick(owner, laterRuns::incrementAndGet);
                    return repeating.cancel();
                }).get(5, TimeUnit.SECONDS)).isTrue();
                assertThat(repeating.isDone()).isTrue();
                assertThat(repeating.isCancelled()).isTrue();
            } finally {
                release.countDown();
            }
            pass.get(5, TimeUnit.SECONDS);
            assertThat(finished).isTrue();
            assertThat(interrupted).isFalse();
            assertThat(laterRuns).hasValue(0);

            clock.set(100);
            gameThread.submit(scheduler::runTick).get(5, TimeUnit.SECONDS);
        }
        assertThat(runs).hasValue(1);
        assertThat(laterRuns).hasValue(1);
    }

    @Test
    void dispatchesWorkerSubmissionsOnTheirRespectiveLoopThreads() throws Exception {
        AtomicReference<Thread> tickThread = new AtomicReference<>();
        AtomicReference<Thread> frameThread = new AtomicReference<>();
        try (ExecutorService worker = Executors.newSingleThreadExecutor();
             ExecutorService game = Executors.newSingleThreadExecutor();
             ExecutorService render = Executors.newSingleThreadExecutor()) {
            Thread producer = worker.submit(() -> {
                scheduler.runNextTick(owner, () -> tickThread.set(Thread.currentThread()));
                scheduler.runNextFrame(owner, () -> frameThread.set(Thread.currentThread()));
                return Thread.currentThread();
            }).get(5, TimeUnit.SECONDS);
            assertThat(tickThread).hasValue(null);
            assertThat(frameThread).hasValue(null);

            Thread gameThread = game.submit(() -> {
                scheduler.runTick();
                return Thread.currentThread();
            }).get(5, TimeUnit.SECONDS);
            assertThat(tickThread).hasValue(gameThread);
            assertThat(frameThread).hasValue(null);

            Thread renderThread = render.submit(() -> {
                scheduler.runRenderFrame();
                return Thread.currentThread();
            }).get(5, TimeUnit.SECONDS);
            assertThat(frameThread).hasValue(renderThread);
            assertThat(List.of(producer, gameThread, renderThread)).doesNotHaveDuplicates();
        }
    }

    @Test
    void isolatesCallbackFailuresAndKeepsRepeatingWorkScheduled() {
        List<String> calls = new ArrayList<>();
        ScheduledTask repeating = scheduler.runRepeatingOnTick(owner, Duration.ZERO, TEN_NANOS, () -> {
            calls.add("repeat");
            throw new IllegalStateException("test failure");
        });
        scheduler.runNextTick(owner, () -> calls.add("next"));

        scheduler.runTick();
        assertThat(calls).containsExactly("repeat", "next");
        assertThat(repeating.isDone()).isFalse();

        clock.set(10);
        scheduler.runTick();
        assertThat(calls).containsExactly("repeat", "next", "repeat");
    }

    @Test
    void shutdownCancelsBothQueuesAndPreventsActiveWorkFromBeingRequeued() {
        AtomicInteger calls = new AtomicInteger();
        ScheduledTask running = scheduler.runRepeatingOnTick(owner, Duration.ZERO, TEN_NANOS, () -> {
            calls.incrementAndGet();
            scheduler.shutdown();
        });
        ScheduledTask nextTick = scheduler.runNextTick(owner, calls::incrementAndGet);
        ScheduledTask nextFrame = scheduler.runNextFrame(owner, calls::incrementAndGet);
        ScheduledTask future = scheduler.runLaterOnTick(owner, TEN_NANOS, calls::incrementAndGet);

        scheduler.runTick();
        scheduler.shutdown();
        clock.set(100);
        scheduler.runTick();
        scheduler.runRenderFrame();

        assertThat(calls).hasValue(1);
        assertThat(running.isCancelled()).isTrue();
        assertThat(nextTick.isCancelled()).isTrue();
        assertThat(nextFrame.isCancelled()).isTrue();
        assertThat(future.isCancelled()).isTrue();
        assertThat(scheduler.cancelAll(owner)).isZero();
        assertThatThrownBy(() -> scheduler.runNextTick(owner, calls::incrementAndGet))
                .isInstanceOf(RejectedExecutionException.class);
        assertThatThrownBy(() -> scheduler.runNextFrame(owner, calls::incrementAndGet))
                .isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void refusesRenderSubmissionsOnHeadlessRuntimeAndKeepsProcessingTicks() {
        Scheduler headless = new Scheduler(clock::get, false);
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> headless.runNextFrame(owner, calls::incrementAndGet))
                .isInstanceOf(RejectedExecutionException.class);
        assertThatThrownBy(() -> headless.runLaterOnRender(owner, FIVE_NANOS, calls::incrementAndGet))
                .isInstanceOf(RejectedExecutionException.class);
        assertThatThrownBy(() -> headless.runRepeatingOnRender(owner, FIVE_NANOS, TEN_NANOS, calls::incrementAndGet))
                .isInstanceOf(RejectedExecutionException.class);
        assertThat(headless.cancelAll(owner)).isZero();

        headless.runNextTick(owner, calls::incrementAndGet);
        headless.runTick();
        assertThat(calls).hasValue(1);
    }

    @Test
    void rejectsNegativeOverflowingAndZeroPeriodDurations() {
        Runnable task = () -> { };
        assertThatThrownBy(() -> scheduler.runLaterOnTick(owner, Duration.ofNanos(-1), task))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> scheduler.runLaterOnTick(owner, Duration.ofSeconds(Long.MAX_VALUE), task))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> scheduler.runRepeatingOnTick(owner, Duration.ZERO, Duration.ZERO, task))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(scheduler.cancelAll(owner)).isZero();
    }
}
