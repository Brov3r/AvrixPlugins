package com.avrix.api.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BorrowedConnectionTest {
    private static final String CREATE_ASSETS =
            "CREATE TABLE assets (id INTEGER PRIMARY KEY, label TEXT NOT NULL, note TEXT)";

    @TempDir
    Path directory;

    @Test
    void keepsBorrowedConnectionUsableAfterFailureAndCallerRollback() throws SQLException {
        Path file = directory.resolve("borrowed.db");
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            database.execute(CREATE_ASSETS);
            database.execute("INSERT INTO assets (id, label, note) VALUES (?, ?, ?)", 1, "kept", "initial");
        }

        try (Connection connection = DatabaseRuntime.openExisting(file, 2_000)) {
            connection.setAutoCommit(false);

            assertThat(DatabaseRuntime.executeUpdate(connection,
                    "INSERT INTO assets (id, label, note) VALUES (?, ?, ?)", 2, "added", null))
                    .isEqualTo(1);
            assertThat(DatabaseRuntime.executeUpdate(connection,
                    "UPDATE assets SET note = ? WHERE id = ?", "changed", 1))
                    .isEqualTo(1);

            assertThrows(SQLException.class, () -> DatabaseRuntime.executeUpdate(connection,
                    "INSERT INTO assets (id, label, note) VALUES (?, ?, ?)", 1, "duplicate", null));

            assertThat(DatabaseRuntime.executeUpdate(connection,
                    "UPDATE assets SET label = ? WHERE id = ?", "still-usable", 2))
                    .isEqualTo(1);

            connection.rollback();
        }

        try (SqliteDatabase reopened = SqliteDatabase.open(file)) {
            assertThat(reopened.query("SELECT label FROM assets ORDER BY id",
                    row -> row.getString(1))).containsExactly("kept");
            assertThat(reopened.queryValue("SELECT note FROM assets WHERE id = 1", String.class))
                    .contains("initial");
        }
    }
}
