package com.avrix.api.database;

import java.sql.SQLException;
import java.util.Objects;

/**
 * Unchecked database failure that carries a {@link DatabaseError} category.
 *
 * <p>The category lets callers react to a failure without parsing the message, for example to retry
 * a {@link DatabaseError#BUSY} operation or to reject invalid input reported as
 * {@link DatabaseError#CONSTRAINT}. The original {@link SQLException} stays available as the
 * cause.</p>
 */
public final class DatabaseException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    private static final int RESULT_CODE_MASK = 0xFF;
    private static final int SQLITE_BUSY = 5;
    private static final int SQLITE_LOCKED = 6;
    private static final int SQLITE_CANTOPEN = 14;
    private static final int SQLITE_CONSTRAINT = 19;

    private final DatabaseError error;

    /**
     * Creates an exception without a cause.
     *
     * @param error   failure category to report
     * @param message description of the failed operation
     * @throws NullPointerException if {@code error} is null
     */
    DatabaseException(DatabaseError error, String message) {
        super(message);
        this.error = Objects.requireNonNull(error, "error");
    }

    /**
     * Creates an exception with a cause.
     *
     * @param error   failure category to report
     * @param message description of the failed operation
     * @param cause   failure that triggered this exception
     * @throws NullPointerException if {@code error} is null
     */
    DatabaseException(DatabaseError error, String message, Throwable cause) {
        super(message, cause);
        this.error = Objects.requireNonNull(error, "error");
    }

    /**
     * Returns the failure category.
     *
     * @return failure category, never null
     */
    public DatabaseError error() {
        return error;
    }

    /**
     * Wraps a JDBC failure and derives its category from the primary SQLite result code.
     *
     * @param message description of the failed operation
     * @param cause   JDBC failure to wrap
     * @return exception with a category mapped from the result code of the cause
     */
    static DatabaseException sql(String message, SQLException cause) {
        return new DatabaseException(map(cause), message, cause);
    }

    private static DatabaseError map(SQLException cause) {
        // Extended result codes keep the primary code in the low byte, for example 2067 is a unique violation.
        int code = cause.getErrorCode() & RESULT_CODE_MASK;
        return switch (code) {
            case SQLITE_BUSY, SQLITE_LOCKED -> DatabaseError.BUSY;
            case SQLITE_CANTOPEN -> DatabaseError.UNAVAILABLE;
            case SQLITE_CONSTRAINT -> DatabaseError.CONSTRAINT;
            default -> DatabaseError.SQL_ERROR;
        };
    }
}
