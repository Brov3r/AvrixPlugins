package com.avrix.api.database;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Runs a unit of work inside a database transaction.
 *
 * <p>The callback receives the JDBC connection owned by the database. It must not close, commit or
 * roll back that connection, change its auto-commit mode, or keep a reference to it after the call
 * returns. Synchronous database calls on the same handle are allowed from inside the callback.</p>
 *
 * @param <T> type of the value produced by the work
 */
@FunctionalInterface
public interface SqlWork<T> {

    /**
     * Runs the work using the provided transaction connection.
     *
     * @param connection transaction connection owned by the database
     * @return value passed back to the caller, which may be null
     * @throws SQLException if a JDBC operation fails, which rolls the transaction back
     */
    T run(Connection connection) throws SQLException;
}
