package com.avrix.api.database;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Savepoint;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Owns one JDBC connection to a single SQLite database file.
 *
 * <p>Synchronous calls are serialized on one connection lock, so a handle is safe to share between
 * threads. Work submitted with {@link #submit(SqlWork)} runs as a transaction on one bounded FIFO
 * worker thread and never blocks the submitter. The owner closes the handle: there is no
 * process-wide registry, so every plugin manages its own database file.</p>
 *
 * <p>Reads share the same serialized connection: {@link #queryOne}, {@link #queryValue} and
 * {@link #exists} handle single-row lookups, while {@link #inTransaction} and
 * {@link #transactionAsync} expose that connection as a {@link SqlSession}. The statement and query
 * {@code ...Async} operations run one auto-commit statement, without an explicit transaction, on the
 * same bounded worker queue as {@link #submit(SqlWork)}; their parameter arrays are snapshotted at
 * submission.</p>
 *
 * <p>Callers must not run transaction control statements such as {@code BEGIN}, {@code COMMIT},
 * {@code ROLLBACK} or {@code SAVEPOINT} through the statement methods or batches: they change the
 * connection state for later operations on the same handle. Use {@link #transaction(SqlWork)} or
 * {@link #inTransaction(Function)} instead.</p>
 *
 * <p>The raw JDBC connection passed to a work callback belongs to this handle and must not be
 * closed, committed, rolled back or used after the callback returns. JDBC failures surface as
 * {@link DatabaseException}, an {@link IllegalStateException} that carries the original
 * {@link SQLException} as the cause and a {@link DatabaseError} category.</p>
 *
 * <p>If a rollback or an auto-commit restore fails, the connection cannot be reused safely: the
 * handle is poisoned, the connection is closed and later calls fail.</p>
 */
public final class SqliteDatabase implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger(SqliteDatabase.class);

    private static final long CLOSE_TIMEOUT_MILLIS = 2_000L;
    private static final Runnable STOP = () -> {
        // Sentinel queued behind accepted tasks; it tells the worker to release the connection.
    };

    private final Path file;
    private final Connection connection;
    private final Object connectionLock = new Object();
    private final Object submissionLock = new Object();
    private final int queueCapacity;
    private final BlockingQueue<Runnable> pending;
    private final Thread worker;
    private final CompletableFuture<Void> releaseSignal = new CompletableFuture<>();

    private volatile Thread transactionOwner;
    private volatile Thread acceptedTaskThread;
    private volatile boolean closing;
    private volatile boolean closed;

    private SqliteDatabase(Path file, Connection connection, DatabaseOptions options) {
        this.file = file;
        this.connection = connection;
        this.queueCapacity = options.queueCapacity();
        this.pending = new ArrayBlockingQueue<>(queueCapacity + 1);
        this.worker = new Thread(this::runWorker, "avrix-sqlite-worker");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    /**
     * Opens a SQLite database file with the {@linkplain DatabaseOptions#defaults() default options}.
     * Foreign keys, a two-second busy timeout and write-ahead logging are enabled; the file is
     * created when it does not exist. The returned handle owns the connection and must be closed by
     * the caller.
     *
     * @param file database file to open, resolved against the current working directory
     * @return an open handle for the given file
     * @throws NullPointerException if {@code file} is null
     * @throws DatabaseException    if the driver is missing, the file cannot be opened or the
     *                              connection cannot be configured
     */
    public static SqliteDatabase open(Path file) {
        return open(file, DatabaseOptions.defaults());
    }

    /**
     * Opens a SQLite database file and configures a dedicated connection for it.
     * Foreign keys, the configured busy timeout and write-ahead logging are enabled; the file is
     * created when it does not exist. When SQLite falls back to another journal mode, the handle is
     * still opened and the fallback is logged as a warning. The returned handle owns the connection
     * and must be closed by the caller.
     *
     * @param file    database file to open, resolved against the current working directory
     * @param options tuning options for the queue capacity and the busy timeout
     * @return an open handle for the given file
     * @throws NullPointerException if {@code file} or {@code options} is null
     * @throws DatabaseException    if the driver is missing, the file cannot be opened or the
     *                              connection cannot be configured
     */
    public static SqliteDatabase open(Path file, DatabaseOptions options) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(options, "options");
        Path absolutePath = file.toAbsolutePath();
        Connection connection;
        try {
            connection = DriverManager.getConnection("jdbc:sqlite:" + absolutePath);
        } catch (SQLException e) {
            throw new DatabaseException(DatabaseError.UNAVAILABLE,
                    "Failed to open SQLite database " + absolutePath, e);
        }
        try {
            configure(absolutePath, connection, options);
        } catch (SQLException e) {
            closeAfterFailedOpen(connection);
            throw new DatabaseException(DatabaseError.UNAVAILABLE,
                    "Failed to configure SQLite database " + absolutePath, e);
        }
        return new SqliteDatabase(file, connection, options);
    }

    /**
     * Opens an existing SQLite file read-write without creating it or changing its journal mode.
     * The connection uses the default options and is not configured with PRAGMAs, which keeps the
     * settings of a file owned by the game untouched. Nothing is applied when the file is missing.
     *
     * @param file existing database file to open
     * @return a handle for the given file
     * @throws NullPointerException if {@code file} is null
     * @throws DatabaseException    with {@link DatabaseError#UNAVAILABLE} if the file is not a
     *                              regular file or the connection cannot be opened read-write
     */
    static SqliteDatabase openExisting(Path file) {
        Objects.requireNonNull(file, "file");
        DatabaseOptions options = DatabaseOptions.defaults();
        Connection connection;
        try {
            connection = DatabaseRuntime.openExisting(file, (int) options.busyTimeout().toMillis());
        } catch (SQLException e) {
            throw new DatabaseException(DatabaseError.UNAVAILABLE,
                    "Failed to open existing SQLite database " + file, e);
        }
        return new SqliteDatabase(file, connection, options);
    }

    /**
     * Executes a data definition or data manipulation statement and reports the affected row count.
     * Parameters are bound as objects in order, and a null array is treated as no parameters. The
     * call holds the connection lock and may be used reentrantly from a work callback.
     *
     * @param sql        statement to execute
     * @param parameters values bound to the statement placeholders, in order
     * @return the number of rows changed by the statement
     * @throws NullPointerException if {@code sql} is null
     * @throws DatabaseException    if the handle is closed or the statement fails
     */
    public int execute(String sql, Object... parameters) {
        Objects.requireNonNull(sql, "sql");
        return withStatement(sql, parameters, "Failed to execute statement",
                statement -> statement.executeUpdate());
    }

    /**
     * Executes a query and eagerly maps every row with the given mapper.
     * The result set and the prepared statement are closed before this method returns. The call
     * holds the connection lock and may be used reentrantly from a work callback.
     *
     * @param sql        query to execute
     * @param mapper     mapper called once per row while the result set is open
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value produced for a row
     * @return an unmodifiable list of mapped rows in result order
     * @throws NullPointerException if {@code sql} or {@code mapper} is null
     * @throws DatabaseException    if the handle is closed or the query fails
     */
    public <T> List<T> query(String sql, RowMapper<T> mapper, Object... parameters) {
        Objects.requireNonNull(sql, "sql");
        Objects.requireNonNull(mapper, "mapper");
        return withStatement(sql, parameters, "Failed to execute query", statement -> {
            try (ResultSet resultSet = statement.executeQuery()) {
                List<T> rows = new ArrayList<>();
                while (resultSet.next()) {
                    rows.add(mapper.map(resultSet));
                }
                return Collections.unmodifiableList(rows);
            }
        });
    }

    /**
     * Executes a query and maps at most one row.
     * Mapping stops after the second row is read, so a query that returns more than one row fails
     * with {@link DatabaseError#SQL_ERROR} instead of being silently truncated. The call holds the
     * connection lock and may be used reentrantly from a work callback.
     *
     * @param sql        query to execute
     * @param mapper     mapper called once for the first row while the result set is open
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value produced for the row
     * @return the mapped first row, or an empty optional when the query returns no row or the mapper
     *         returns null
     * @throws NullPointerException if {@code sql} or {@code mapper} is null
     * @throws DatabaseException    if the handle is closed, the query fails or the query returns
     *                              more than one row
     */
    public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... parameters) {
        Objects.requireNonNull(sql, "sql");
        Objects.requireNonNull(mapper, "mapper");
        return withStatement(sql, parameters, "Failed to execute query", statement -> {
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return Optional.empty();
                }
                T value = mapper.map(resultSet);
                if (resultSet.next()) {
                    throw new DatabaseException(DatabaseError.SQL_ERROR,
                            "Query returned more than one row for SQLite database " + file);
                }
                return Optional.ofNullable(value);
            }
        });
    }

    /**
     * Executes a query and reads at most one value of the given type from the first column.
     * Values are converted by {@link SqlValues}, and a query that returns more than one row fails the
     * same way as {@link #queryOne(String, RowMapper, Object...)}. The call holds the connection lock
     * and may be used reentrantly from a work callback.
     *
     * @param sql        query to execute
     * @param type       required type of the returned value
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value read from the first column
     * @return the first column of the first row, or an empty optional when the query returns no row
     *         or the column holds SQL null
     * @throws NullPointerException     if {@code sql} or {@code type} is null
     * @throws IllegalArgumentException if {@code type} is not a supported scalar type
     * @throws DatabaseException        if the handle is closed, the query fails, the column cannot be
     *                                  converted or the query returns more than one row
     */
    public <T> Optional<T> queryValue(String sql, Class<T> type, Object... parameters) {
        Objects.requireNonNull(type, "type");
        return queryOne(sql, row -> SqlValues.read(row, type), parameters);
    }

    /**
     * Reports whether a query returns at least one row.
     * Only the presence of a row is checked, so a first column that holds SQL null still counts as a
     * match. The call holds the connection lock and may be used reentrantly from a work callback.
     *
     * @param sql        query to execute
     * @param parameters values bound to the query placeholders, in order
     * @return {@code true} if the query returns at least one row, {@code false} otherwise
     * @throws NullPointerException if {@code sql} is null
     * @throws DatabaseException    if the handle is closed or the query fails
     */
    public boolean exists(String sql, Object... parameters) {
        Objects.requireNonNull(sql, "sql");
        return withStatement(sql, parameters, "Failed to execute query", statement -> {
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        });
    }

    /**
     * Runs work inside a single transaction on the calling thread.
     * The transaction commits when the work returns normally and rolls back on a JDBC failure,
     * runtime exception or error. Auto-commit is restored before this method returns; if that fails,
     * the handle is poisoned instead of being reused. JDBC failures become
     * {@link DatabaseException}, while runtime exceptions and errors propagate unchanged.
     * Nested transactions are rejected, but synchronous calls on this handle from the work callback
     * are allowed because they reuse the same connection lock.
     *
     * @param work transaction body to run
     * @param <T>  type of the value produced by the work
     * @return value returned by the work
     * @throws NullPointerException  if {@code work} is null
     * @throws IllegalStateException if a transaction is already active on the calling thread
     * @throws DatabaseException     if this handle is closed or a JDBC operation fails
     */
    public <T> T transaction(SqlWork<T> work) {
        Objects.requireNonNull(work, "work");
        synchronized (connectionLock) {
            ensureUsable();
            if (transactionOwner == Thread.currentThread()) {
                throw new IllegalStateException("Nested transactions are not supported");
            }
            try {
                connection.setAutoCommit(false);
            } catch (SQLException e) {
                // Xerial flips the internal auto-commit flag before BEGIN, so a failed begin may leave
                // the connection in an unknown state; poison it instead of reusing it.
                poison(e);
                throw translate("Failed to begin transaction", e);
            }
            transactionOwner = Thread.currentThread();
            Throwable failure = null;
            boolean restore = true;
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (SQLException e) {
                failure = e;
                restore = rollback(e);
                throw translate("Failed to complete transaction", e);
            } catch (RuntimeException | Error e) {
                failure = e;
                restore = rollback(e);
                throw e;
            } finally {
                try {
                    finishTransaction(failure, restore);
                } finally {
                    transactionOwner = null;
                }
            }
        }
    }

    /**
     * Runs work inside a single transaction with a {@link SqlSession} view of the connection.
     * The transaction rules are the same as for {@link #transaction(SqlWork)}: the work commits when
     * the callback returns normally, rolls back on every failure and may use the synchronous
     * operations of this handle.
     *
     * @param work transaction body to run against the session
     * @param <T>  type of the value produced by the work
     * @return value returned by the work
     * @throws NullPointerException  if {@code work} is null
     * @throws IllegalStateException if a transaction is already active on the calling thread
     * @throws DatabaseException     if this handle is closed or a JDBC operation fails
     */
    public <T> T inTransaction(Function<SqlSession, T> work) {
        Objects.requireNonNull(work, "work");
        return transaction(connection -> SqlSession.run(this, work));
    }

    /**
     * Submits work that runs as one transaction with a {@link SqlSession} view of the connection.
     * The call never blocks and follows the same bounded FIFO queue and rejection rules as
     * {@link #submit(SqlWork)}; the transaction rules are the same as for
     * {@link #inTransaction}.
     *
     * @param work transaction body to run on the worker thread
     * @param <T>  type of the value produced by the work
     * @return future completed when the queued transaction finishes or fails
     * @throws NullPointerException if {@code work} is null
     */
    public <T> CompletableFuture<T> transactionAsync(Function<SqlSession, T> work) {
        Objects.requireNonNull(work, "work");
        return submit(connection -> SqlSession.run(this, work));
    }

    /**
     * Submits work to run as one transaction on the bounded FIFO worker thread.
     * The call never blocks: it returns a future completed with the work result, or completed
     * exceptionally when the work fails or the submission is rejected. A rejected submission fails
     * with {@link DatabaseError#CLOSED} when the handle is closing or closed and with
     * {@link DatabaseError#QUEUE_FULL} when the bounded queue has no free slot. The raw connection
     * rules are the same as for {@link #transaction(SqlWork)}.
     *
     * @param work transaction body to run on the worker thread
     * @param <T>  type of the value produced by the work
     * @return future completed when the queued transaction finishes or fails
     * @throws NullPointerException if {@code work} is null
     */
    public <T> CompletableFuture<T> submit(SqlWork<T> work) {
        Objects.requireNonNull(work, "work");
        return enqueue(() -> transaction(work));
    }

    /**
     * Submits a statement that runs as a single auto-commit operation on the worker thread.
     * No explicit transaction is opened: SQLite wraps the statement in its own implicit transaction.
     * The statement must not start, commit, roll back or save a transaction; use {@link #transaction}
     * or {@link #inTransaction} for that. The parameter array and any {@code byte[]} values are
     * copied at submission; other mutable argument objects are not copied and must not be modified
     * until the operation completes. A closed handle or a full queue rejects the submission with
     * {@link DatabaseError#CLOSED} or {@link DatabaseError#QUEUE_FULL} before the parameters are
     * copied.
     *
     * @param sql        statement to execute
     * @param parameters values bound to the statement placeholders, in order
     * @return future completed with the number of rows changed by the statement
     * @throws NullPointerException if {@code sql} is null
     */
    public CompletableFuture<Integer> executeAsync(String sql, Object... parameters) {
        Objects.requireNonNull(sql, "sql");
        return enqueueWithParameters(parameters, values -> execute(sql, values));
    }

    /**
     * Submits a query that maps every row on the worker thread.
     * The query runs as one auto-commit operation without an explicit transaction. The parameter
     * array and any {@code byte[]} values are copied at submission; other mutable argument objects
     * are not copied and must not be modified until the operation completes.
     *
     * @param sql        query to execute
     * @param mapper     mapper called once per row while the result set is open
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value produced for a row
     * @return future completed with an unmodifiable list of mapped rows in result order
     * @throws NullPointerException if {@code sql} or {@code mapper} is null
     */
    public <T> CompletableFuture<List<T>> queryAsync(String sql, RowMapper<T> mapper, Object... parameters) {
        Objects.requireNonNull(sql, "sql");
        Objects.requireNonNull(mapper, "mapper");
        return enqueueWithParameters(parameters, values -> query(sql, mapper, values));
    }

    /**
     * Submits a query that maps at most one row on the worker thread.
     * The query runs as one auto-commit operation and fails with {@link DatabaseError#SQL_ERROR} when
     * it returns more than one row. The parameter array and any {@code byte[]} values are copied at
     * submission; other mutable argument objects are not copied and must not be modified until the
     * operation completes.
     *
     * @param sql        query to execute
     * @param mapper     mapper called once for the first row while the result set is open
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value produced for the row
     * @return future completed with the mapped first row, or with an empty optional when the query
     *         returns no row or the mapper returns null
     * @throws NullPointerException if {@code sql} or {@code mapper} is null
     */
    public <T> CompletableFuture<Optional<T>> queryOneAsync(String sql, RowMapper<T> mapper,
            Object... parameters) {
        Objects.requireNonNull(sql, "sql");
        Objects.requireNonNull(mapper, "mapper");
        return enqueueWithParameters(parameters, values -> queryOne(sql, mapper, values));
    }

    /**
     * Submits a query that reads at most one value of the given type on the worker thread.
     * The query runs as one auto-commit operation and fails with {@link DatabaseError#SQL_ERROR} when
     * it returns more than one row. The parameter array and any {@code byte[]} values are copied at
     * submission; other mutable argument objects are not copied and must not be modified until the
     * operation completes.
     *
     * @param sql        query to execute
     * @param type       required type of the returned value
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value read from the first column
     * @return future completed with the first column of the first row, or with an empty optional when
     *         the query returns no row or the column holds SQL null
     * @throws NullPointerException     if {@code sql} or {@code type} is null
     * @throws IllegalArgumentException if {@code type} is not a supported scalar type
     */
    public <T> CompletableFuture<Optional<T>> queryValueAsync(String sql, Class<T> type,
            Object... parameters) {
        Objects.requireNonNull(sql, "sql");
        Objects.requireNonNull(type, "type");
        return enqueueWithParameters(parameters, values -> queryValue(sql, type, values));
    }

    /**
     * Submits a check whether a query returns at least one row.
     * The check runs as one auto-commit operation and counts a first column holding SQL null as a
     * match. The parameter array and any {@code byte[]} values are copied at submission; other
     * mutable argument objects are not copied and must not be modified until the operation completes.
     *
     * @param sql        query to execute
     * @param parameters values bound to the query placeholders, in order
     * @return future completed with {@code true} if the query returns at least one row
     * @throws NullPointerException if {@code sql} is null
     */
    public CompletableFuture<Boolean> existsAsync(String sql, Object... parameters) {
        Objects.requireNonNull(sql, "sql");
        return enqueueWithParameters(parameters, values -> exists(sql, values));
    }

    /**
     * Executes one prepared statement for every row and returns the update counts.
     * A standalone call runs the whole batch inside one transaction: the statement is prepared once,
     * rows are executed in chunks of 256 without intermediate commits, and one count is returned per
     * row in iteration order. When the calling thread already owns a transaction on this handle, the
     * batch joins that transaction through a JDBC savepoint instead of starting a nested one: an
     * uncaught failure rolls back the whole owning transaction, while a failure caught by the owning
     * callback rolls back only the rows written by this batch and the callback may continue. Rows are
     * snapshotted, including {@code byte[]} contents, and the statement must not use {@code RETURNING};
     * a failed batch is not retried.
     *
     * @param sql    statement to prepare once for every row
     * @param rows   rows to bind, executed in iteration order
     * @param mapper mapper that produces the parameters of one row
     * @param <T>    type of the row element
     * @return one update count per row, in row order
     * @throws NullPointerException     if {@code sql}, {@code rows} or {@code mapper} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     * @throws DatabaseException        if the handle is closed, a row binds the wrong number of
     *                                  parameters (reported as {@link DatabaseError#SQL_ERROR}) or
     *                                  the statement fails
     */
    public <T> int[] batch(String sql, Collection<T> rows, Function<? super T, Object[]> mapper) {
        return SqlBatch.execute(this, sql, rows, mapper);
    }

    /**
     * Executes one prepared statement for every parameter array and returns the update counts.
     * Each element of {@code rows} is the parameter array of one execution; the transaction rules are
     * the same as for {@link #batch(String, Collection, Function)}.
     *
     * @param sql  statement to prepare once for every row
     * @param rows parameter arrays executed in iteration order
     * @return one update count per row, in row order
     * @throws NullPointerException     if {@code sql} or {@code rows} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     * @throws DatabaseException        if the handle is closed, a row binds the wrong number of
     *                                  parameters (reported as {@link DatabaseError#SQL_ERROR}) or
     *                                  the statement fails
     */
    public int[] batch(String sql, Collection<Object[]> rows) {
        return batch(sql, rows, row -> row);
    }

    /**
     * Submits one prepared statement to run for every row and returns the update counts.
     * The mapper runs on the calling thread and its parameters are snapshotted before submission; the
     * queued batch then runs in one transaction on the bounded worker queue. A closed handle or a
     * full queue rejects the batch without mapping the rows and completes the returned future
     * exceptionally with {@link DatabaseError#CLOSED} or {@link DatabaseError#QUEUE_FULL}. The
     * statement must not use {@code RETURNING}, a batch holds at most 4096 rows and a failed batch is
     * not retried.
     *
     * @param sql    statement to prepare once for every row
     * @param rows   rows to bind, executed in iteration order
     * @param mapper mapper that produces the parameters of one row
     * @param <T>    type of the row element
     * @return future completed with one update count per row, in row order
     * @throws NullPointerException     if {@code sql}, {@code rows} or {@code mapper} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     */
    public <T> CompletableFuture<int[]> batchAsync(String sql, Collection<T> rows,
            Function<? super T, Object[]> mapper) {
        return SqlBatch.executeAsync(this, sql, rows, mapper);
    }

    /**
     * Submits one prepared statement to run for every parameter array and returns the update counts.
     * Each element of {@code rows} is the parameter array of one execution; the queueing and
     * transaction rules are the same as for {@link #batchAsync(String, Collection, Function)}.
     *
     * @param sql  statement to prepare once for every row
     * @param rows parameter arrays executed in iteration order
     * @return future completed with one update count per row, in row order
     * @throws NullPointerException     if {@code sql} or {@code rows} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     */
    public CompletableFuture<int[]> batchAsync(String sql, Collection<Object[]> rows) {
        return batchAsync(sql, rows, row -> row);
    }

    /**
     * Applies every schema migration that the database does not record yet.
     * Migrations run once in ascending version order, each in its own transaction together with its
     * version marker, and recorded versions are skipped.
     *
     * @param migrations migrations to apply, in any order
     * @throws NullPointerException     if the array or any element is null
     * @throws IllegalArgumentException if two migrations share a version
     * @throws IllegalStateException    if this handle is closed
     * @throws DatabaseException        if creating the ledger or applying a migration fails
     */
    public void migrate(Migration... migrations) {
        Migration.apply(this, migrations);
    }

    /**
     * Returns whether this handle accepts submitted work.
     * The result becomes {@code false} when shutdown is requested, even while accepted transactions
     * are still draining, and stays {@code false} afterwards.
     *
     * @return {@code true} if {@link #submit(SqlWork)} currently accepts work
     */
    public boolean isOpen() {
        return !closing && !closed;
    }

    /**
     * Stops accepting work, lets already accepted tasks finish and closes the connection.
     * The method is idempotent and throws no checked exceptions. Accepted tasks are never dropped
     * silently; if the worker aborts, their futures complete exceptionally. When called from a work
     * callback or while the calling thread holds the connection lock, the method returns immediately
     * and the worker closes the connection after the current task; otherwise it waits a bounded time
     * for the worker instead of waiting forever on a stuck task. Use {@link #closeAsync()} to observe
     * the actual release of the connection without blocking.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        requestShutdown();
        if (Thread.currentThread() == worker || Thread.holdsLock(connectionLock)) {
            return;
        }
        try {
            worker.join(CLOSE_TIMEOUT_MILLIS);
            if (worker.isAlive()) {
                LOGGER.warn("Timed out after {} ms while closing SQLite database {}",
                        CLOSE_TIMEOUT_MILLIS, file);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Interrupted while closing SQLite database {}", file, e);
        }
    }

    /**
     * Requests the same shutdown as {@link #close()} without blocking the caller.
     * Accepted tasks still finish, and the returned future completes once the connection has been
     * released; a failed release completes it exceptionally. Cancelling the returned future affects
     * neither this handle nor other callers, and calling this method again returns an equivalent
     * view of the same release.
     *
     * @return future completed when the connection is released or completed exceptionally when the
     *         release fails
     */
    public CompletableFuture<Void> closeAsync() {
        requestShutdown();
        return releaseSignal.copy();
    }

    /**
     * Registers a callback that runs once the connection has been released successfully.
     * The callback runs on the thread that completes the release, which may be the worker thread,
     * and runs immediately when the handle has already been released. A release that failed with an
     * exception does not run the callback.
     *
     * @param callback action to run after the release
     * @throws NullPointerException if {@code callback} is null
     */
    void whenReleased(Runnable callback) {
        Objects.requireNonNull(callback, "callback");
        releaseSignal.thenRun(callback);
    }

    /**
     * Returns whether the connection has been released successfully.
     *
     * @return {@code true} only after the connection was released successfully, {@code false} while
     *         the release is pending or after it completed exceptionally
     */
    boolean isReleased() {
        return releaseSignal.isDone() && !releaseSignal.isCompletedExceptionally();
    }

    /**
     * Returns whether the calling thread may wait for the worker to finish closing.
     * Waiting on the worker thread itself or while holding the connection lock would deadlock.
     *
     * @return {@code true} when a bounded wait is safe on the calling thread
     */
    boolean canAwaitClose() {
        return Thread.currentThread() != worker && !Thread.holdsLock(connectionLock);
    }

    private <T> CompletableFuture<T> enqueue(Supplier<T> operation) {
        Objects.requireNonNull(operation, "operation");
        CompletableFuture<T> future = new CompletableFuture<>();
        QueuedTask<T> task = new QueuedTask<>(operation, future);
        DatabaseException rejection = null;
        synchronized (submissionLock) {
            if (closing) {
                rejection = closedException();
            } else if (pending.size() >= queueCapacity || !pending.offer(task)) {
                rejection = queueFullException();
            }
        }
        if (rejection != null) {
            future.completeExceptionally(rejection);
        }
        return future;
    }

    private <T> CompletableFuture<T> enqueueWithParameters(Object[] parameters, Function<Object[], T> operation) {
        DatabaseException rejection = fastRejection(parameters);
        if (rejection != null) {
            return CompletableFuture.failedFuture(rejection);
        }
        Object[] values = snapshot(parameters);
        return enqueue(() -> operation.apply(values));
    }

    private DatabaseException fastRejection(Object[] parameters) {
        if (parameters == null || parameters.length == 0) {
            return null;
        }
        return fastRejection();
    }

    DatabaseException fastRejection() {
        synchronized (submissionLock) {
            if (closing) {
                return closedException();
            }
            if (pending.size() >= queueCapacity) {
                return queueFullException();
            }
            return null;
        }
    }

    boolean ownsTransaction() {
        return transactionOwner == Thread.currentThread();
    }

    int[] runBatch(String sql, List<Object[]> parameters) {
        synchronized (connectionLock) {
            ensureUsable();
            if (parameters.isEmpty()) {
                return new int[0];
            }
            return writeBatchWithSavepoint(sql, parameters);
        }
    }

    /**
     * Writes a non-empty batch under a JDBC savepoint so a handled batch failure can be rolled back
     * without discarding the work of the owning transaction.
     *
     * @param sql        statement to prepare once for every row
     * @param parameters parameter arrays in execution order
     * @return one update count per row, in row order
     * @throws DatabaseException if the savepoint, the batch or the cleanup fails
     */
    private int[] writeBatchWithSavepoint(String sql, List<Object[]> parameters) {
        Savepoint savepoint;
        try {
            savepoint = connection.setSavepoint();
        } catch (SQLException e) {
            throw translate("Failed to create batch savepoint", e);
        }

        int[] counts;
        try {
            counts = SqlBatch.write(file, connection, sql, parameters);
        } catch (SQLException e) {
            rollbackBatchSavepoint(savepoint, e);
            throw translate("Failed to execute batch", e);
        } catch (RuntimeException | Error e) {
            rollbackBatchSavepoint(savepoint, e);
            throw e;
        }

        try {
            connection.releaseSavepoint(savepoint);
        } catch (SQLException e) {
            poison(e);
            throw translate("Failed to release batch savepoint", e);
        } catch (RuntimeException | Error e) {
            poison(e);
            throw e;
        }
        return counts;
    }

    /**
     * Rolls back and releases a batch savepoint, attaching cleanup failures to the primary failure.
     * A failed cleanup leaves the connection unusable, so the handle is poisoned before the original
     * failure is rethrown by the caller.
     *
     * @param savepoint savepoint of the failed batch
     * @param primary   failure raised by the batch
     */
    private void rollbackBatchSavepoint(Savepoint savepoint, Throwable primary) {
        boolean cleaned = true;
        try {
            connection.rollback(savepoint);
        } catch (SQLException | RuntimeException e) {
            primary.addSuppressed(e);
            cleaned = false;
        }
        try {
            connection.releaseSavepoint(savepoint);
        } catch (SQLException | RuntimeException e) {
            primary.addSuppressed(e);
            cleaned = false;
        }
        if (!cleaned) {
            poison(primary);
        }
    }

    int[] runBatchInTransaction(String sql, List<Object[]> parameters) {
        if (parameters.isEmpty()) {
            return runBatch(sql, parameters);
        }
        return transaction(connection -> SqlBatch.write(file, connection, sql, parameters));
    }

    CompletableFuture<int[]> enqueueBatch(String sql, List<Object[]> parameters) {
        return enqueue(() -> runBatchInTransaction(sql, parameters));
    }

    private DatabaseException queueFullException() {
        return new DatabaseException(DatabaseError.QUEUE_FULL,
                "SQLite database " + file + " has no free queue slots");
    }

    private static void configure(Path file, Connection connection, DatabaseOptions options) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("PRAGMA busy_timeout = " + options.busyTimeout().toMillis());
            applyWriteAheadLogging(statement, file);
        }
    }

    private static void applyWriteAheadLogging(Statement statement, Path file) throws SQLException {
        try (ResultSet resultSet = statement.executeQuery("PRAGMA journal_mode = WAL")) {
            String journalMode = resultSet.next() ? resultSet.getString(1) : null;
            if (!"wal".equalsIgnoreCase(journalMode)) {
                // WAL is unavailable on some read-only or network file systems; the file stays valid.
                LOGGER.warn("SQLite database {} uses journal mode {} instead of WAL", file, journalMode);
            }
        }
    }

    private static void closeAfterFailedOpen(Connection connection) {
        try {
            connection.close();
        } catch (SQLException | RuntimeException e) {
            LOGGER.warn("Failed to close SQLite connection after an unsuccessful open", e);
        }
    }

    static void bind(PreparedStatement statement, Object[] parameters) throws SQLException {
        if (parameters == null) {
            return;
        }
        for (int index = 0; index < parameters.length; index++) {
            statement.setObject(index + 1, parameters[index]);
        }
    }

    /**
     * Copies a parameter array so later caller mutations cannot reach a queued operation.
     * The array and every {@code byte[]} element are copied; other mutable elements are shared and
     * must not be modified while the queued operation may still run.
     *
     * @param parameters values bound to statement placeholders, or null for no parameters
     * @return a copy with copied {@code byte[]} elements, or null when no array was given
     */
    static Object[] snapshot(Object[] parameters) {
        if (parameters == null) {
            return null;
        }
        Object[] copy = parameters.clone();
        for (int index = 0; index < copy.length; index++) {
            if (copy[index] instanceof byte[] bytes) {
                copy[index] = bytes.clone();
            }
        }
        return copy;
    }

    private <T> T withStatement(String sql, Object[] parameters, String action, StatementAction<T> body) {
        synchronized (connectionLock) {
            ensureUsable();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                bind(statement, parameters);
                return body.run(statement);
            } catch (SQLException e) {
                throw translate(action, e);
            }
        }
    }

    private void runWorker() {
        try {
            while (true) {
                Runnable task;
                try {
                    task = pending.take();
                } catch (InterruptedException e) {
                    // Submitted work may leave the worker interrupted; the interrupt is consumed here
                    // and the worker keeps serving accepted tasks until the close sentinel arrives.
                    LOGGER.warn("SQLite worker for {} was interrupted; continuing with accepted tasks", file, e);
                    continue;
                }
                if (task == STOP) {
                    return;
                }
                task.run();
            }
        } finally {
            releaseResources();
        }
    }

    private void releaseResources() {
        synchronized (submissionLock) {
            closing = true;
        }
        Throwable failure = null;
        try {
            synchronized (connectionLock) {
                connection.close();
            }
        } catch (SQLException e) {
            LOGGER.warn("Failed to close SQLite connection for {}", file, e);
            failure = DatabaseException.sql("Failed to close SQLite connection for " + file, e);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to close SQLite connection for {}", file, e);
            failure = new DatabaseException(DatabaseError.UNAVAILABLE,
                    "Failed to close SQLite connection for " + file, e);
        } catch (Error e) {
            failure = e;
            throw e;
        } finally {
            closed = true;
            failAbandoned();
            completeRelease(failure);
        }
    }

    private void completeRelease(Throwable failure) {
        if (failure == null) {
            releaseSignal.complete(null);
        } else {
            releaseSignal.completeExceptionally(failure);
        }
    }

    private void failAbandoned() {
        List<Runnable> abandoned = new ArrayList<>();
        pending.drainTo(abandoned);
        if (abandoned.isEmpty()) {
            return;
        }
        DatabaseException failure = new DatabaseException(DatabaseError.CLOSED,
                "SQLite database " + file + " was closed before the queued task could run");
        for (Runnable runnable : abandoned) {
            if (runnable instanceof QueuedTask<?> task) {
                task.reject(failure);
            }
        }
    }

    private void ensureUsable() {
        Thread current = Thread.currentThread();
        boolean acceptedTask = current == acceptedTaskThread;
        if (closed || (closing && !acceptedTask && current != transactionOwner)) {
            throw closedException();
        }
    }

    private DatabaseException closedException() {
        return new DatabaseException(DatabaseError.CLOSED, "SQLite database " + file + " is closed");
    }

    private void requestShutdown() {
        synchronized (submissionLock) {
            if (!closing) {
                closing = true;
                pending.offer(STOP);
            }
        }
    }

    private boolean rollback(Throwable failure) {
        try {
            connection.rollback();
            return true;
        } catch (SQLException | RuntimeException e) {
            failure.addSuppressed(e);
            return false;
        }
    }

    private void finishTransaction(Throwable failure, boolean restore) {
        if (!restore) {
            // SQLite commits when auto-commit is turned back on, so a failed rollback must not restore it.
            poison(failure);
            return;
        }
        try {
            connection.setAutoCommit(true);
        } catch (SQLException | RuntimeException e) {
            if (failure == null) {
                LOGGER.warn("Failed to restore auto-commit for SQLite database {}; closing the handle", file, e);
            } else {
                failure.addSuppressed(e);
            }
            poison(e);
        }
    }

    private void poison(Throwable failure) {
        requestShutdown();
        try {
            synchronized (connectionLock) {
                connection.close();
            }
        } catch (SQLException | RuntimeException e) {
            failure.addSuppressed(e);
        } finally {
            closed = true;
        }
    }

    private DatabaseException translate(String action, SQLException cause) {
        return DatabaseException.sql(action + " for SQLite database " + file, cause);
    }

    /**
     * Queued operation together with the future that reports its outcome.
     *
     * @param <T> type of the value produced by the operation
     */
    private final class QueuedTask<T> implements Runnable {

        private final Supplier<T> operation;
        private final CompletableFuture<T> future;

        private QueuedTask(Supplier<T> operation, CompletableFuture<T> future) {
            this.operation = operation;
            this.future = future;
        }

        /**
         * Runs the queued operation on the worker thread and completes the associated future.
         */
        @Override
        public void run() {
            if (future.isDone()) {
                return;
            }
            T result = null;
            Throwable failure = null;
            acceptedTaskThread = Thread.currentThread();
            try {
                result = operation.get();
            } catch (RuntimeException | Error e) {
                failure = e;
            } finally {
                acceptedTaskThread = null;
            }
            // Completion may run user continuations inline on this worker; they are not accepted work.
            if (failure != null) {
                future.completeExceptionally(failure);
            } else {
                future.complete(result);
            }
        }

        private void reject(Throwable failure) {
            future.completeExceptionally(failure);
        }
    }

    /**
     * JDBC action performed on a prepared statement with bound parameters.
     *
     * @param <T> type of the value produced by the action
     */
    @FunctionalInterface
    private interface StatementAction<T> {

        /**
         * Runs the action against an already bound statement.
         *
         * @param statement statement prepared for the bound parameters
         * @return value produced by the action
         * @throws SQLException if the JDBC operation fails
         */
        T run(PreparedStatement statement) throws SQLException;
    }
}
