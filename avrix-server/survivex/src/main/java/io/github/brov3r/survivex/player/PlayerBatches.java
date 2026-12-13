package io.github.brov3r.survivex.player;

import com.avrix.api.database.SqlSession;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Executes batch writes that may contain more rows than one database batch accepts.
 * <p>
 * A batch call accepts at most {@value #MAX_ROWS} rows. Larger inputs are snapshotted and written
 * in chunks, and every chunk joins the transaction of the supplied session, so the caller keeps a
 * single all-or-nothing unit of work.
 */
final class PlayerBatches {

    private static final int MAX_ROWS = 4096;

    /**
     * Prevents instantiation of the batching helper.
     *
     * @throws UnsupportedOperationException always
     */
    private PlayerBatches() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Writes the rows with one or more batch calls on the supplied session.
     * <p>
     * Inputs that fit the batch limit are passed through unchanged. Larger inputs are copied to an
     * immutable list and written as consecutive chunks of at most {@value #MAX_ROWS} rows.
     *
     * @param session session whose current transaction receives the writes
     * @param sql     statement executed for every chunk
     * @param rows    rows to write
     * @param mapper  maps a row to its positional statement parameters
     * @param <T>     type of the written rows
     * @throws NullPointerException if {@code session}, {@code sql}, {@code rows} or {@code mapper} is {@code null}
     */
    static <T> void write(SqlSession session, String sql, Collection<T> rows,
                          Function<T, Object[]> mapper) {
        Objects.requireNonNull(session, "Session cannot be null");
        Objects.requireNonNull(sql, "SQL cannot be null");
        Objects.requireNonNull(rows, "Rows cannot be null");
        Objects.requireNonNull(mapper, "Mapper cannot be null");
        if (rows.size() <= MAX_ROWS) {
            session.batch(sql, rows, mapper);
            return;
        }
        List<T> snapshot = List.copyOf(rows);
        for (int from = 0; from < snapshot.size(); from += MAX_ROWS) {
            int to = Math.min(from + MAX_ROWS, snapshot.size());
            session.batch(sql, snapshot.subList(from, to), mapper);
        }
    }
}
