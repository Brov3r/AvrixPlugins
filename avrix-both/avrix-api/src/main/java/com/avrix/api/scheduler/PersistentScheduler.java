package com.avrix.api.scheduler;

import com.avrix.api.database.DatabaseError;
import com.avrix.api.database.DatabaseException;
import com.avrix.api.database.DatabaseRuntime;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Runs persistent tasks for one plugin on game ticks and keeps them in the plugin's shared storage database.
 *
 * <p>The instance opens the database on a virtual thread, so game ticks never wait for storage. The owner of the
 * shared runtime calls {@link #tick(int)} once per game tick; handlers run one at a time on that thread, and all
 * database work is asynchronous. Delivery is at least once: a task stays stored until its completion is
 * acknowledged, and a handler that fails is retried after a short delay. The shared database handle is never
 * closed here; the plugin lifecycle owns it.</p>
 *
 * <p>Public futures complete exceptionally with {@link DatabaseException} when the store rejects an operation. A
 * {@link DatabaseError#QUEUE_FULL} rejection is reported immediately and is not retried by the scheduler; retry
 * after the queue drains. Only internal task lookups and acknowledgements are retried on following ticks.</p>
 */
public final class PersistentScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(PersistentScheduler.class);

    private static final int NEAREST_LIMIT = 64;
    private static final int MAX_BATCH = 4096;
    private static final long RETRY_DELAY_MILLIS = 5_000L;
    private static final long LOAD_RETRY_DELAY_MILLIS = 1_000L;
    private static final long PENDING_RETRY_DELAY_MILLIS = 50L;
    private static final long ACK_RETRY_DELAY_MILLIS = 250L;

    private final Object lock = new Object();
    private final LongSupplier clock;
    private final long startedAtMillis;
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final AtomicBoolean ticking = new AtomicBoolean();
    private final AtomicBoolean closedFlag = new AtomicBoolean();
    private final Map<String, Consumer<PersistentTask>> handlers = new HashMap<>();
    private final ArrayDeque<PersistentTaskStore.Stored> readyQueue = new ArrayDeque<>();
    private final ArrayDeque<PersistentTaskStore.Completion> pendingCompletions = new ArrayDeque<>();
    private final Map<String, Integer> pendingMutations = new HashMap<>();
    private final Map<String, Long> committedMutations = new HashMap<>();

    private PersistentTaskStore store;
    private long revision;
    private long handlerRevision;
    private long loadGuard = Long.MAX_VALUE;
    private boolean loadInFlight;
    private boolean ackInFlight;
    private boolean dirty;
    private int loadCursor;
    private Long nextDeadlineMillis;
    private long completionDeadlineMillis = Long.MAX_VALUE;
    private long loadNotBeforeMillis = Long.MIN_VALUE;
    private long ackNotBeforeMillis = Long.MIN_VALUE;

    /**
     * Creates a scheduler for one plugin and starts opening its persistent task store off the game thread.
     *
     * @param owner plugin that owns the tasks and the shared storage database
     * @param clock source of wall-clock time in epoch milliseconds
     * @throws NullPointerException if {@code owner} or {@code clock} is null
     */
    PersistentScheduler(PluginData owner, LongSupplier clock) {
        Objects.requireNonNull(owner, "owner");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.startedAtMillis = clock.getAsLong();
        Thread.ofVirtual()
                .name("avrix-persistent-scheduler-open")
                .start(() -> open(owner));
    }

    /**
     * Returns a future that completes when the persistent task store is ready for use.
     *
     * <p>The returned future is a defensive copy: a caller cannot complete or cancel the internal readiness
     * state. The future completes exceptionally when the store cannot be opened or the scheduler is closed
     * before opening finishes.</p>
     *
     * @return a future completed when the store can accept requests
     */
    public CompletableFuture<Void> readyAsync() {
        return ready.copy();
    }

    /**
     * Reports whether this scheduler can never become usable because opening its store failed.
     *
     * <p>The readiness future of such a scheduler stays failed; a caller that needs a working handle must ask
     * {@link Scheduler#persistent(PluginData)} for another instance and register its handlers again.</p>
     *
     * @return whether the readiness future completed exceptionally
     */
    boolean isFailed() {
        return ready.isCompletedExceptionally();
    }

    /**
     * Binds a handler identifier to the callback that executes due tasks for that identifier.
     *
     * <p>Registering a handler invalidates cached lookups so tasks that were previously filtered out become
     * visible on a following poll. A handler identifier can be bound only once at a time.</p>
     *
     * @param handlerId identifier stored with each task
     * @param handler   callback that receives the due task
     * @throws NullPointerException     if {@code handlerId} or {@code handler} is null
     * @throws IllegalArgumentException if {@code handlerId} is blank or is already registered
     * @throws IllegalStateException    if the scheduler is closed
     */
    public void register(String handlerId, Consumer<PersistentTask> handler) {
        Objects.requireNonNull(handlerId, "handlerId");
        Objects.requireNonNull(handler, "handler");
        if (handlerId.isBlank()) {
            throw new IllegalArgumentException("handlerId must not be blank");
        }
        long now = clock.getAsLong();
        synchronized (lock) {
            if (closedFlag.get()) {
                throw new IllegalStateException("PersistentScheduler is closed");
            }
            if (handlers.containsKey(handlerId)) {
                throw new IllegalArgumentException("Handler is already registered: " + handlerId);
            }
            handlers.put(handlerId, handler);
            handlerRevision++;
            readyQueue.removeIf(stored -> stored.task().handlerId().equals(handlerId));
            dropFutureLocked(now);
            dirty = true;
            recomputeDeadlineLocked();
            pruneLocked();
        }
    }

    /**
     * Removes the binding for a handler identifier.
     *
     * <p>Stored tasks are kept and become visible again when the identifier is registered once more. Cached
     * work for this identifier is discarded before this method returns.</p>
     *
     * @param handlerId identifier to unbind
     * @return {@code true} if a binding was removed, or {@code false} if it was absent or the scheduler is closed
     * @throws NullPointerException if {@code handlerId} is null
     */
    public boolean unregister(String handlerId) {
        Objects.requireNonNull(handlerId, "handlerId");
        long now = clock.getAsLong();
        synchronized (lock) {
            if (closedFlag.get()) {
                return false;
            }
            Consumer<PersistentTask> removed = handlers.remove(handlerId);
            if (removed == null) {
                return false;
            }
            handlerRevision++;
            readyQueue.removeIf(stored -> stored.task().handlerId().equals(handlerId));
            dropFutureLocked(now);
            dirty = true;
            recomputeDeadlineLocked();
            pruneLocked();
            return true;
        }
    }

    /**
     * Stores a task if its identifier is not already pending.
     *
     * <p>This method returns immediately; the returned future completes on a database worker after the insert is
     * acknowledged. A real insertion marks cached lookups dirty and drops only future cached rows, preserving due
     * work; a duplicate identifier never replaces or invalidates the existing task. A rejected insert, including a
     * full queue, fails the future and is not retried here.</p>
     *
     * @param task task to store
     * @return a future completed with {@code true} when the task was inserted, or {@code false} when a task with
     *         the same identifier already exists
     * @throws NullPointerException if {@code task} is null
     */
    public CompletableFuture<Boolean> scheduleAsync(PersistentTask task) {
        Objects.requireNonNull(task, "task");
        return insert(store -> store.schedule(task), value -> Boolean.TRUE.equals(value))
                .thenApply(value -> Boolean.TRUE.equals(value));
    }

    /**
     * Removes a pending task.
     *
     * <p>Cached work for the identifier is invalidated before the returned future completes. A run already
     * claimed by the tick thread may still finish. A rejected removal, including a full queue, fails the future
     * and is not retried here.</p>
     *
     * @param id identifier of the task to remove
     * @return a future completed with {@code true} when a task was removed
     * @throws NullPointerException if {@code id} is null
     */
    public CompletableFuture<Boolean> cancelAsync(String id) {
        Objects.requireNonNull(id, "id");
        return mutate(Set.of(id), store -> store.cancel(id),
                value -> Boolean.TRUE.equals(value))
                .thenApply(value -> Boolean.TRUE.equals(value));
    }

    /**
     * Moves a pending task to a new due instant.
     *
     * <p>Cached work for the identifier is invalidated before the returned future completes. The new instant is
     * truncated to whole milliseconds by the store. A rejected move, including a full queue, fails the future and
     * is not retried here.</p>
     *
     * @param id  identifier of the task to move
     * @param due new due instant
     * @return a future completed with {@code true} when the new due instant was applied
     * @throws NullPointerException if {@code id} or {@code due} is null
     */
    public CompletableFuture<Boolean> rescheduleAsync(String id, Instant due) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(due, "due");
        long dueMillis;
        try {
            dueMillis = due.toEpochMilli();
        } catch (ArithmeticException exception) {
            return CompletableFuture.<Boolean>failedFuture(exception);
        }
        return mutate(Set.of(id), store -> store.reschedule(id, dueMillis),
                value -> Boolean.TRUE.equals(value))
                .thenApply(value -> Boolean.TRUE.equals(value));
    }

    /**
     * Reads a stored task by identifier.
     *
     * <p>A rejected read, including a full queue, fails the future and is not retried here.</p>
     *
     * @param id identifier of the task to read
     * @return a future completed with the stored task, or with an empty optional when it is absent
     * @throws NullPointerException if {@code id} is null
     */
    public CompletableFuture<Optional<PersistentTask>> findAsync(String id) {
        Objects.requireNonNull(id, "id");
        return storeAsync(store -> store.find(id))
                .thenApply(found -> found == null ? Optional.<PersistentTask>empty() : found);
    }

    /**
     * Stores a batch of tasks in one operation.
     *
     * <p>The collection is copied before the asynchronous insert starts, so later caller changes do not affect
     * the batch. The snapshot is limited to {@value #MAX_BATCH} tasks. Existing identifiers are never replaced;
     * only a batch that inserts at least one row marks cached lookups dirty and drops future cached rows, while
     * due work is preserved. A rejected batch, including a full queue, fails the future and is not retried here.</p>
     *
     * @param tasks tasks to insert
     * @return a future completed with the number of inserted tasks
     * @throws NullPointerException     if {@code tasks} is null or contains a null element
     * @throws IllegalArgumentException if the snapshot contains more than {@value #MAX_BATCH} tasks
     */
    public CompletableFuture<Integer> scheduleAllAsync(Collection<PersistentTask> tasks) {
        Objects.requireNonNull(tasks, "tasks");
        if (tasks.size() > MAX_BATCH) {
            throw new IllegalArgumentException("A persistent task batch cannot exceed " + MAX_BATCH + " tasks");
        }
        List<PersistentTask> snapshot = List.copyOf(tasks);
        if (snapshot.size() > MAX_BATCH) {
            throw new IllegalArgumentException("A persistent task batch cannot exceed " + MAX_BATCH + " tasks");
        }
        return insert(store -> store.scheduleAll(snapshot), count -> count != null && count > 0)
                .thenApply(count -> count == null ? 0 : count);
    }

    /**
     * Processes due tasks from the stored work queue on the calling game thread.
     *
     * <p>The method never waits for the database and never performs blocking storage work. At most {@code budget}
     * tasks are claimed from the current snapshot; skipping a task under its missed-run policy still counts as
     * processing. Handler failures are logged and retried later without stopping the remaining tasks. Results are
     * acknowledged in one asynchronous batch after the handlers return.</p>
     *
     * @param budget maximum number of tasks to claim during this tick
     * @return the number of claimed tasks, including tasks skipped by their missed-run policy
     */
    int tick(int budget) {
        if (budget <= 0 || !ticking.compareAndSet(false, true)) {
            return 0;
        }
        try {
            return tickOnce(budget);
        } finally {
            ticking.set(false);
        }
    }

    /**
     * Stops dispatching tasks and releases the handler bindings without waiting for storage.
     *
     * <p>The shared database handle is not closed; the plugin lifecycle owns it. A task already claimed by the
     * tick thread may finish, and an acknowledgement already submitted may still be applied, but no new work is
     * claimed after this call.</p>
     */
    void close() {
        if (!closedFlag.compareAndSet(false, true)) {
            return;
        }
        CompletableFuture<Void> readiness;
        synchronized (lock) {
            store = null;
            handlers.clear();
            readyQueue.clear();
            pendingCompletions.clear();
            pendingMutations.clear();
            committedMutations.clear();
            loadInFlight = false;
            ackInFlight = false;
            loadGuard = Long.MAX_VALUE;
            dirty = false;
            nextDeadlineMillis = null;
            completionDeadlineMillis = Long.MAX_VALUE;
            readiness = ready;
        }
        if (!readiness.isDone()) {
            readiness.completeExceptionally(new IllegalStateException("PersistentScheduler is closed"));
        }
    }

    private void open(PluginData owner) {
        if (closedFlag.get()) {
            abortOpen();
            return;
        }
        SqliteDatabase database;
        try {
            database = DatabaseRuntime.openStorage(owner, closedFlag);
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable failure) {
            if (isClosed(unwrap(failure))) {
                abortOpen();
                return;
            }
            LOGGER.error("Failed to open the persistent task store", failure);
            ready.completeExceptionally(failure);
            return;
        }
        if (closedFlag.get()) {
            abortOpen();
            return;
        }
        PersistentTaskStore opened;
        try {
            opened = new PersistentTaskStore(database);
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable failure) {
            if (isClosed(unwrap(failure))) {
                abortOpen();
                return;
            }
            LOGGER.error("Failed to migrate the persistent task store", failure);
            ready.completeExceptionally(failure);
            return;
        }
        boolean discard;
        synchronized (lock) {
            discard = closedFlag.get();
            if (!discard) {
                store = opened;
                dirty = true;
            }
        }
        if (discard) {
            abortOpen();
        } else {
            ready.complete(null);
        }
    }

    private void abortOpen() {
        ready.completeExceptionally(new IllegalStateException("PersistentScheduler is closed"));
    }

    private int tickOnce(int budget) {
        long now = clock.getAsLong();
        ClaimBatch batch;
        synchronized (lock) {
            if (closedFlag.get() || store == null) {
                return 0;
            }
            PersistentTaskStore.Stored first = readyQueue.peekFirst();
            if (first == null || first.availableMillis() > now) {
                sendAckLocked(now);
                maybeStartLoadLocked(now);
                return 0;
            }
            batch = claimLocked(budget, now);
        }
        List<Claim> claims = batch.claims();
        List<ClaimOutcome> outcomes = new ArrayList<>(claims.size());
        int dropped = 0;
        for (int index = 0; index < claims.size(); index++) {
            Claim claim = claims.get(index);
            String handlerId = claim.stored().task().handlerId();
            boolean stopped;
            boolean launch;
            synchronized (lock) {
                stopped = closedFlag.get();
                launch = !stopped && handlers.get(handlerId) == claim.handler();
            }
            if (!launch) {
                if (stopped) {
                    dropped += claims.size() - index;
                    break;
                }
                dropped++;
                continue;
            }
            Throwable failure = null;
            try {
                claim.handler().accept(claim.stored().task());
            } catch (VirtualMachineError fatal) {
                throw fatal;
            } catch (Throwable thrown) {
                failure = thrown;
                LOGGER.error("Persistent task {} failed in handler {}", claim.stored().task().id(),
                        handlerId, thrown);
            }
            outcomes.add(new ClaimOutcome(claim, failure));
        }
        long completedAt = clock.getAsLong();
        synchronized (lock) {
            int processed = Math.max(0, batch.processed() - dropped);
            if (closedFlag.get()) {
                return processed;
            }
            finishTickLocked(batch, outcomes, completedAt);
            return processed;
        }
    }

    private ClaimBatch claimLocked(int budget, long now) {
        List<Claim> claims = new ArrayList<>();
        List<PersistentTaskStore.Completion> skipped = new ArrayList<>();
        Iterator<PersistentTaskStore.Stored> iterator = readyQueue.iterator();
        int processed = 0;
        while (processed < budget && iterator.hasNext()) {
            PersistentTaskStore.Stored stored = iterator.next();
            if (stored.availableMillis() > now) {
                break;
            }
            iterator.remove();
            processed++;
            PersistentTask task = stored.task();
            Consumer<PersistentTask> handler = handlers.get(task.handlerId());
            if (handler == null) {
                dirty = true;
                continue;
            }
            boolean skip;
            try {
                skip = TaskTiming.skip(task, startedAtMillis);
            } catch (RuntimeException failure) {
                LOGGER.error("Failed to evaluate the missed-run policy of persistent task {}", task.id(), failure);
                skipped.add(new PersistentTaskStore.Completion(stored,
                        retryDeadline(now, RETRY_DELAY_MILLIS), true));
                continue;
            }
            if (skip) {
                skipped.add(nextCompletionLocked(stored, now));
                continue;
            }
            claims.add(new Claim(stored, handler));
        }
        recomputeDeadlineLocked();
        return new ClaimBatch(claims, skipped, processed);
    }

    private void finishTickLocked(ClaimBatch batch, List<ClaimOutcome> outcomes, long now) {
        List<PersistentTaskStore.Completion> completions = new ArrayList<>(batch.skipped().size()
                + outcomes.size());
        completions.addAll(batch.skipped());
        Long earliest = null;
        for (PersistentTaskStore.Completion completion : batch.skipped()) {
            earliest = earlier(earliest, completion.nextMillis());
        }
        for (ClaimOutcome outcome : outcomes) {
            Claim claim = outcome.claim();
            PersistentTaskStore.Completion completion;
            if (outcome.failure() != null) {
                completion = new PersistentTaskStore.Completion(claim.stored(),
                        retryDeadline(now, RETRY_DELAY_MILLIS), true);
            } else {
                try {
                    completion = new PersistentTaskStore.Completion(claim.stored(),
                            TaskTiming.next(claim.stored().task(), now), false);
                } catch (RuntimeException failure) {
                    LOGGER.error("Failed to compute the next run of persistent task {}",
                            claim.stored().task().id(), failure);
                    completion = new PersistentTaskStore.Completion(claim.stored(),
                            retryDeadline(now, RETRY_DELAY_MILLIS), true);
                }
            }
            completions.add(completion);
            earliest = earlier(earliest, completion.nextMillis());
        }
        if (earliest != null) {
            completionDeadlineMillis = Math.min(completionDeadlineMillis, earliest);
        }
        if (!batch.skipped().isEmpty() || !outcomes.isEmpty()) {
            dirty = true;
        }
        if (!completions.isEmpty()) {
            pendingCompletions.addAll(completions);
        }
        sendAckLocked(now);
        maybeStartLoadLocked(now);
    }

    private void sendAckLocked(long now) {
        if (closedFlag.get() || store == null || ackInFlight || pendingCompletions.isEmpty()
                || now < ackNotBeforeMillis) {
            return;
        }
        List<PersistentTaskStore.Completion> batch = List.copyOf(pendingCompletions);
        PersistentTaskStore target = store;
        pendingCompletions.clear();
        ackInFlight = true;
        CompletableFuture<Void> future;
        try {
            future = target.complete(batch);
        } catch (RuntimeException failure) {
            ackInFlight = false;
            restoreCompletionsLocked(batch);
            ackNotBeforeMillis = retryDeadline(now, ACK_RETRY_DELAY_MILLIS);
            LOGGER.warn("Failed to submit persistent task acknowledgements", failure);
            return;
        }
        future.whenComplete((ignored, failure) -> finishAck(batch, failure));
    }

    private void finishAck(List<PersistentTaskStore.Completion> batch, Throwable failure) {
        long now = clock.getAsLong();
        synchronized (lock) {
            ackInFlight = false;
            if (closedFlag.get()) {
                pruneLocked();
                return;
            }
            if (failure == null) {
                dirty = true;
                ackNotBeforeMillis = Long.MIN_VALUE;
            } else {
                Throwable cause = unwrap(failure);
                if (isClosed(cause)) {
                    LOGGER.error("Persistent task store is closed; dropping {} acknowledgement(s)",
                            batch.size(), cause);
                } else if (isQueueFull(cause)) {
                    restoreCompletionsLocked(batch);
                    ackNotBeforeMillis = retryDeadline(now, ACK_RETRY_DELAY_MILLIS);
                } else {
                    LOGGER.warn("Failed to acknowledge {} persistent task completion(s); will retry",
                            batch.size(), cause);
                    restoreCompletionsLocked(batch);
                    ackNotBeforeMillis = retryDeadline(now, ACK_RETRY_DELAY_MILLIS);
                }
            }
            pruneLocked();
        }
    }

    private static int advanceCursor(int cursor, int handlerCount) {
        // Rotate by one handler when all handlers fit in a page; otherwise skip the page just queried.
        int step = handlerCount > NEAREST_LIMIT ? NEAREST_LIMIT : 1;
        return Math.floorMod((long) cursor + step, handlerCount);
    }

    private void maybeStartLoadLocked(long now) {
        if (closedFlag.get() || store == null || loadInFlight || ackInFlight
                || !pendingCompletions.isEmpty()) {
            return;
        }
        long wake = completionDeadlineMillis;
        if (nextDeadlineMillis != null && nextDeadlineMillis < wake) {
            wake = nextDeadlineMillis;
        }
        if (wake <= now && !readyQueue.isEmpty()) {
            dropFutureLocked(now);
            recomputeDeadlineLocked();
        }
        if (!readyQueue.isEmpty()) {
            return;
        }
        boolean due = nextDeadlineMillis != null && nextDeadlineMillis <= now;
        if ((!dirty && !due) || now < loadNotBeforeMillis) {
            return;
        }
        if (handlers.isEmpty()) {
            dirty = false;
            nextDeadlineMillis = null;
            return;
        }
        List<String> handlerIds = List.copyOf(handlers.keySet());
        PersistentTaskStore target = store;
        long guard = revision;
        long handlerGuard = handlerRevision;
        int cursor = loadCursor;
        loadCursor = advanceCursor(loadCursor, handlerIds.size());
        loadInFlight = true;
        loadGuard = guard;
        CompletableFuture<List<PersistentTaskStore.Stored>> future;
        try {
            future = target.nearest(handlerIds, NEAREST_LIMIT, now, cursor);
        } catch (RuntimeException failure) {
            loadInFlight = false;
            loadGuard = Long.MAX_VALUE;
            dirty = true;
            loadNotBeforeMillis = retryDeadline(now, LOAD_RETRY_DELAY_MILLIS);
            LOGGER.warn("Failed to submit a persistent task lookup", failure);
            return;
        }
        future.whenComplete((page, failure) -> finishLoad(guard, handlerGuard, page, failure));
    }

    private void finishLoad(long guard, long handlerGuard, List<PersistentTaskStore.Stored> page,
                            Throwable failure) {
        long now = clock.getAsLong();
        synchronized (lock) {
            loadInFlight = false;
            loadGuard = Long.MAX_VALUE;
            completionDeadlineMillis = Long.MAX_VALUE;
            if (closedFlag.get()) {
                pruneLocked();
                return;
            }
            if (failure != null) {
                Throwable cause = unwrap(failure);
                if (isClosed(cause)) {
                    LOGGER.error("Persistent task store is closed; task lookup will retry", cause);
                } else if (!isQueueFull(cause)) {
                    LOGGER.warn("Failed to load persistent tasks; will retry", cause);
                }
                dirty = true;
                loadNotBeforeMillis = retryDeadline(now, LOAD_RETRY_DELAY_MILLIS);
                pruneLocked();
                return;
            }
            List<PersistentTaskStore.Stored> entries = page == null ? List.of() : page;
            boolean mutated = revision > guard || handlerRevision != handlerGuard;
            boolean pendingSkipped = false;
            List<PersistentTaskStore.Stored> accepted = new ArrayList<>(entries.size());
            for (PersistentTaskStore.Stored stored : entries) {
                PersistentTask task = stored.task();
                if (!handlers.containsKey(task.handlerId())) {
                    continue;
                }
                if (pendingMutations.containsKey(task.id())) {
                    pendingSkipped = true;
                    continue;
                }
                Long committed = committedMutations.get(task.id());
                if (committed != null && committed > guard) {
                    continue;
                }
                if (mutated && stored.availableMillis() > now) {
                    continue;
                }
                accepted.add(stored);
            }
            boolean full = entries.size() >= NEAREST_LIMIT;
            boolean hasDue = false;
            for (PersistentTaskStore.Stored stored : accepted) {
                if (stored.availableMillis() <= now) {
                    hasDue = true;
                    break;
                }
            }
            if (full && hasDue) {
                accepted.removeIf(stored -> stored.availableMillis() > now);
                dirty = true;
            } else {
                dirty = mutated;
            }
            if (pendingSkipped) {
                dirty = true;
                loadNotBeforeMillis = retryDeadline(now, PENDING_RETRY_DELAY_MILLIS);
            }
            readyQueue.addAll(accepted);
            recomputeDeadlineLocked();
            pruneLocked();
        }
    }

    private <T> CompletableFuture<T> insert(Function<PersistentTaskStore, CompletableFuture<T>> operation,
                                            Predicate<T> inserted) {
        CompletableFuture<T> result;
        try {
            result = storeAsync(operation);
        } catch (RuntimeException failure) {
            result = CompletableFuture.failedFuture(failure);
        }
        CompletableFuture<T> settled = new CompletableFuture<>();
        result.whenComplete((value, failure) -> {
            // The caller receives this stage, so cancelling it cannot cancel the insert or skip its bookkeeping.
            if (failure == null && inserted.test(value)) {
                finishInsert();
            }
            if (failure == null) {
                settled.complete(value);
            } else {
                settled.completeExceptionally(unwrap(failure));
            }
        });
        return settled;
    }

    private void finishInsert() {
        long now = clock.getAsLong();
        synchronized (lock) {
            if (closedFlag.get()) {
                return;
            }
            // Inserts never replace existing rows, so only future lookups can have become stale.
            revision++;
            dropFutureLocked(now);
            dirty = true;
            recomputeDeadlineLocked();
            pruneLocked();
        }
    }

    private <T> CompletableFuture<T> mutate(Set<String> ids,
                                            Function<PersistentTaskStore, CompletableFuture<T>> operation,
                                            Predicate<T> changed) {
        beginMutation(ids);
        CompletableFuture<T> result;
        try {
            result = storeAsync(operation);
        } catch (RuntimeException failure) {
            result = CompletableFuture.failedFuture(failure);
        }
        CompletableFuture<T> settled = new CompletableFuture<>();
        result.whenComplete((value, failure) -> {
            // The caller receives this stage, so cancelling it cannot cancel the mutation or skip its bookkeeping.
            finishMutation(ids, failure == null && changed.test(value));
            if (failure == null) {
                settled.complete(value);
            } else {
                settled.completeExceptionally(unwrap(failure));
            }
        });
        return settled;
    }

    private void beginMutation(Set<String> ids) {
        long now = clock.getAsLong();
        synchronized (lock) {
            if (closedFlag.get()) {
                return;
            }
            for (String id : ids) {
                Integer count = pendingMutations.get(id);
                pendingMutations.put(id, count == null ? 1 : count + 1);
            }
            if (!ids.isEmpty()) {
                readyQueue.removeIf(stored -> ids.contains(stored.task().id()));
            }
            dropFutureLocked(now);
            dirty = true;
            recomputeDeadlineLocked();
            pruneLocked();
        }
    }

    private void finishMutation(Set<String> ids, boolean changed) {
        long now = clock.getAsLong();
        synchronized (lock) {
            if (closedFlag.get()) {
                return;
            }
            for (String id : ids) {
                Integer count = pendingMutations.get(id);
                if (count != null) {
                    if (count <= 1) {
                        pendingMutations.remove(id);
                    } else {
                        pendingMutations.put(id, count - 1);
                    }
                }
            }
            if (changed && !ids.isEmpty()) {
                readyQueue.removeIf(stored -> ids.contains(stored.task().id()));
                if (loadGuard != Long.MAX_VALUE) {
                    long sequence = ++revision;
                    for (String id : ids) {
                        committedMutations.put(id, sequence);
                    }
                }
            }
            dropFutureLocked(now);
            dirty = true;
            if (pendingMutations.isEmpty()) {
                loadNotBeforeMillis = Long.MIN_VALUE;
            }
            recomputeDeadlineLocked();
            pruneLocked();
        }
    }

    private <T> CompletableFuture<T> storeAsync(
            Function<PersistentTaskStore, CompletableFuture<T>> operation) {
        return ready.thenCompose(ignored -> {
            PersistentTaskStore target;
            synchronized (lock) {
                if (closedFlag.get()) {
                    return CompletableFuture.<T>failedFuture(
                            new IllegalStateException("PersistentScheduler is closed"));
                }
                target = store;
            }
            if (target == null) {
                return CompletableFuture.<T>failedFuture(
                        new IllegalStateException("Persistent task store is not ready"));
            }
            return operation.apply(target);
        });
    }

    private PersistentTaskStore.Completion nextCompletionLocked(PersistentTaskStore.Stored stored, long now) {
        try {
            return new PersistentTaskStore.Completion(stored, TaskTiming.next(stored.task(), now), false);
        } catch (RuntimeException failure) {
            LOGGER.error("Failed to compute the next run of persistent task {}", stored.task().id(), failure);
            return new PersistentTaskStore.Completion(stored, retryDeadline(now, RETRY_DELAY_MILLIS), true);
        }
    }

    private void dropFutureLocked(long now) {
        readyQueue.removeIf(stored -> stored.availableMillis() > now);
    }

    private void recomputeDeadlineLocked() {
        PersistentTaskStore.Stored first = readyQueue.peekFirst();
        nextDeadlineMillis = first == null ? null : first.availableMillis();
    }

    private void restoreCompletionsLocked(List<PersistentTaskStore.Completion> batch) {
        for (int index = batch.size() - 1; index >= 0; index--) {
            pendingCompletions.addFirst(batch.get(index));
        }
    }

    private void pruneLocked() {
        if (loadGuard == Long.MAX_VALUE) {
            committedMutations.clear();
        } else {
            committedMutations.values().removeIf(sequence -> sequence <= loadGuard);
        }
    }

    private static Long earlier(Long first, Long second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return Math.min(first, second);
    }

    private static long retryDeadline(long now, long delayMillis) {
        try {
            return Math.addExact(now, delayMillis);
        } catch (ArithmeticException exception) {
            return Long.MAX_VALUE;
        }
    }

    private static Throwable unwrap(Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static boolean isQueueFull(Throwable cause) {
        return cause instanceof DatabaseException databaseFailure
                && databaseFailure.error() == DatabaseError.QUEUE_FULL;
    }

    private static boolean isClosed(Throwable cause) {
        return cause instanceof DatabaseException databaseFailure
                && databaseFailure.error() == DatabaseError.CLOSED;
    }

    /**
     * A stored task claimed for execution together with the handler captured under the lock.
     */
    private record Claim(PersistentTaskStore.Stored stored, Consumer<PersistentTask> handler) {
    }

    /**
     * The result of claiming work during one tick.
     */
    private record ClaimBatch(List<Claim> claims,
                              List<PersistentTaskStore.Completion> skipped,
                              int processed) {
    }

    /**
     * Outcome of one invoked handler.
     */
    private record ClaimOutcome(Claim claim, Throwable failure) {
    }
}
