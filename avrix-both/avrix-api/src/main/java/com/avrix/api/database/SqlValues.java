package com.avrix.api.database;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Reads the first column of a result row as one of the supported scalar types.
 */
final class SqlValues {

    private SqlValues() {
    }

    /**
     * Reads the first column of the current row as the requested type.
     * A SQL NULL yields null. Numeric columns can be read as any numeric type, so a small integer
     * can be read as {@code Integer.class} or as {@code Long.class}.
     *
     * @param row  result set positioned at the row to read
     * @param type requested scalar type, either a wrapper type or one of {@code int}, {@code long},
     *             {@code double} and {@code boolean}
     * @param <T>  type of the returned value
     * @return column value, or null when the column is SQL NULL
     * @throws SQLException             if reading the column fails
     * @throws IllegalArgumentException if {@code type} is not a supported scalar type
     * @throws NullPointerException     if {@code row} or {@code type} is null
     */
    static <T> T read(ResultSet row, Class<T> type) throws SQLException {
        Objects.requireNonNull(row, "row");
        Objects.requireNonNull(type, "type");
        if (type == String.class) {
            return convert(row, row.getString(1));
        }
        if (type == byte[].class) {
            return convert(row, row.getBytes(1));
        }
        if (type == Integer.class || type == int.class) {
            return convert(row, row.getInt(1));
        }
        if (type == Long.class || type == long.class) {
            return convert(row, row.getLong(1));
        }
        if (type == Double.class || type == double.class) {
            return convert(row, row.getDouble(1));
        }
        if (type == Boolean.class || type == boolean.class) {
            return convert(row, row.getBoolean(1));
        }
        throw new IllegalArgumentException("Unsupported query value type " + type.getName()
                + "; use String, byte[], Integer, Long, Double or Boolean");
    }

    @SuppressWarnings("unchecked")
    private static <T> T convert(ResultSet row, Object value) throws SQLException {
        return row.wasNull() ? null : (T) value;
    }
}
