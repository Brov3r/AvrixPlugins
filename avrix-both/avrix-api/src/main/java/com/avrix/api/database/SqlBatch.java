package com.avrix.api.database;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * Shared implementation of the batch operations of {@link SqliteDatabase}.
 *
 * <p>The helper validates arguments, snapshots mapped parameters and writes a batch with one
 * prepared statement, while the owning handle provides the connection lock, the transaction and the
 * bounded worker queue.</p>
 */
final class SqlBatch {

    private static final int MAX_ROWS = 4096;
    private static final int CHUNK_SIZE = 256;

    /**
     * Prevents instantiation of the static batch helper.
     */
    private SqlBatch() {
    }

    /**
     * Runs a batch on the calling thread.
     * The batch joins the transaction of the calling thread when there is one and otherwise opens
     * exactly one transaction for the whole batch.
     *
     * @param database handle that owns the connection
     * @param sql      statement to prepare once for every row
     * @param rows     rows to bind, executed in iteration order
     * @param mapper   mapper that produces the parameters of one row
     * @param <T>      type of the row element
     * @return one update count per row, in row order
     * @throws NullPointerException     if {@code sql}, {@code rows} or {@code mapper} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     * @throws DatabaseException        if the handle is closed or the batch fails
     */
    static <T> int[] execute(SqliteDatabase database, String sql, Collection<T> rows,
            Function<? super T, Object[]> mapper) {
        validate(sql, rows, mapper);
        List<Object[]> parameters = snapshotRows(rows, mapper);
        if (database.ownsTransaction()) {
            return database.runBatch(sql, parameters);
        }
        return database.runBatchInTransaction(sql, parameters);
    }

    /**
     * Submits a batch to the worker queue of the owning handle.
     * Rows are validated and snapshotted on the calling thread, but a closed handle or a saturated
     * queue rejects the call before any row is mapped.
     *
     * @param database handle that owns the connection and the queue
     * @param sql      statement to prepare once for every row
     * @param rows     rows to bind, executed in iteration order
     * @param mapper   mapper that produces the parameters of one row
     * @param <T>      type of the row element
     * @return future completed with one update count per row, in row order
     * @throws NullPointerException     if {@code sql}, {@code rows} or {@code mapper} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     */
    static <T> CompletableFuture<int[]> executeAsync(SqliteDatabase database, String sql, Collection<T> rows,
            Function<? super T, Object[]> mapper) {
        validate(sql, rows, mapper);
        DatabaseException rejection = database.fastRejection();
        if (rejection != null) {
            return CompletableFuture.failedFuture(rejection);
        }
        List<Object[]> parameters = snapshotRows(rows, mapper);
        return database.enqueueBatch(sql, parameters);
    }

    private static <T> void validate(String sql, Collection<T> rows, Function<? super T, Object[]> mapper) {
        Objects.requireNonNull(sql, "sql");
        Objects.requireNonNull(rows, "rows");
        Objects.requireNonNull(mapper, "mapper");
        if (rows.size() > MAX_ROWS) {
            throw new IllegalArgumentException("A batch may contain at most " + MAX_ROWS
                    + " rows but was given " + rows.size());
        }
    }

    private static <T> List<Object[]> snapshotRows(Collection<T> rows, Function<? super T, Object[]> mapper) {
        List<Object[]> parameters = new ArrayList<>(rows.size());
        for (T row : rows) {
            parameters.add(SqliteDatabase.snapshot(mapper.apply(row)));
        }
        return parameters;
    }

    /**
     * Writes every row with one prepared statement in chunks of at most 256 rows.
     * All rows are checked against the parameter count before the first row is executed.
     *
     * @param file       database file reported in validation failures
     * @param connection connection that runs the batch
     * @param sql        statement to prepare once for every row
     * @param rows       parameter arrays in execution order
     * @return one update count per row, in row order
     * @throws SQLException      if preparing or executing the statement fails
     * @throws DatabaseException if a row binds the wrong number of parameters or the driver reports
     *                           a failed row without an exception
     */
    static int[] write(Path file, Connection connection, String sql, List<Object[]> rows) throws SQLException {
        if (rows.isEmpty()) {
            return new int[0];
        }
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            int parameterCount = statement.getParameterMetaData().getParameterCount();
            for (Object[] values : rows) {
                if (values == null || values.length != parameterCount) {
                    throw new DatabaseException(DatabaseError.SQL_ERROR, "Batch row for SQLite database " + file
                            + " must bind " + parameterCount + " parameters but bound "
                            + (values == null ? 0 : values.length));
                }
            }
            int[] counts = new int[rows.size()];
            int index = 0;
            while (index < rows.size()) {
                int end = Math.min(index + CHUNK_SIZE, rows.size());
                for (int row = index; row < end; row++) {
                    SqliteDatabase.bind(statement, rows.get(row));
                    statement.addBatch();
                }
                int[] chunk = statement.executeBatch();
                statement.clearBatch();
                if (chunk.length != end - index) {
                    throw new DatabaseException(DatabaseError.SQL_ERROR,
                            "Batch update counts for SQLite database " + file + " do not match the rows");
                }
                for (int offset = 0; offset < chunk.length; offset++) {
                    if (chunk[offset] == Statement.EXECUTE_FAILED) {
                        throw new DatabaseException(DatabaseError.SQL_ERROR, "Batch row " + (index + offset)
                                + " failed for SQLite database " + file);
                    }
                    counts[index + offset] = chunk[offset];
                }
                index = end;
            }
            return counts;
        }
    }
}
