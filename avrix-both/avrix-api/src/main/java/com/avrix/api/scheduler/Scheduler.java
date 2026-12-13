package com.avrix.api.scheduler;

import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Schedules work from any thread for execution on the game or client render thread.
 * Each pass runs only tasks that were queued and due when it began.
 */
public final class Scheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(Scheduler.class);

    private static final int PERSISTENT_TICK_BUDGET = 64;
    private static final int PERSISTENT_OWNER_BUDGET = 16;
    private static final PersistentScheduler[] NO_PERSISTENT = new PersistentScheduler[0];

    private final Object lock = new Object();
    private final Map<Object, Set<Task>> tasksByOwner = new IdentityHashMap<>();
    private final Map<PluginData, PersistentScheduler> persistentByOwner = new IdentityHashMap<>();
    private final Lane tick = new Lane();
    private final Lane render = new Lane();
    private final LongSupplier clock;
    private final long timeOrigin;
    private final boolean renderAvailable;
    private final AtomicBoolean ticking = new AtomicBoolean();
    private volatile PersistentScheduler[] persistentSnapshot = NO_PERSISTENT;
    private int persistentCursor;
    private long nextSequence;
    private boolean stopped;

    Scheduler(LongSupplier clock, boolean renderAvailable) {
        this.clock = clock;
        this.timeOrigin = clock.getAsLong();
        this.renderAvailable = renderAvailable;
    }

    /**
     * Returns the scheduler owned by the Avrix API runtime.
     *
     * @return the shared scheduler for the current process
     */
    public static Scheduler get() {
        return SchedulerRuntime.instance();
    }

    /**
     * Returns the persistent scheduler owned by the plugin, creating it on first use.
     * Durable tasks submitted through the returned handle are dispatched once per game tick.
     *
     * <p>A handle whose store failed to open is replaced by a fresh handle for the same plugin. The failed
     * handle keeps its already failed {@link PersistentScheduler#readyAsync() readiness} future, so a caller
     * that still holds it cannot observe a recovered state. Handler bindings are not carried over to the new
     * handle: register every handler again on the instance returned by this call.</p>
     *
     * @param owner plugin that owns the durable tasks
     * @return the persistent scheduler for the plugin, reused for the same identity while its store is usable
     * @throws NullPointerException if the owner is null
     * @throws RejectedExecutionException if the scheduler has stopped
     */
    public PersistentScheduler persistent(PluginData owner) {
        Objects.requireNonNull(owner, "owner");
        PersistentScheduler failed = null;
        PersistentScheduler scheduler;
        synchronized (lock) {
            if (stopped) {
                throw new RejectedExecutionException("The Avrix scheduler has stopped");
            }
            scheduler = persistentByOwner.get(owner);
            if (scheduler == null || scheduler.isFailed()) {
                failed = scheduler;
                scheduler = new PersistentScheduler(owner, System::currentTimeMillis);
                persistentByOwner.put(owner, scheduler);
                refreshPersistentSnapshot();
            }
        }
        if (failed != null) {
            failed.close();
        }
        return scheduler;
    }

    /**
     * Runs an action on the next game tick, including on an empty or paused dedicated server.
     *
     * @param owner identity token used to cancel this group of tasks
     * @param action work to run on the game thread
     * @return handle for the queued task
     * @throws NullPointerException if either argument is null
     * @throws RejectedExecutionException if the scheduler has stopped
     */
    public ScheduledTask runNextTick(Object owner, Runnable action) {
        return runLaterOnTick(owner, Duration.ZERO, action);
    }

    /**
     * Runs an action on the next client render frame before the back buffer is swapped.
     *
     * @param owner identity token used to cancel this group of tasks
     * @param action work to run on the render thread
     * @return handle for the queued task
     * @throws NullPointerException if either argument is null
     * @throws RejectedExecutionException if the scheduler has stopped or the runtime has no rendering
     */
    public ScheduledTask runNextFrame(Object owner, Runnable action) {
        return runLaterOnRender(owner, Duration.ZERO, action);
    }

    /**
     * Runs an action on the first game tick that starts at or after the delay expires.
     *
     * @param owner identity token used to cancel this group of tasks
     * @param delay minimum time before execution, or zero for the next tick
     * @param action work to run on the game thread
     * @return handle for the queued task
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if the delay is negative or does not fit in a signed nanosecond count
     * @throws RejectedExecutionException if the scheduler has stopped
     */
    public ScheduledTask runLaterOnTick(Object owner, Duration delay, Runnable action) {
        return schedule(tick, owner, delay, 0, action);
    }

    /**
     * Runs an action on the first client render frame that starts at or after the delay expires.
     *
     * @param owner identity token used to cancel this group of tasks
     * @param delay minimum time before execution, or zero for the next frame
     * @param action work to run on the render thread
     * @return handle for the queued task
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if the delay is negative or does not fit in a signed nanosecond count
     * @throws RejectedExecutionException if the scheduler has stopped or the runtime has no rendering
     */
    public ScheduledTask runLaterOnRender(Object owner, Duration delay, Runnable action) {
        return schedule(render, owner, delay, 0, action);
    }

    /**
     * Runs an action repeatedly on game ticks, measuring each interval from the preceding completion.
     *
     * @param owner identity token used to cancel this group of tasks
     * @param initialDelay minimum time before the first run, or zero for the next tick
     * @param interval positive minimum time between completion and the next run
     * @param action work to run on the game thread
     * @return handle for all runs of the task
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if a duration is negative or too large in nanoseconds, or the interval is zero
     * @throws RejectedExecutionException if the scheduler has stopped
     */
    public ScheduledTask runRepeatingOnTick(Object owner, Duration initialDelay, Duration interval, Runnable action) {
        return schedule(tick, owner, initialDelay, positiveNanos(interval), action);
    }

    /**
     * Runs an action repeatedly on client render frames, measuring each interval from the preceding completion.
     *
     * @param owner identity token used to cancel this group of tasks
     * @param initialDelay minimum time before the first run, or zero for the next frame
     * @param interval positive minimum time between completion and the next run
     * @param action work to run on the render thread
     * @return handle for all runs of the task
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if a duration is negative or too large in nanoseconds, or the interval is zero
     * @throws RejectedExecutionException if the scheduler has stopped or the runtime has no rendering
     */
    public ScheduledTask runRepeatingOnRender(Object owner, Duration initialDelay, Duration interval, Runnable action) {
        return schedule(render, owner, initialDelay, positiveNanos(interval), action);
    }

    /**
     * Cancels all existing tasks on both threads whose owner is the given object by identity.
     * Actions already claimed for execution may finish, and new submissions with this owner are allowed.
     *
     * @param owner the same identity token that was used when the tasks were submitted
     * @return the number of tasks cancelled
     * @throws NullPointerException if the owner is null
     */
    public int cancelAll(Object owner) {
        Objects.requireNonNull(owner, "owner");
        synchronized (lock) {
            Set<Task> owned = tasksByOwner.remove(owner);
            if (owned == null) {
                return 0;
            }
            for (Task task : owned) {
                cancel(task);
            }
            return owned.size();
        }
    }

    void runTick() {
        if (!ticking.compareAndSet(false, true)) {
            return;
        }
        try {
            drain(tick);
            dispatchPersistent();
        } finally {
            ticking.set(false);
        }
    }

    void runRenderFrame() {
        drain(render);
    }

    /**
     * Detaches and closes the persistent scheduler of one plugin without stopping this scheduler.
     * The task queue stops immediately even when its database was never opened.
     *
     * @param owner plugin whose persistent scheduler is closed
     */
    void closePersistent(PluginData owner) {
        Objects.requireNonNull(owner, "owner");
        PersistentScheduler scheduler;
        synchronized (lock) {
            scheduler = persistentByOwner.remove(owner);
            if (scheduler == null) {
                return;
            }
            refreshPersistentSnapshot();
        }
        scheduler.close();
    }

    /**
     * Detaches and closes every persistent scheduler without permanently stopping this scheduler.
     * Later calls to {@link #persistent(PluginData)} create fresh handles.
     */
    void closeAllPersistent() {
        List<PersistentScheduler> closing;
        synchronized (lock) {
            if (persistentByOwner.isEmpty()) {
                return;
            }
            closing = new ArrayList<>(persistentByOwner.values());
            persistentByOwner.clear();
            refreshPersistentSnapshot();
        }
        for (PersistentScheduler scheduler : closing) {
            scheduler.close();
        }
    }

    void shutdown() {
        List<PersistentScheduler> closing;
        synchronized (lock) {
            stopped = true;
            for (Set<Task> owned : tasksByOwner.values()) {
                for (Task task : owned) {
                    task.retire(true);
                }
            }
            tasksByOwner.clear();
            tick.clear();
            render.clear();
            closing = persistentByOwner.isEmpty()
                    ? List.of()
                    : new ArrayList<>(persistentByOwner.values());
            persistentByOwner.clear();
            refreshPersistentSnapshot();
        }
        for (PersistentScheduler scheduler : closing) {
            scheduler.close();
        }
    }

    private void refreshPersistentSnapshot() {
        persistentSnapshot = persistentByOwner.isEmpty()
                ? NO_PERSISTENT
                : persistentByOwner.values().toArray(NO_PERSISTENT);
    }

    private void dispatchPersistent() {
        PersistentScheduler[] schedulers = persistentSnapshot;
        int ownerCount = schedulers.length;
        if (ownerCount == 0) {
            return;
        }
        int start = Math.floorMod(persistentCursor, ownerCount);
        int budget = PERSISTENT_TICK_BUDGET;
        for (int offset = 0; offset < ownerCount && budget > 0; offset++) {
            PersistentScheduler scheduler = schedulers[(start + offset) % ownerCount];
            int limit = Math.min(PERSISTENT_OWNER_BUDGET, budget);
            int processed;
            try {
                processed = scheduler.tick(limit);
            } catch (VirtualMachineError fatal) {
                throw fatal;
            } catch (Throwable failure) {
                LOGGER.error("Persistent scheduler dispatch failed", failure);
                continue;
            }
            budget -= Math.min(Math.max(processed, 0), limit);
        }
        persistentCursor = (start + 1) % ownerCount;
    }

    private ScheduledTask schedule(Lane lane, Object owner, Duration delay, long interval, Runnable action) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(action, "action");
        long delayNanos = nonNegativeNanos(delay);
        synchronized (lock) {
            if (stopped) {
                throw new RejectedExecutionException("The Avrix scheduler has stopped");
            }
            if (lane == render && !renderAvailable) {
                throw new RejectedExecutionException("The Avrix render scheduler is only available on the client");
            }
            Task task = new Task(lane, owner, interval, action);
            tasksByOwner.computeIfAbsent(owner, key -> new HashSet<>()).add(task);
            enqueue(task, delayNanos);
            return task;
        }
    }

    private void enqueue(Task task, long delay) {
        task.deadline = elapsedNanos() + delay;
        task.sequence = nextSequence++;
        task.lane.waiting.add(task);
    }

    private long elapsedNanos() {
        // Use elapsed time with unsigned deadlines so the clock's signed rollover does not change ordering.
        return clock.getAsLong() - timeOrigin;
    }

    private void drain(Lane lane) {
        synchronized (lock) {
            if (stopped || lane.draining || (lane.waiting.isEmpty() && lane.ready.isEmpty())) {
                return;
            }
            long now = elapsedNanos();
            while (!lane.waiting.isEmpty() && Long.compareUnsigned(lane.waiting.first().deadline, now) <= 0) {
                lane.ready.add(lane.waiting.pollFirst());
            }
            if (lane.ready.isEmpty()) {
                return;
            }
            lane.draining = true;
        }
        try {
            while (true) {
                Task task;
                Runnable action;
                synchronized (lock) {
                    if (lane.ready.isEmpty()) {
                        return;
                    }
                    task = lane.ready.removeFirst();
                    action = task.action;
                }
                execute(task, action);
            }
        } finally {
            synchronized (lock) {
                lane.draining = false;
            }
        }
    }

    private void execute(Task task, Runnable action) {
        try {
            action.run();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable failure) {
            LOGGER.error("Scheduled {} callback failed", task.lane == tick ? "game tick" : "render frame", failure);
        } finally {
            synchronized (lock) {
                if (task.action != null) {
                    if (task.interval > 0) {
                        enqueue(task, task.interval);
                    } else {
                        retire(task, false);
                    }
                }
            }
        }
    }

    private void cancel(Task task) {
        task.lane.waiting.remove(task);
        task.lane.ready.remove(task);
        retire(task, true);
    }

    private void retire(Task task, boolean cancelled) {
        Set<Task> owned = tasksByOwner.get(task.owner);
        if (owned != null && owned.remove(task) && owned.isEmpty()) {
            tasksByOwner.remove(task.owner);
        }
        task.retire(cancelled);
    }

    private static long nonNegativeNanos(Duration duration) {
        Objects.requireNonNull(duration, "duration");
        if (duration.isNegative()) {
            throw new IllegalArgumentException("The duration must not be negative");
        }
        try {
            return duration.toNanos();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("The duration must fit in a signed nanosecond count", exception);
        }
    }

    private static long positiveNanos(Duration interval) {
        long nanos = nonNegativeNanos(interval);
        if (nanos == 0) {
            throw new IllegalArgumentException("The interval must be positive");
        }
        return nanos;
    }

    private static final class Lane {

        private final NavigableSet<Task> waiting = new TreeSet<>((first, second) -> {
            int order = Long.compareUnsigned(first.deadline, second.deadline);
            return order == 0 ? Long.compareUnsigned(first.sequence, second.sequence) : order;
        });
        private final LinkedHashSet<Task> ready = new LinkedHashSet<>();
        private boolean draining;

        private void clear() {
            waiting.clear();
            ready.clear();
        }
    }

    private final class Task implements ScheduledTask {

        private final Lane lane;
        private final long interval;
        private Object owner;
        private Runnable action;
        private long deadline;
        private long sequence;
        private boolean cancelled;

        private Task(Lane lane, Object owner, long interval, Runnable action) {
            this.lane = lane;
            this.owner = owner;
            this.interval = interval;
            this.action = action;
        }

        private void retire(boolean cancelled) {
            this.cancelled = cancelled;
            owner = null;
            action = null;
        }

        /**
         * Cancels this task without interrupting an action already claimed for execution.
         *
         * @return whether the task changed to the cancelled state
         */
        @Override
        public boolean cancel() {
            synchronized (lock) {
                if (action == null) {
                    return false;
                }
                Scheduler.this.cancel(this);
                return true;
            }
        }

        /**
         * Reports whether this task was cancelled.
         *
         * @return whether the task is in the cancelled state
         */
        @Override
        public boolean isCancelled() {
            synchronized (lock) {
                return cancelled;
            }
        }

        /**
         * Reports whether this task finished or was cancelled.
         *
         * @return whether the task has reached a terminal state
         */
        @Override
        public boolean isDone() {
            synchronized (lock) {
                return action == null;
            }
        }
    }
}
