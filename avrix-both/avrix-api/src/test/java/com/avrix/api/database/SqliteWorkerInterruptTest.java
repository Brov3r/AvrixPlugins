package com.avrix.api.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class SqliteWorkerInterruptTest {
    private static final String CREATE_NOTES = "CREATE TABLE notes (id INTEGER PRIMARY KEY, label TEXT)";
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void keepsWorkerAliveWhenCallbackLeavesInterruptFlagSet() throws Exception {
        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("interrupt.db"))) {
            database.execute(CREATE_NOTES);

            CompletableFuture<Integer> interrupted = database.submit(connection -> {
                Thread.currentThread().interrupt();
                return 1;
            });

            assertThat(interrupted.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);

            CompletableFuture<Integer> following = database.submit(connection -> {
                database.execute("INSERT INTO notes (label) VALUES (?)", "after-interrupt");
                return 2;
            });

            assertThat(following.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(2);
            assertThat(labels(database)).containsExactly("after-interrupt");
        }
    }

    private static List<String> labels(SqliteDatabase database) {
        return database.query("SELECT label FROM notes ORDER BY id", resultSet -> resultSet.getString(1));
    }
}
