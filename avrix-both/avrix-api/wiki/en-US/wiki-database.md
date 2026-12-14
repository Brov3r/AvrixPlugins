[Home](../wiki-language.md) > [Documentation](wiki-main.md) > Database API

# 🗄️ Database API

`SqliteDatabase` (Avrix API `1.7.0+`) keeps plugin data in one SQLite file. Managed access through `Databases`
keeps one shared handle per file and reuses it between opens. The owning plugin calls
`Databases.closeAll(pluginData)` in its own `onShutdown`; `Databases.shutdown()` is only the global Avrix API
lifecycle fallback. Manual `SqliteDatabase.open(Path)` still works exactly as before and leaves ownership and
closing to the plugin. The database types are in `com.avrix.api.database`. Synchronous calls are serialized on
one connection; queued work runs on a single bounded FIFO worker thread.

---

### 🚀 Quick start: managed databases

`Databases.open(pluginData, "economy")` resolves `economy.db` inside the plugin data directory and requires
Avrix Loader `2.7.0` or newer (`PluginData.getDataDirectory()`). Declare `avrix-loader: ">=2.7.0"` in
`metadata.yml`. Keep one long-lived handle per file in a field and close the plugin's databases with
`Databases.closeAll(pluginData)` after producers stopped. The same plugin and options always get the same open
instance; a second plugin or other options for the same file fail with `IllegalStateException`.

```java
package com.example.economy;

import com.avrix.api.database.DatabaseOptions;
import com.avrix.api.database.Databases;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;

public final class EconomyPlugin implements Plugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(EconomyPlugin.class);

    private PluginData pluginData;
    private SqliteDatabase database;

    @Override
    public void onInitialize(PluginData data) {
        pluginData = data;
        try {
            DatabaseOptions options = DatabaseOptions.builder()
                    .queueCapacity(128)
                    .busyTimeout(Duration.ofSeconds(2))
                    .build();
            database = Databases.open(data, "economy", options);
            database.execute("CREATE TABLE IF NOT EXISTS balances ("
                    + "player TEXT PRIMARY KEY, amount INTEGER NOT NULL)");
        } catch (IllegalStateException exception) {
            LOGGER.error("Could not open the economy database", exception);
            if (database != null) {
                database.close();
                database = null;
            }
            pluginData = null;
        }
    }

    @Override
    public void onShutdown() {
        if (pluginData != null) {
            Databases.closeAll(pluginData);
            pluginData = null;
            database = null;
        }
    }
}
```

The name must be a safe ASCII base name of letters, digits, underscores and hyphens with an optional `.db`
suffix; the suffix is added when missing and compared ignoring case, so `economy` and `economy.DB` are the same
file. Invalid names such as path fragments are rejected before the data directory is touched. A missing data
directory, an old loader without `getDataDirectory()` or an unsafe symbolic link is reported as
`DatabaseError.UNAVAILABLE`.

Managed and manual files request write-ahead logging; when SQLite falls back to another journal mode, a warning
is logged and the handle stays usable. A managed handle may be closed directly, but it is shared: every caller
that reused the file loses it until a later `open` creates a new handle. Prefer `Databases.closeAll` and close a
managed handle directly only in recovery paths.

### 📂 Manual handles

There is no global requirement to use `Databases`: a plugin may own a `SqliteDatabase` directly. Manual `open`
creates a missing file, configures foreign keys, the busy timeout and write-ahead logging, and the plugin closes
the handle itself. The two approaches must not open the same file at the same time.

```java
Path file = pluginData.getDataDirectory()
        .orElseThrow(() -> new IllegalStateException("No plugin data directory"))
        .resolve("visits.db");
database = SqliteDatabase.open(file);
database.execute("CREATE TABLE IF NOT EXISTS visits ("
        + "id INTEGER PRIMARY KEY AUTOINCREMENT, player TEXT NOT NULL, visited_at INTEGER NOT NULL)");
```

`open(Path)` throws `DatabaseException` with `UNAVAILABLE` when the driver is missing, the file cannot be opened
or the connection cannot be configured. Manual handles have no registry: opening the same path twice creates two
writers.

### ✍️ Write rows with bound parameters

`execute` runs DDL or DML and returns the number of changed rows. Write `?` placeholders and pass values
separately: quotes, semicolons and `null` reach the database as data, not as SQL.

```java
int changed = database.execute(
        "INSERT INTO visits (player, visited_at) VALUES (?, ?)",
        player, System.currentTimeMillis());
if (changed != 1) {
    LOGGER.warn("Expected one visit row for {}, but {} rows changed", player, changed);
}
```

A `null` parameter becomes SQL `NULL`; a `null` parameter array means no parameters. Never build SQL from user
data. Synchronous calls share one connection: a call from another thread waits while a transaction is active,
and a call inside a transaction callback sees its uncommitted rows. SQL that controls transactions (`BEGIN`,
`COMMIT`, `ROLLBACK`, `SAVEPOINT`) must not be sent through `execute` or any other statement method; use the
transaction API instead.

### 📖 Read rows, values and existence

`query` runs a `SELECT`, calls the `RowMapper` for every row and returns an unmodifiable list in result order.
The mapper may read only the current row: do not advance, close or retain the result set. Use `queryOne` for a
single row (an empty optional when there is no row, `SQL_ERROR` when the query returns several), `queryValue`
for one scalar and `exists` for a presence check that counts a row with a `NULL` first column.

```java
Optional<Visit> latest = database.queryOne(
        "SELECT player, visited_at FROM visits ORDER BY visited_at DESC LIMIT 1",
        row -> new Visit(row.getString(1), row.getLong(2)));

long total = database.queryValue("SELECT COUNT(*) FROM visits", Long.class).orElse(0L);
boolean known = database.exists("SELECT 1 FROM visits WHERE player = ? LIMIT 1", player);
```

`queryValue` supports `String`, `byte[]`, `Integer`/`int`, `Long`/`long`, `Double`/`double` and
`Boolean`/`boolean`; a SQL `NULL` becomes an empty optional. A statement and its result set are closed before
the method returns.

### 🔒 Group changes in one transaction

`transaction` runs a `SqlWork` on the calling thread with the raw JDBC connection. `inTransaction` does the same
with a `SqlSession`, which exposes the same typed operations as the handle. Both commit when the callback
returns normally and roll back when it throws `SQLException`, a runtime exception or an error; the failure is
rethrown, and an `SQLException` arrives as `DatabaseException` with the original cause. Nested transactions on
the same thread are rejected.

```java
int moved = database.inTransaction(session -> {
    int taken = session.execute(
            "UPDATE balances SET amount = amount - ? WHERE player = ? AND amount >= ?",
            amount, from, amount);
    if (taken != 1) {
        throw new IllegalStateException("Not enough balance");
    }
    session.execute("INSERT INTO balances (player, amount) VALUES (?, ?) "
            + "ON CONFLICT(player) DO UPDATE SET amount = amount + excluded.amount", to, amount);
    return taken;
});
```

The callback connection belongs to the handle: do not close it, call `commit` or `rollback`, change its
auto-commit mode or keep it after the callback returns. Do not wait inside the callback: it holds the connection
lock and blocks the worker and other threads.

### ⏳ Async work and errors

`submit` returns a `CompletableFuture<T>` immediately and runs the callback as one transaction on the FIFO
worker. `transactionAsync(work)` applies the same `SqlSession` body on that worker and returns a future, so a
caller that must not block can still use transactions. The single-statement helpers (`executeAsync`,
`queryAsync`, `queryOneAsync`, `queryValueAsync`, `existsAsync`) run one auto-commit statement with no explicit
transaction. Submitting never waits for disk or queue space: a closing handle or a full queue immediately returns
a future failed with `DatabaseError.CLOSED` or `DatabaseError.QUEUE_FULL`, and accepted work then runs on the
worker.

```java
database.transactionAsync(session -> {
    session.execute("INSERT INTO visits (player, visited_at) VALUES (?, ?)", player, now);
    return null;
}).exceptionally(failure -> {
    LOGGER.warn("Could not record a visit for {}", player, failure);
    return null;
});
```

```java
database.executeAsync("INSERT INTO visits (player, visited_at) VALUES (?, ?)", player, now)
        .whenComplete((changed, failure) -> {
            if (failure != null) {
                LOGGER.warn("Could not record a visit for {}", player, failure);
            }
        });

database.queryValueAsync("SELECT COUNT(*) FROM visits", Long.class)
        .thenAccept(count -> Scheduler.get().runNextTick(this,
                () -> ChatMessageUtils.broadcast("Visits: " + count.orElse(0L))))
        .exceptionally(failure -> {
            LOGGER.warn("Could not read the visit count", failure);
            return null;
        });
```

Continuations normally run on the worker thread; an already completed future may run them on the caller, which
makes error handling local to the call site. Do gameplay work, including `Scheduler.get().runNextTick`
callbacks, only on the game thread. Never call `get()` or `join()` in a callback or on the game or render thread.

Before the final enqueue, `batchAsync` runs the mapper on the caller and the parameter arrays are copied there,
including `byte[]` BLOB contents, so later changes by the caller do not reach queued work; other mutable
argument objects are not copied and must not be modified until the operation completes. Pass rows that already
hold `Object[]` parameter arrays to the two-argument overload to skip the mapper.

### 🚄 High write throughput

Use `batch`/`batchAsync` instead of one statement per call. A batch prepares the statement once, runs at most
4096 rows in 256-row driver chunks inside one transaction and returns one update count per row in order.
`batchAsync` queues the whole batch as one FIFO slot; `batch` runs it synchronously in the caller. Neither is
retried, and a failure rolls the batch transaction back. The SQL must not use `RETURNING`.

A synchronous `batch` called inside an active transaction joins it through a JDBC savepoint: a failed batch rolls
back only the rows it wrote when the caller catches the failure, so the surrounding transaction can continue; an
uncaught failure escapes the transaction callback and rolls back the whole transaction. An asynchronous batch owns
its transaction, so its failure rolls back that batch only.

```java
database.batchAsync("INSERT INTO visits (player, visited_at) VALUES (?, ?)", visits,
        visit -> new Object[] {visit.player(), visit.visitedAt()})
        .exceptionally(failure -> {
            LOGGER.warn("Could not import {} visits", visits.size(), failure);
            return null;
        });
```

Counters should use one atomic UPSERT per row so concurrent writers are never lost:

```java
record CounterDelta(String name, long delta) {
}

database.batchAsync("INSERT INTO counters (name, value) VALUES (?, ?) "
                + "ON CONFLICT(name) DO UPDATE SET value = value + excluded.value",
        deltas, delta -> new Object[] {delta.name(), delta.delta()});
```

Practical rules for high write load:

- Queue size defaults to 64 pending tasks plus the one running task on a single worker thread; raise
  `queueCapacity` only when producers are bursty, and limit how many futures a producer keeps in flight.
- On `DatabaseError.QUEUE_FULL`, keep the pending deltas in the producer's accumulator, coalesce them into the
  next batch and retry later; do not drop deltas, block a game thread or retry in a tight loop.
- Do not retry blindly after a cancellation or timeout: the statement may already have been applied.
- Avoid one statement per game tick. Accumulate changes and send one batch or a few short transactions.
- The two-second busy timeout applies to a single statement waiting for a lock; it is not a deadline for a
  future. Keep transactions short.

### 🧱 Schema migrations

`migrate(Migration...)` applies each version once in ascending order. Every version runs in its own transaction
together with its marker in the `avrix_schema_migrations` ledger, so a failed body rolls back both. Versions
must be unique and positive; recorded versions are skipped and gaps are allowed.

```java
database.migrate(
        Migration.of(1, session -> session.execute(
                "ALTER TABLE balances ADD COLUMN updated_at INTEGER")),
        Migration.of(2, session -> session.execute(
                "CREATE INDEX IF NOT EXISTS idx_balances_updated_at ON balances (updated_at)")));
```

Duplicate versions raise `IllegalArgumentException`, a null array or element raises `NullPointerException`, and
a closed handle or failed migration raises `DatabaseException`. A runtime exception thrown by a migration body
propagates unchanged and rolls back that version's transaction, including its ledger marker.

### 🧭 Server game and players databases

`Databases.game()` exposes the world database of the current save and `Databases.players()` exposes the server
`players.db`. The API registers both paths from its server mixins when the game opens them, and the facades open
each file lazily on first access. The slots are independent: the facades expose no close call, the API releases
them with the server lifecycle, and before registration (client, main menu, no save, soft reset), after the
server stops or when that file is missing only the corresponding accessor fails with `DatabaseException`
`UNAVAILABLE`.

`GameDatabase` is a non-owning facade: it has no `close` and delegates everything to one shared Avrix
`SqliteDatabase` handle, so each game file has one Avrix queue and connection, separate from the game's native
connection and from permission connections. It executes direct SQL against the game tables. A direct write does
persist on disk, but it does not notify clients or refresh the game's in-memory state, and a later native save
can overwrite it; the owner stays responsible for consistency and for saving. The handle opens synchronously on
the first access.

Prefer asynchronous statements with failure handling on the shared queue, and scope every statement by world:

```java
GameDatabase game = Databases.game();

game.queryOneAsync(
        "SELECT username FROM whitelist WHERE world = ? ORDER BY id LIMIT 1",
        row -> row.getString(1), Core.gameSaveWorld())
        .thenAccept(username -> Scheduler.get().runNextTick(this,
                () -> LOGGER.info("First whitelisted player: {}", username.orElse("none"))))
        .exceptionally(failure -> {
            LOGGER.warn("Could not read the first whitelisted player", failure);
            return null;
        });

game.executeAsync("UPDATE whitelist SET displayName = ? WHERE world = ? AND username = ?",
        displayName, Core.gameSaveWorld(), username)
        .exceptionally(failure -> {
            LOGGER.warn("Could not update the display name for {}", username, failure);
            return null;
        });

// Acceptable only where blocking is allowed: a synchronous, unrestricted query.
List<String> names = game.query(
        "SELECT username FROM whitelist WHERE world = ? ORDER BY username",
        row -> row.getString(1), Core.gameSaveWorld());
```

Account helpers read the Build 42 whitelist and role tables directly: `findAccountAsync(username)` looks up one
exact login name in the current world, `findAccountsBySteamIdAsync(steamId)` returns every matching account
(there may be several) and `accountExistsAsync(username)` checks one exact login. The players facade has no world
name, so its account helpers complete exceptionally with `UNAVAILABLE`.

Do not send `BEGIN`, `COMMIT`, `ROLLBACK` or `SAVEPOINT` through a game facade and do not change journal mode,
synchronous mode, busy timeout or other settings of a game-owned file: use the API transactions, and leave
journal, caching and save behavior of vanilla tables to the game. `PermissionsManager` keeps its extended role
data through the game's native connection and its own dedicated connections with shared helpers; it does not
persist through the public game facade. Plugins should use it instead of writing those tables themselves.

### 🧾 Errors, state and closing

A JDBC failure becomes `DatabaseException`, an `IllegalStateException` subtype carrying `error()` and the
original `SQLException` as the cause:

- `QUEUE_FULL` — no free slot; keep and coalesce pending deltas on the producer side and retry later.
- `CLOSED` — the handle is closing or closed and accepts no work.
- `BUSY` — SQLite reported a locked database.
- `CONSTRAINT` — a unique, foreign key or not-null rule was violated.
- `UNAVAILABLE` — the file, loader directory or game database is not available.
- `SQL_ERROR` — any other SQL failure, including a `queryOne` that returned several rows.

`isOpen()` becomes `false` as soon as shutdown is requested, even while accepted work is still draining.
`closeAsync()` requests the same shutdown without blocking and completes when the connection is actually
released; a failed release completes the future exceptionally. The returned future is a defensive copy, so
cancelling it does not affect the handle or other callers. `close()` shares that request but waits a bounded
time (two seconds) instead of blocking forever on a stuck task; accepted tasks that outlive the wait finish
later. `Databases.closeAll` cancels the plugin's in-progress opens first, including one still resolving the
plugin data directory, which then fails with `CLOSED` once the directory is available. Ordinary handles start
closing immediately; the shared `avrix-storage.db` handle is closed only after the final `Data` flush attempt.
All releases share one two-second budget, and a timeout or interruption only stops the waiting: it does not
cancel the pending flush or a close that was already requested. Game handles are closed separately in their
own budget. The call is idempotent. `Databases.shutdown` is the global Avrix API lifecycle fallback and should
not be called from an individual plugin.

Only queued work is FIFO; synchronous calls simply serialize on the connection and do not use the worker. After
`close`, `execute`, `query`, `transaction`, `batch` and the other synchronous methods throw `DatabaseException`
with `CLOSED`, and asynchronous methods return failed futures. Stop producers (commands, events, scheduled
tasks) first, then close.

### 🧭 Method reference

| Method                                        | Returns                 | Description                                                          |
|:----------------------------------------------|:------------------------|:---------------------------------------------------------------------|
| `Databases.open(plugin, name[, options])`     | `SqliteDatabase`        | 📂 Opens or reuses the managed file in the plugin data directory.    |
| `Databases.closeAll(plugin)`                  | `void`                  | 🧹 Closes every managed handle of one plugin.                        |
| `Databases.shutdown()`                        | `void`                  | 🧹 Closes all managed and game handles.                              |
| `Databases.game()` / `Databases.players()`    | `GameDatabase`          | 🧭 Lazily opens the current save or `players.db` on first access.    |
| `open(Path file[, options])`                  | `SqliteDatabase`        | 📂 Manual owner handle; creates and configures the file.             |
| `execute(sql, parameters...)`                 | `int`                   | ✍️ Runs DDL or DML and returns the number of changed rows.            |
| `query(sql, mapper, parameters...)`           | `List<T>`               | 📖 Maps every row eagerly into an unmodifiable list.                 |
| `queryOne(sql, mapper, parameters...)`        | `Optional<T>`           | 📖 Maps at most one row; several rows fail with `SQL_ERROR`.         |
| `queryValue(sql, type, parameters...)`        | `Optional<T>`           | 📖 Reads one scalar of the first column.                             |
| `exists(sql, parameters...)`                  | `boolean`               | 📖 Reports whether the query returns at least one row.               |
| `transaction(work)` / `inTransaction(work)`   | `T`                     | 🔒 Runs work as one transaction on the calling thread.                |
| `submit(work)`                                | `CompletableFuture<T>`  | ⏳ Queues work as one transaction on the FIFO worker.                 |
| `transactionAsync(work)`                      | `CompletableFuture<T>`  | ⏳ Queues a `SqlSession` transaction on the FIFO worker.              |
| `executeAsync(...)`, `queryAsync(...)`, ...   | `CompletableFuture<...>`| ⏳ Queues one auto-commit statement.                                 |
| `batch(sql, rows[, mapper])`                  | `int[]`                 | 🚄 Runs up to 4096 rows in one transaction.                          |
| `batchAsync(sql, rows[, mapper])`             | `CompletableFuture<int[]>` | 🚄 Queues one batch as one FIFO slot.                             |
| `migrate(migrations...)`                      | `void`                  | 🧱 Applies unrecorded schema versions in order.                      |
| `isOpen()`                                    | `boolean`               | 🚦 Reports whether the handle accepts work.                          |
| `closeAsync()`                                | `CompletableFuture<Void>` | 🧹 Requests close and completes on the actual release.             |
| `close()`                                     | `void`                  | 🧹 Drains accepted work and waits a bounded time.                    |

### ⚠️ Rules to remember

- Bind values with `?`; never build SQL from user data. A `null` parameter means SQL `NULL`.
- Keep one handle per file. Managed handles are shared: closing one directly is allowed but affects every
  sharer, so prefer `Databases.closeAll(plugin)` in the owning plugin and leave `Databases.shutdown` to the API
  lifecycle.
- Do not control transactions from a callback or statement: closing, `commit`, `rollback`, auto-commit,
  `BEGIN`, `COMMIT`, `ROLLBACK`, `SAVEPOINT` and PRAGMAs belong to the handle or game owner.
- Do not nest transactions and do not wait for a future inside a callback.
- On `QUEUE_FULL` keep pending deltas, coalesce them and retry later without blocking; never retry blindly after
  cancellation or timeout.
- Accumulate writes and send batches; avoid one statement per tick and keep transactions short.
- Catch `DatabaseException`, log it through SLF4J with the cause and check `error()` when the reaction depends
  on the category.
- Stop producers first, then close; for the game facades, expect `UNAVAILABLE` outside a live save.
