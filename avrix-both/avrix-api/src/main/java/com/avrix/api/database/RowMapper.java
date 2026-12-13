package com.avrix.api.database;

import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Maps the current row of a query result to a value.
 * Implementations are called eagerly for every row on the thread that executes the query.
 *
 * @param <T> type of the value produced for a row
 */
@FunctionalInterface
public interface RowMapper<T> {

    /**
     * Maps the current row and returns the result.
     * The mapper may only read the current row and must not advance, close or retain the result set.
     *
     * @param row result set positioned at the row to map
     * @return mapped value, which may be null
     * @throws SQLException if reading a column fails
     */
    T map(ResultSet row) throws SQLException;
}
