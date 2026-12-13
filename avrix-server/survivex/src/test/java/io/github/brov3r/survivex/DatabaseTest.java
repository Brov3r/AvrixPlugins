package io.github.brov3r.survivex;

import com.avrix.api.database.SqliteDatabase;
import org.junit.jupiter.api.AfterEach;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Base class for tests that open temporary SQLite databases.
 * <p>
 * Every handle created through {@link #open(Path)} is tracked and closed after the test, even when
 * an assertion fails. A test may close a handle earlier; closing an already closed handle during
 * teardown is harmless because {@link SqliteDatabase#close()} is idempotent.
 */
public abstract class DatabaseTest {

    private final List<SqliteDatabase> databases = new ArrayList<>();

    /**
     * Creates the base test instance.
     */
    protected DatabaseTest() {
    }

    /**
     * Opens a SQLite database that is closed automatically after the test.
     *
     * @param file database file to open
     * @return open handle tracked by this test
     * @throws NullPointerException  if {@code file} is null
     * @throws IllegalStateException if the database cannot be opened or configured
     */
    protected final SqliteDatabase open(Path file) {
        SqliteDatabase database = SqliteDatabase.open(file);
        databases.add(database);
        return database;
    }

    /**
     * Closes every tracked handle in reverse order of creation.
     */
    @AfterEach
    void closeDatabases() {
        for (int index = databases.size() - 1; index >= 0; index--) {
            databases.get(index).close();
        }
        databases.clear();
    }
}
