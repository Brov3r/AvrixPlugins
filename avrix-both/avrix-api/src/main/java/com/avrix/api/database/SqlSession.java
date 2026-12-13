package com.avrix.api.database;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Transaction-scoped facade over a {@link SqliteDatabase} handle.
 *
 * <p>A session is created for one transaction body and is bound to the thread that runs that body.
 * Its methods use the connection and the transaction of the owning handle, so they observe changes
 * that are not committed yet. The facade never closes, commits or rolls back anything: the outcome
 * of the transaction is decided by the code that owns it.</p>
 *
 * <p>A session is valid only while its transaction body runs. Using it after the body returned or
 * from another thread fails with {@link IllegalStateException}, so a leaked reference cannot run
 * statements outside its transaction.</p>
 */
public final class SqlSession {

    private final Thread owner;
    private volatile SqliteDatabase database;

    private SqlSession(SqliteDatabase database, Thread owner) {
        this.database = database;
        this.owner = owner;
    }

    /**
     * Runs the given work with a session bound to the calling thread and to the given handle.
     * The session is invalidated when the work returns or throws. This method starts, commits and
     * rolls back nothing by itself.
     *
     * @param database handle that backs the session
     * @param work     work to run with the session
     * @param <T>      type of the value produced by the work
     * @return value returned by the work
     * @throws NullPointerException if {@code database} or {@code work} is null
     * @throws DatabaseException    if a session method reports a database failure
     */
    static <T> T run(SqliteDatabase database, Function<SqlSession, T> work) {
        Objects.requireNonNull(database, "database");
        Objects.requireNonNull(work, "work");
        SqlSession session = new SqlSession(database, Thread.currentThread());
        try {
            return work.apply(session);
        } finally {
            session.invalidate();
        }
    }

    /**
     * Executes a data definition or data manipulation statement and reports the affected row count.
     *
     * @param sql        statement to execute
     * @param parameters values bound to the statement placeholders, in order
     * @return the number of rows changed by the statement
     * @throws NullPointerException  if {@code sql} is null
     * @throws IllegalStateException if the session is no longer active or is used from another thread
     * @throws DatabaseException     if the statement fails
     */
    public int execute(String sql, Object... parameters) {
        return handle().execute(sql, parameters);
    }

    /**
     * Executes a query and eagerly maps every row with the given mapper.
     *
     * @param sql        query to execute
     * @param mapper     mapper called once per row while the result set is open
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value produced for a row
     * @return an unmodifiable list of mapped rows in result order
     * @throws NullPointerException  if {@code sql} or {@code mapper} is null
     * @throws IllegalStateException if the session is no longer active or is used from another thread
     * @throws DatabaseException     if the query fails
     */
    public <T> List<T> query(String sql, RowMapper<T> mapper, Object... parameters) {
        return handle().query(sql, mapper, parameters);
    }

    /**
     * Executes a query and maps at most one row.
     *
     * @param sql        query to execute
     * @param mapper     mapper called for the single returned row
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value produced for a row
     * @return the mapped row, or an empty optional when the query returns no row or maps it to null
     * @throws NullPointerException  if {@code sql} or {@code mapper} is null
     * @throws IllegalStateException if the session is no longer active or is used from another thread
     * @throws DatabaseException     if the query fails or returns more than one row
     */
    public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... parameters) {
        return handle().queryOne(sql, mapper, parameters);
    }

    /**
     * Executes a query and reads the first column of at most one row as the given type.
     *
     * @param sql        query to execute
     * @param type       scalar type of the expected column, such as {@code String.class} or
     *                   {@code Long.class}
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the returned value
     * @return the column value, or an empty optional when the query returns no row or the column
     * is SQL NULL
     * @throws NullPointerException     if {@code sql} or {@code type} is null
     * @throws IllegalArgumentException if {@code type} is not a supported scalar type
     * @throws IllegalStateException    if the session is no longer active or is used from another
     *                                  thread
     * @throws DatabaseException        if the query fails or returns more than one row
     */
    public <T> Optional<T> queryValue(String sql, Class<T> type, Object... parameters) {
        return handle().queryValue(sql, type, parameters);
    }

    /**
     * Checks whether a query returns at least one row.
     *
     * @param sql        query to execute
     * @param parameters values bound to the query placeholders, in order
     * @return true when the query returns a row, false when the result is empty
     * @throws NullPointerException  if {@code sql} is null
     * @throws IllegalStateException if the session is no longer active or is used from another thread
     * @throws DatabaseException     if the query fails
     */
    public boolean exists(String sql, Object... parameters) {
        return handle().exists(sql, parameters);
    }

    /**
     * Executes one prepared statement for every row of a batch inside this session's transaction.
     * The statement is prepared once, rows are executed in chunks without intermediate commits and
     * the batch may not contain more than 4096 rows. The batch runs under a JDBC savepoint: a failure
     * caught inside the transaction rolls back only this batch and the callback may continue, while an
     * uncaught failure still rolls back the whole owning transaction.
     *
     * @param sql    statement to prepare once for every row
     * @param rows   rows to bind, executed in iteration order
     * @param mapper mapper that produces the parameters of one row
     * @param <T>    type of the row element
     * @return one update count per row, in row order
     * @throws NullPointerException     if {@code sql}, {@code rows} or {@code mapper} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     * @throws IllegalStateException    if the session is no longer active or is used from another
     *                                  thread
     * @throws DatabaseException        if the batch fails
     */
    public <T> int[] batch(String sql, Collection<T> rows, Function<? super T, Object[]> mapper) {
        return handle().batch(sql, rows, mapper);
    }

    /**
     * Executes one prepared statement for every parameter array inside this session's transaction.
     * Each element of {@code rows} is the parameter array of one execution; the savepoint and
     * transaction rules are the same as for {@link #batch(String, Collection, Function)}.
     *
     * @param sql  statement to prepare once for every row
     * @param rows parameter arrays executed in iteration order
     * @return one update count per row, in row order
     * @throws NullPointerException     if {@code sql} or {@code rows} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     * @throws IllegalStateException    if the session is no longer active or is used from another
     *                                  thread
     * @throws DatabaseException        if the batch fails
     */
    public int[] batch(String sql, Collection<Object[]> rows) {
        return handle().batch(sql, rows);
    }

    private SqliteDatabase handle() {
        SqliteDatabase current = database;
        if (current == null) {
            throw new IllegalStateException(
                    "SQLite session is no longer active because its transaction has finished");
        }
        Thread thread = Thread.currentThread();
        if (thread != owner) {
            throw new IllegalStateException("SQLite session belongs to thread " + owner.getName()
                    + " and must not be used from thread " + thread.getName());
        }
        return current;
    }

    private void invalidate() {
        database = null;
    }
}
