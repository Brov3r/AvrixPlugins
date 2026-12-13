package com.avrix.api.scheduler;

import com.avrix.api.database.Migration;
import com.avrix.api.database.SqlSession;
import com.avrix.api.database.SqliteDatabase;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Persists scheduler tasks and their retry state in a SQLite database.
 *
 * <p>Every mutation is submitted to the bounded database worker queue and every multi-row update
 * runs in one transaction. Rows carry a token that is replaced when a task advances, so an
 * acknowledgement that is delivered twice cannot move the task twice. The retry time
 * ({@code available_at}) is stored separately from the due time ({@code due_at}).</p>
 */
final class PersistentTaskStore {

    private static final int MAX_BATCH_ROWS = 4096;
    private static final int HEAP_INITIAL_CAPACITY = 64;
    private static final Comparator<Stored> STORED_ORDER = (first, second) -> {
        int order = Long.compare(first.availableMillis(), second.availableMillis());
        return order == 0 ? compareBinaryIds(first.task().id(), second.task().id()) : order;
    };

    private static final String CREATE_TASKS = "CREATE TABLE IF NOT EXISTS persistent_tasks ("
            + "id TEXT PRIMARY KEY NOT NULL, "
            + "handler_id TEXT NOT NULL, "
            + "payload TEXT NOT NULL, "
            + "due_at INTEGER NOT NULL, "
            + "interval_ms INTEGER NOT NULL, "
            + "policy TEXT NOT NULL, "
            + "token TEXT NOT NULL, "
            + "available_at INTEGER NOT NULL)";
    private static final String CREATE_NEAREST_INDEX = "CREATE INDEX IF NOT EXISTS persistent_tasks_nearest "
            + "ON persistent_tasks (handler_id, available_at, id)";

    private static final String INSERT_TASK = "INSERT INTO persistent_tasks "
            + "(id, handler_id, payload, due_at, interval_ms, policy, token, available_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT(id) DO NOTHING";
    private static final String SELECT_TASK = "SELECT id, handler_id, payload, due_at, interval_ms, policy "
            + "FROM persistent_tasks WHERE id = ?";
    private static final String SELECT_NEAREST = "SELECT id, handler_id, payload, due_at, interval_ms, policy, "
            + "token, available_at FROM persistent_tasks WHERE handler_id = ? "
            + "ORDER BY available_at, id LIMIT ?";
    private static final String DELETE_TASK = "DELETE FROM persistent_tasks WHERE id = ?";
    private static final String RESCHEDULE_TASK = "UPDATE persistent_tasks "
            + "SET due_at = ?, available_at = ?, token = ? WHERE id = ?";
    private static final String DELETE_COMPLETED = "DELETE FROM persistent_tasks "
            + "WHERE id = ? AND token = ? AND due_at = ?";
    private static final String RETRY_TASK = "UPDATE persistent_tasks SET available_at = ? "
            + "WHERE id = ? AND token = ? AND due_at = ?";
    private static final String ADVANCE_TASK = "UPDATE persistent_tasks "
            + "SET due_at = ?, available_at = ?, token = ? WHERE id = ? AND token = ? AND due_at = ?";

    private final SqliteDatabase database;

    /**
     * Creates a store over an existing database handle and applies the task schema.
     *
     * @param database handle that owns the connection
     * @throws NullPointerException if {@code database} is null
     */
    PersistentTaskStore(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "database");
        // Version 1 belongs to the persistent data table, which may share this database file.
        database.migrate(Migration.of(2, session -> {
            session.execute(CREATE_TASKS);
            session.execute(CREATE_NEAREST_INDEX);
        }));
    }

    /**
     * Inserts a task when its identifier is not stored yet.
     *
     * @param task task to store
     * @return future completed with {@code true} when the row was inserted, or {@code false} when
     *         the identifier already exists
     * @throws NullPointerException if {@code task} is null
     */
    CompletableFuture<Boolean> schedule(PersistentTask task) {
        Objects.requireNonNull(task, "task");
        long due = task.scheduledAt().toEpochMilli();
        long interval = task.interval().toMillis();
        String policy = task.policy().name();
        String token = UUID.randomUUID().toString();
        return database.executeAsync(INSERT_TASK, task.id(), task.handlerId(), task.payload(), due,
                interval, policy, token, due)
                .thenApply(count -> count == 1);
    }

    /**
     * Inserts a batch of tasks in one transaction and reports how many rows were inserted.
     *
     * @param tasks tasks to store, at most 4096 entries
     * @return future completed with the number of rows inserted; identifiers that already exist are
     *         not counted
     * @throws NullPointerException     if {@code tasks} or an element is null
     * @throws IllegalArgumentException if {@code tasks} contains more than 4096 entries
     */
    CompletableFuture<Integer> scheduleAll(List<PersistentTask> tasks) {
        Objects.requireNonNull(tasks, "tasks");
        if (tasks.size() > MAX_BATCH_ROWS) {
            throw new IllegalArgumentException("A schedule batch may contain at most " + MAX_BATCH_ROWS
                    + " tasks but was given " + tasks.size());
        }
        List<PersistentTask> registered = List.copyOf(tasks);
        return database.transactionAsync(session -> {
            int[] counts = session.batch(INSERT_TASK, registered, PersistentTaskStore::parameters);
            int inserted = 0;
            for (int count : counts) {
                inserted += count;
            }
            return inserted;
        });
    }

    /**
     * Deletes one task by identifier.
     *
     * @param id identifier of the task to remove
     * @return future completed with {@code true} when a row was removed
     * @throws NullPointerException if {@code id} is null
     */
    CompletableFuture<Boolean> cancel(String id) {
        Objects.requireNonNull(id, "id");
        return database.executeAsync(DELETE_TASK, id).thenApply(count -> count == 1);
    }

    /**
     * Moves a task to a new due time, makes it claimable again at that time and replaces its token.
     *
     * @param id        identifier of the task to move
     * @param dueMillis new due time as epoch milliseconds, also used as the available time
     * @return future completed with {@code true} when the row was updated
     * @throws NullPointerException if {@code id} is null
     */
    CompletableFuture<Boolean> reschedule(String id, long dueMillis) {
        Objects.requireNonNull(id, "id");
        String token = UUID.randomUUID().toString();
        return database.executeAsync(RESCHEDULE_TASK, dueMillis, dueMillis, token, id)
                .thenApply(count -> count == 1);
    }

    /**
     * Finds one task by identifier.
     *
     * @param id identifier of the task to read
     * @return future completed with the stored task, or with an empty optional when it does not exist
     * @throws NullPointerException if {@code id} is null
     */
    CompletableFuture<Optional<PersistentTask>> find(String id) {
        Objects.requireNonNull(id, "id");
        return database.queryOneAsync(SELECT_TASK, PersistentTaskStore::mapTask, id);
    }

    /**
     * Returns the globally nearest tasks of every given handler, including tasks whose due time is still in
     * the future.
     *
     * <p>Each handler is queried separately through the indexed
     * {@code WHERE handler_id = ? ORDER BY available_at, id LIMIT ?} plan, so a handler without rows cannot
     * shorten the result of the other handlers and no full table scan happens. The per-handler rows are merged
     * through a bounded heap, so the result holds at most {@code limit} entries and is ordered by available time
     * and then by identifier. Because the merge is global, a handler with a long backlog of old rows can occupy
     * every slot.</p>
     *
     * @param handlers registered handler identifiers to query, duplicates are ignored
     * @param limit    maximum number of rows to return; a non-positive value returns no rows
     * @return future completed with tasks ordered by available time and then by identifier
     * @throws NullPointerException if {@code handlers} or an element is null
     */
    CompletableFuture<List<Stored>> nearest(List<String> handlers, int limit) {
        Objects.requireNonNull(handlers, "handlers");
        List<String> registered = new ArrayList<>(new LinkedHashSet<>(List.copyOf(handlers)));
        if (registered.isEmpty() || limit <= 0) {
            return CompletableFuture.completedFuture(List.<Stored>of());
        }
        return database.transactionAsync(session -> nearestInTransaction(session, registered, limit));
    }

    /**
     * Returns a bounded page of stored tasks for several handlers, reserving one already due row per handler.
     *
     * <p>Unlike {@link #nearest(List, int)}, which always returns the globally nearest rows, this variant keeps a
     * handler with a long backlog of old rows from pushing every other handler out of the page. Each handler is
     * read once through the indexed {@code (handler_id, available_at, id)} query, so a busy handler cannot hide
     * another one and no full table scan happens. The first row of a handler that is already available at
     * {@code nowMillis} takes a reservation slot; at most one row per handler is reserved, in the stable
     * alphabetical handler order starting at {@code cursor}. The remaining slots are filled with the nearest
     * rows of every handler through a heap bounded by {@code limit}. A single handler keeps the plain nearest
     * query, because its earliest row is already the first row of the page.</p>
     *
     * @param handlers  registered handler identifiers to query, duplicates are ignored
     * @param limit     maximum number of rows to return; a non-positive value returns no rows
     * @param nowMillis epoch millisecond at which a stored row counts as already due
     * @param cursor    rotation offset into the stable handler order, wrapped into the handler count
     * @return future completed with tasks ordered by available time and then by identifier in binary order
     * @throws NullPointerException if {@code handlers} or an element is null
     */
    CompletableFuture<List<Stored>> nearest(List<String> handlers, int limit, long nowMillis, int cursor) {
        Objects.requireNonNull(handlers, "handlers");
        List<String> registered = new ArrayList<>(new LinkedHashSet<>(List.copyOf(handlers)));
        if (registered.isEmpty() || limit <= 0) {
            return CompletableFuture.completedFuture(List.<Stored>of());
        }
        return database.transactionAsync(
                session -> nearestPageInTransaction(session, registered, limit, nowMillis, cursor));
    }

    /**
     * Applies acknowledgements in one transaction.
     *
     * <p>A null next time deletes the row. A retry keeps the due time and only moves the available
     * time. An advance moves both times and writes a fresh token, so an acknowledgement replayed with
     * the previous token matches no row. Every update is conditional on the identifier, the token and
     * the due time that the caller claimed.</p>
     *
     * @param completions acknowledgements to apply
     * @return future completed when the transaction commits
     * @throws NullPointerException if {@code completions}, an element or a required component is null
     */
    CompletableFuture<Void> complete(List<Completion> completions) {
        Objects.requireNonNull(completions, "completions");
        List<Completion> acknowledged = new ArrayList<>(completions.size());
        for (Completion completion : completions) {
            acknowledged.add(requireCompletion(completion));
        }
        return database.transactionAsync(session -> applyCompletions(session, acknowledged));
    }

    private static List<Stored> nearestInTransaction(SqlSession session, List<String> handlers, int limit) {
        if (handlers.size() == 1) {
            return session.query(SELECT_NEAREST, PersistentTaskStore::mapStored, handlers.get(0), limit);
        }
        PriorityQueue<Stored> nearest = new PriorityQueue<>(
                Math.min(limit, HEAP_INITIAL_CAPACITY), STORED_ORDER.reversed());
        for (String handler : handlers) {
            for (Stored stored : session.query(SELECT_NEAREST, PersistentTaskStore::mapStored, handler, limit)) {
                offerNearest(nearest, stored, limit);
            }
        }
        List<Stored> result = new ArrayList<>(nearest);
        result.sort(STORED_ORDER);
        return result;
    }

    private static List<Stored> nearestPageInTransaction(SqlSession session, List<String> handlers, int limit,
                                                         long now, int cursor) {
        if (handlers.size() == 1) {
            return session.query(SELECT_NEAREST, PersistentTaskStore::mapStored, handlers.get(0), limit);
        }
        handlers.sort(null);
        List<Stored> reserved = new ArrayList<>(Math.min(handlers.size(), limit));
        PriorityQueue<Stored> nearest = new PriorityQueue<>(
                Math.min(limit, HEAP_INITIAL_CAPACITY), STORED_ORDER.reversed());
        int start = Math.floorMod(cursor, handlers.size());
        for (int offset = 0; offset < handlers.size() && reserved.size() < limit; offset++) {
            String handler = handlers.get((start + offset) % handlers.size());
            List<Stored> rows = session.query(SELECT_NEAREST, PersistentTaskStore::mapStored, handler, limit);
            int first = 0;
            if (!rows.isEmpty() && rows.getFirst().availableMillis() <= now) {
                reserved.add(rows.getFirst());
                first = 1;
            }
            for (int index = first; index < rows.size(); index++) {
                offerNearest(nearest, rows.get(index), limit);
            }
        }
        int remaining = limit - reserved.size();
        while (nearest.size() > remaining) {
            nearest.poll();
        }
        List<Stored> result = new ArrayList<>(reserved.size() + nearest.size());
        result.addAll(reserved);
        result.addAll(nearest);
        result.sort(STORED_ORDER);
        return result;
    }

    private static void offerNearest(PriorityQueue<Stored> nearest, Stored stored, int limit) {
        if (nearest.size() < limit) {
            nearest.add(stored);
        } else if (STORED_ORDER.compare(stored, nearest.peek()) < 0) {
            nearest.poll();
            nearest.add(stored);
        }
    }

    private static int compareBinaryIds(String first, String second) {
        int length = Math.min(first.length(), second.length());
        for (int index = 0; index < length; index++) {
            char firstChar = first.charAt(index);
            char secondChar = second.charAt(index);
            if (firstChar != secondChar) {
                return Integer.compare(first.codePointAt(index), second.codePointAt(index));
            }
        }
        return Integer.compare(first.length(), second.length());
    }

    private static Void applyCompletions(SqlSession session, List<Completion> completions) {
        for (Completion completion : completions) {
            Stored stored = completion.stored();
            PersistentTask task = stored.task();
            long scheduledAt = task.scheduledAt().toEpochMilli();
            Long nextMillis = completion.nextMillis();
            if (nextMillis == null) {
                session.execute(DELETE_COMPLETED, task.id(), stored.token(), scheduledAt);
            } else if (completion.retry()) {
                session.execute(RETRY_TASK, nextMillis, task.id(), stored.token(), scheduledAt);
            } else {
                session.execute(ADVANCE_TASK, nextMillis, nextMillis, UUID.randomUUID().toString(),
                        task.id(), stored.token(), scheduledAt);
            }
        }
        return null;
    }

    private static Object[] parameters(PersistentTask task) {
        long due = task.scheduledAt().toEpochMilli();
        long interval = task.interval().toMillis();
        String policy = task.policy().name();
        String token = UUID.randomUUID().toString();
        return new Object[] {task.id(), task.handlerId(), task.payload(), due, interval, policy, token, due};
    }

    private static PersistentTask mapTask(ResultSet row) throws SQLException {
        return new PersistentTask(
                row.getString("id"),
                row.getString("handler_id"),
                row.getString("payload"),
                Instant.ofEpochMilli(row.getLong("due_at")),
                Duration.ofMillis(row.getLong("interval_ms")),
                MissedRunPolicy.valueOf(row.getString("policy")));
    }

    private static Stored mapStored(ResultSet row) throws SQLException {
        return new Stored(mapTask(row), row.getString("token"), row.getLong("available_at"));
    }

    private static Completion requireCompletion(Completion completion) {
        Objects.requireNonNull(completion, "completion");
        Stored stored = Objects.requireNonNull(completion.stored(), "completion.stored");
        Objects.requireNonNull(stored.task(), "completion.stored.task");
        Objects.requireNonNull(stored.token(), "completion.stored.token");
        return completion;
    }

    /**
     * Stored task together with the claim token and available time read with it.
     *
     * @param task            persisted task state
     * @param token           token that guards an acknowledgement of this exact row state
     * @param availableMillis earliest epoch millisecond at which the task may be claimed again
     */
    record Stored(PersistentTask task, String token, long availableMillis) {
    }

    /**
     * Acknowledgement of one claimed task.
     *
     * @param stored     task state that was claimed
     * @param nextMillis next due or available epoch millisecond, or null to delete the task
     * @param retry      whether the due time is kept and only the available time is moved
     */
    record Completion(Stored stored, Long nextMillis, boolean retry) {
    }
}
