package com.avrix.api.database;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Non-owning facade over the game database of a save or over {@code players.db}.
 *
 * <p>Every call is delegated to one shared {@link SqliteDatabase} handle, so synchronous calls
 * serialize on its connection and asynchronous calls use the same bounded FIFO worker queue. The
 * facade cannot close the handle, read it or start migrations: ownership stays with the code that
 * opened the database.</p>
 *
 * <p>SQL is executed directly against the game database. Reads bypass the caches of the game and
 * writes are not saved by the game, so the owner of the handle stays responsible for consistency
 * and for saving. Transaction control must go through this API: statements must not issue
 * {@code BEGIN}, {@code COMMIT}, {@code ROLLBACK} or {@code SAVEPOINT}.</p>
 */
public final class GameDatabase {

    private static final String SELECT_ACCOUNT = "SELECT w.id, w.username, w.displayName, w.steamid,"
            + " w.role, r.name AS role_name FROM whitelist w LEFT JOIN role r ON r.id=w.role"
            + " WHERE w.world=? AND w.username=?";

    private static final String SELECT_ACCOUNTS_BY_STEAM_ID = "SELECT w.id, w.username, w.displayName,"
            + " w.steamid, w.role, r.name AS role_name FROM whitelist w"
            + " LEFT JOIN role r ON r.id=w.role WHERE w.world=? AND w.steamid=? ORDER BY w.id";

    private static final String EXISTS_ACCOUNT =
            "SELECT 1 FROM whitelist w WHERE w.world=? AND w.username=? LIMIT 1";

    private final SqliteDatabase handle;
    private final Supplier<String> world;

    /**
     * Creates a facade for an existing handle.
     *
     * @param handle handle that owns the connection
     * @param world  supplier of the world name used by the account lookups, or null when this
     *               facade points at {@code players.db}
     * @throws NullPointerException if {@code handle} is null
     */
    GameDatabase(SqliteDatabase handle, Supplier<String> world) {
        this.handle = Objects.requireNonNull(handle, "handle");
        this.world = world;
    }

    /**
     * Reports whether the underlying handle still accepts work.
     *
     * @return true when the database handle is open
     */
    public boolean isOpen() {
        return handle.isOpen();
    }

    /**
     * Executes a data definition or data manipulation statement and reports the affected row count.
     *
     * @param sql        statement to execute
     * @param parameters values bound to the statement placeholders, in order
     * @return the number of rows changed by the statement
     * @throws NullPointerException if {@code sql} is null
     * @throws DatabaseException    if the handle is closed or the statement fails
     */
    public int execute(String sql, Object... parameters) {
        return handle.execute(sql, parameters);
    }

    /**
     * Executes a query and eagerly maps every row with the given mapper.
     *
     * @param sql        query to execute
     * @param mapper     mapper called once per row while the result set is open
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value produced for a row
     * @return an unmodifiable list of mapped rows in result order
     * @throws NullPointerException if {@code sql} or {@code mapper} is null
     * @throws DatabaseException    if the handle is closed or the query fails
     */
    public <T> List<T> query(String sql, RowMapper<T> mapper, Object... parameters) {
        return handle.query(sql, mapper, parameters);
    }

    /**
     * Executes a query and maps at most one row.
     *
     * @param sql        query to execute
     * @param mapper     mapper called once for the first row while the result set is open
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value produced for the row
     * @return the mapped first row, or an empty optional when the query returns no row or maps it
     *         to null
     * @throws NullPointerException if {@code sql} or {@code mapper} is null
     * @throws DatabaseException    if the handle is closed, the query fails or returns more than
     *                              one row
     */
    public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... parameters) {
        return handle.queryOne(sql, mapper, parameters);
    }

    /**
     * Executes a query and reads at most one value of the given type from the first column.
     *
     * @param sql        query to execute
     * @param type       required scalar type of the returned value
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value read from the first column
     * @return the first column of the first row, or an empty optional when the query returns no row
     *         or the column holds SQL null
     * @throws NullPointerException     if {@code sql} or {@code type} is null
     * @throws IllegalArgumentException if {@code type} is not a supported scalar type
     * @throws DatabaseException        if the handle is closed, the query fails or returns more
     *                                  than one row
     */
    public <T> Optional<T> queryValue(String sql, Class<T> type, Object... parameters) {
        return handle.queryValue(sql, type, parameters);
    }

    /**
     * Reports whether a query returns at least one row.
     *
     * @param sql        query to execute
     * @param parameters values bound to the query placeholders, in order
     * @return true when the query returns at least one row, false otherwise
     * @throws NullPointerException if {@code sql} is null
     * @throws DatabaseException    if the handle is closed or the query fails
     */
    public boolean exists(String sql, Object... parameters) {
        return handle.exists(sql, parameters);
    }

    /**
     * Submits a statement that runs as one auto-commit operation on the worker thread.
     *
     * @param sql        statement to execute
     * @param parameters values bound to the statement placeholders, in order
     * @return future completed with the number of rows changed by the statement
     * @throws NullPointerException if {@code sql} is null
     */
    public CompletableFuture<Integer> executeAsync(String sql, Object... parameters) {
        return handle.executeAsync(sql, parameters);
    }

    /**
     * Submits a query that maps every row on the worker thread.
     *
     * @param sql        query to execute
     * @param mapper     mapper called once per row while the result set is open
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value produced for a row
     * @return future completed with an unmodifiable list of mapped rows in result order
     * @throws NullPointerException if {@code sql} or {@code mapper} is null
     */
    public <T> CompletableFuture<List<T>> queryAsync(String sql, RowMapper<T> mapper, Object... parameters) {
        return handle.queryAsync(sql, mapper, parameters);
    }

    /**
     * Submits a query that maps at most one row on the worker thread.
     *
     * @param sql        query to execute
     * @param mapper     mapper called once for the first row while the result set is open
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value produced for the row
     * @return future completed with the mapped first row, or with an empty optional when the query
     *         returns no row or maps it to null
     * @throws NullPointerException if {@code sql} or {@code mapper} is null
     */
    public <T> CompletableFuture<Optional<T>> queryOneAsync(String sql, RowMapper<T> mapper,
            Object... parameters) {
        return handle.queryOneAsync(sql, mapper, parameters);
    }

    /**
     * Submits a query that reads at most one value of the given type on the worker thread.
     *
     * @param sql        query to execute
     * @param type       required scalar type of the returned value
     * @param parameters values bound to the query placeholders, in order
     * @param <T>        type of the value read from the first column
     * @return future completed with the first column of the first row, or with an empty optional
     *         when the query returns no row or the column holds SQL null
     * @throws NullPointerException     if {@code sql} or {@code type} is null
     * @throws IllegalArgumentException if {@code type} is not a supported scalar type
     */
    public <T> CompletableFuture<Optional<T>> queryValueAsync(String sql, Class<T> type,
            Object... parameters) {
        return handle.queryValueAsync(sql, type, parameters);
    }

    /**
     * Submits a check whether a query returns at least one row.
     *
     * @param sql        query to execute
     * @param parameters values bound to the query placeholders, in order
     * @return future completed with true when the query returns at least one row
     * @throws NullPointerException if {@code sql} is null
     */
    public CompletableFuture<Boolean> existsAsync(String sql, Object... parameters) {
        return handle.existsAsync(sql, parameters);
    }

    /**
     * Executes one prepared statement for every row inside one transaction.
     *
     * @param sql    statement to prepare once for every row
     * @param rows   rows to bind, executed in iteration order
     * @param mapper mapper that produces the parameters of one row
     * @param <T>    type of the row element
     * @return one update count per row, in row order
     * @throws NullPointerException     if {@code sql}, {@code rows} or {@code mapper} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     * @throws DatabaseException        if the handle is closed or a row fails
     */
    public <T> int[] batch(String sql, Collection<T> rows, Function<? super T, Object[]> mapper) {
        return handle.batch(sql, rows, mapper);
    }

    /**
     * Executes one prepared statement for every parameter row inside one transaction.
     *
     * @param sql  statement to prepare once for every row
     * @param rows parameter rows to bind, executed in iteration order
     * @return one update count per row, in row order
     * @throws NullPointerException     if {@code sql} or {@code rows} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     * @throws DatabaseException        if the handle is closed or a row fails
     */
    public int[] batch(String sql, Collection<Object[]> rows) {
        return handle.batch(sql, rows);
    }

    /**
     * Submits a batch that runs in one transaction on the worker thread.
     *
     * @param sql    statement to prepare once for every row
     * @param rows   rows to bind, executed in iteration order
     * @param mapper mapper that produces the parameters of one row
     * @param <T>    type of the row element
     * @return future completed with one update count per row, in row order
     * @throws NullPointerException     if {@code sql}, {@code rows} or {@code mapper} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     */
    public <T> CompletableFuture<int[]> batchAsync(String sql, Collection<T> rows,
            Function<? super T, Object[]> mapper) {
        return handle.batchAsync(sql, rows, mapper);
    }

    /**
     * Submits a batch of parameter rows that runs in one transaction on the worker thread.
     *
     * @param sql  statement to prepare once for every row
     * @param rows parameter rows to bind, executed in iteration order
     * @return future completed with one update count per row, in row order
     * @throws NullPointerException     if {@code sql} or {@code rows} is null
     * @throws IllegalArgumentException if the batch contains more than 4096 rows
     */
    public CompletableFuture<int[]> batchAsync(String sql, Collection<Object[]> rows) {
        return handle.batchAsync(sql, rows);
    }

    /**
     * Runs work inside one transaction on the calling thread.
     *
     * @param work transaction body to run
     * @param <T>  type of the value produced by the work
     * @return value returned by the work
     * @throws NullPointerException  if {@code work} is null
     * @throws IllegalStateException if a transaction is already active on the calling thread
     * @throws DatabaseException     if the handle is closed or a JDBC operation fails
     */
    public <T> T transaction(SqlWork<T> work) {
        return handle.transaction(work);
    }

    /**
     * Submits work that runs as one transaction on the bounded worker queue.
     *
     * @param work transaction body to run on the worker thread
     * @param <T>  type of the value produced by the work
     * @return future completed when the queued transaction finishes or fails
     * @throws NullPointerException if {@code work} is null
     */
    public <T> CompletableFuture<T> submit(SqlWork<T> work) {
        return handle.submit(work);
    }

    /**
     * Runs work inside one transaction with a {@link SqlSession} view of the connection.
     *
     * @param work transaction body to run against the session
     * @param <T>  type of the value produced by the work
     * @return value returned by the work
     * @throws NullPointerException  if {@code work} is null
     * @throws IllegalStateException if a transaction is already active on the calling thread
     * @throws DatabaseException     if the handle is closed or a JDBC operation fails
     */
    public <T> T inTransaction(Function<SqlSession, T> work) {
        return handle.inTransaction(work);
    }

    /**
     * Submits work that runs as one transaction with a {@link SqlSession} view on the worker thread.
     *
     * @param work transaction body to run against the session
     * @param <T>  type of the value produced by the work
     * @return future completed when the queued transaction finishes or fails
     * @throws NullPointerException if {@code work} is null
     */
    public <T> CompletableFuture<T> transactionAsync(Function<SqlSession, T> work) {
        return handle.transactionAsync(work);
    }

    /**
     * Finds the whitelist account of one player in the current world.
     * This server-side lookup reads the Build 42 whitelist and role tables directly, so changes made
     * through it are not written back to {@code players.db}.
     *
     * @param username exact login name to look up
     * @return future completed with the matching account, or with an empty optional when the player
     *         is not whitelisted in the current world
     * @throws IllegalArgumentException if {@code username} is null or blank
     */
    public CompletableFuture<Optional<GameAccount>> findAccountAsync(String username) {
        requireLookup(username, "username");
        String worldName = currentWorld();
        if (worldName == null) {
            return unavailableWorld();
        }
        return handle.queryOneAsync(SELECT_ACCOUNT, GameDatabase::mapAccount, worldName, username);
    }

    /**
     * Finds the whitelist accounts of one Steam identifier in the current world.
     * This server-side lookup reads the Build 42 whitelist and role tables directly, so changes made
     * through it are not written back to {@code players.db}.
     *
     * @param steamId exact Steam identifier to look up
     * @return future completed with the matching accounts ordered by row identifier, possibly empty
     * @throws IllegalArgumentException if {@code steamId} is null or blank
     */
    public CompletableFuture<List<GameAccount>> findAccountsBySteamIdAsync(String steamId) {
        requireLookup(steamId, "steamId");
        String worldName = currentWorld();
        if (worldName == null) {
            return unavailableWorld();
        }
        return handle.queryAsync(SELECT_ACCOUNTS_BY_STEAM_ID, GameDatabase::mapAccount, worldName, steamId);
    }

    /**
     * Reports whether one player is whitelisted in the current world.
     * This server-side check reads the Build 42 whitelist table directly and never counts rows.
     *
     * @param username exact login name to check
     * @return future completed with true when the player is whitelisted in the current world
     * @throws IllegalArgumentException if {@code username} is null or blank
     */
    public CompletableFuture<Boolean> accountExistsAsync(String username) {
        requireLookup(username, "username");
        String worldName = currentWorld();
        if (worldName == null) {
            return unavailableWorld();
        }
        return handle.existsAsync(EXISTS_ACCOUNT, worldName, username);
    }

    private String currentWorld() {
        Supplier<String> supplier = world;
        if (supplier == null) {
            return null;
        }
        String value = supplier.get();
        return value == null || value.isBlank() ? null : value;
    }

    private static <T> CompletableFuture<T> unavailableWorld() {
        return CompletableFuture.failedFuture(new DatabaseException(DatabaseError.UNAVAILABLE,
                "Account lookup needs a world name, but this database facade does not provide one"));
    }

    private static void requireLookup(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be null or blank");
        }
    }

    private static GameAccount mapAccount(ResultSet row) throws SQLException {
        return new GameAccount(
                row.getLong("id"),
                row.getString("username"),
                row.getString("displayName"),
                row.getString("steamid"),
                row.getInt("role"),
                row.getString("role_name"));
    }
}
