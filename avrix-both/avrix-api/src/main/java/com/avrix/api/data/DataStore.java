package com.avrix.api.data;

import com.avrix.api.database.DatabaseError;
import com.avrix.api.database.DatabaseException;
import com.avrix.api.database.Migration;
import com.avrix.api.database.SqlSession;
import com.avrix.api.database.SqliteDatabase;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Owns the cached persistent records and the exclusive write path of the persistent data table.
 *
 * <p>The constructor applies the schema migration. Loads are deduplicated per record, and flushes
 * are serialized so that at most one write transaction runs at a time. The cache holds at most 4096
 * loaded or pending records and evicts the least recently used clean record when it is full.</p>
 */
final class DataStore {

    private static final int MAX_ENTRIES = 4096;
    private static final int MAX_BATCH_ROWS = 4096;
    private static final long CLOSE_RETRY_DELAY_MILLIS = 10L;
    private static final long CLOSE_RETRY_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(2L);

    private static final String CREATE_TABLE = "CREATE TABLE IF NOT EXISTS persistent_data ("
            + "scope TEXT NOT NULL, id TEXT NOT NULL, key TEXT NOT NULL, value TEXT NOT NULL, "
            + "PRIMARY KEY (scope, id, key)) WITHOUT ROWID";
    private static final String LOAD_SQL = "SELECT key, value FROM persistent_data WHERE scope = ? AND id = ?";
    private static final String UPSERT_SQL = "INSERT INTO persistent_data (scope, id, key, value) "
            + "VALUES (?, ?, ?, ?) ON CONFLICT(scope, id, key) DO UPDATE SET value = excluded.value";
    private static final String DELETE_SQL = "DELETE FROM persistent_data WHERE scope = ? AND id = ? AND key = ?";

    private final SqliteDatabase database;
    private final Object cacheLock = new Object();
    private final Object flushLock = new Object();
    private final Object closeLock = new Object();
    private final AtomicLong modifications = new AtomicLong();
    private final ReentrantReadWriteLock writeGate = new ReentrantReadWriteLock(true);
    private final Map<ScopeKey, PersistentData> loaded = new LinkedHashMap<>(64, 0.75f, true);
    private final Map<ScopeKey, CompletableFuture<PersistentData>> loading = new HashMap<>();
    private final Set<ScopeKey> publishing = new HashSet<>();
    private final Set<PersistentData> dirtyHandles = ConcurrentHashMap.newKeySet();

    private volatile boolean closed;

    private FlushCycle activeFlush;
    private FlushCycle pendingFlush;
    private CompletableFuture<Void> closeFuture;

    DataStore(SqliteDatabase database) {
        this.database = Objects.requireNonNull(database, "database");
        database.migrate(Migration.of(1, session -> session.execute(CREATE_TABLE)));
    }

    CompletableFuture<PersistentData> load(String scope, String id) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(id, "id");
        ScopeKey key = new ScopeKey(scope, id);
        CompletableFuture<PersistentData> pending;
        synchronized (cacheLock) {
            if (closed) {
                return CompletableFuture.failedFuture(
                        new IllegalStateException("Persistent data store is closed"));
            }
            PersistentData existing = loaded.get(key);
            if (existing != null) {
                if (existing.isValid()) {
                    return CompletableFuture.completedFuture(existing).copy();
                }
                loaded.remove(key);
            }
            pending = loading.get(key);
            if (pending != null) {
                return pending.copy();
            }
            if (!makeRoomLocked()) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                        "Persistent data cache cannot hold more than " + MAX_ENTRIES
                                + " records because every cached record is dirty or still loading"));
            }
            pending = new CompletableFuture<>();
            loading.put(key, pending);
        }
        CompletableFuture<PersistentData> result = pending;
        try {
            database.queryAsync(LOAD_SQL,
                    row -> new LoadedValue(row.getString(1), DataValues.decode(row.getString(2))),
                    scope, id)
                    .whenComplete((rows, failure) -> finishLoad(key, result, rows, failure));
        } catch (RuntimeException failure) {
            finishLoad(key, result, null, failure);
        }
        return result.copy();
    }

    PersistentData cached(String scope, String id) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(id, "id");
        synchronized (cacheLock) {
            PersistentData data = loaded.get(new ScopeKey(scope, id));
            return data != null && data.isValid() ? data : null;
        }
    }

    CompletableFuture<Void> flushAsync() {
        if (dirtyHandles.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        return requestFlush().copy();
    }

    CompletableFuture<Void> closeAsync() {
        long startedAt = System.nanoTime();
        closed = true;
        CompletableFuture<Void> result;
        synchronized (closeLock) {
            if (closeFuture != null) {
                return closeFuture.copy();
            }
            result = new CompletableFuture<>();
            closeFuture = result;
        }
        Lock gate = writeGate.writeLock();
        gate.lock();
        gate.unlock();
        CompletableFuture<Void> attempt;
        try {
            attempt = closeFlush(startedAt);
        } catch (RuntimeException | Error failure) {
            result.completeExceptionally(failure);
            return result.copy();
        }
        attempt.whenComplete((ignored, failure) -> {
            if (failure == null) {
                result.complete(null);
            } else {
                result.completeExceptionally(unwrap(failure));
            }
        });
        return result.copy();
    }

    void beginWrite() {
        Lock gate = writeGate.readLock();
        gate.lock();
        if (closed) {
            gate.unlock();
            throw new IllegalStateException("Persistent data store is closed");
        }
    }

    void endWrite() {
        writeGate.readLock().unlock();
    }

    void ensureWritable() {
        if (closed) {
            throw new IllegalStateException("Persistent data store is closed");
        }
    }

    void recordModification() {
        modifications.incrementAndGet();
    }

    void addDirty(PersistentData data) {
        dirtyHandles.add(data);
    }

    void removeDirty(PersistentData data) {
        dirtyHandles.remove(data);
    }

    private void finishLoad(ScopeKey key, CompletableFuture<PersistentData> future,
            List<LoadedValue> rows, Throwable failure) {
        if (failure != null) {
            synchronized (cacheLock) {
                loading.remove(key, future);
            }
            future.completeExceptionally(failure);
            return;
        }
        PersistentData data;
        try {
            Map<String, Object> values = new HashMap<>();
            for (LoadedValue row : rows) {
                values.put(row.key(), row.value());
            }
            data = new PersistentData(this, key.scope(), key.id(), values);
        } catch (RuntimeException buildFailure) {
            synchronized (cacheLock) {
                loading.remove(key, future);
            }
            future.completeExceptionally(buildFailure);
            return;
        }
        synchronized (cacheLock) {
            loading.remove(key, future);
            loaded.put(key, data);
            publishing.add(key);
        }
        try {
            future.complete(data);
        } finally {
            synchronized (cacheLock) {
                publishing.remove(key);
            }
        }
    }

    private boolean makeRoomLocked() {
        while (loaded.size() + loading.size() >= MAX_ENTRIES) {
            if (!evictOneLocked()) {
                return false;
            }
        }
        return true;
    }

    private boolean evictOneLocked() {
        Iterator<Map.Entry<ScopeKey, PersistentData>> iterator = loaded.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<ScopeKey, PersistentData> entry = iterator.next();
            if (publishing.contains(entry.getKey())) {
                continue;
            }
            if (entry.getValue().evictIfClean()) {
                iterator.remove();
                return true;
            }
        }
        return false;
    }

    private CompletableFuture<Void> requestFlush() {
        FlushCycle cycle;
        boolean start = false;
        synchronized (flushLock) {
            long generation = modifications.get();
            if (activeFlush == null && pendingFlush == null) {
                cycle = new FlushCycle(generation);
                activeFlush = cycle;
                start = true;
            } else if (pendingFlush != null) {
                pendingFlush.target = Math.max(pendingFlush.target, generation);
                cycle = pendingFlush;
            } else if (generation <= activeFlush.target) {
                cycle = activeFlush;
            } else {
                pendingFlush = new FlushCycle(generation);
                cycle = pendingFlush;
            }
        }
        if (start) {
            runCycle(cycle);
        }
        return cycle.future;
    }

    private void runCycle(FlushCycle cycle) {
        CompletableFuture<List<HandleSnapshot>> write;
        try {
            write = database.transactionAsync(this::writeDirty);
        } catch (RuntimeException | Error failure) {
            finishCycle(cycle, failure);
            return;
        }
        write.whenComplete((snapshots, failure) -> completeWrite(snapshots, cycle, failure));
    }

    private List<HandleSnapshot> writeDirty(SqlSession session) {
        List<HandleSnapshot> snapshots = new ArrayList<>();
        List<Object[]> upserts = new ArrayList<>();
        List<Object[]> deletes = new ArrayList<>();
        for (PersistentData data : dirtyHandles) {
            List<PersistentData.DirtyEntry> dirty = data.snapshotDirty();
            if (dirty.isEmpty()) {
                data.commitDirty(Map.<String, Long>of());
                continue;
            }
            Map<String, Long> versions = new HashMap<>(dirty.size());
            for (PersistentData.DirtyEntry entry : dirty) {
                versions.put(entry.key(), entry.version());
                if (entry.removed()) {
                    deletes.add(new Object[] {data.scope(), data.id(), entry.key()});
                } else {
                    upserts.add(new Object[] {data.scope(), data.id(), entry.key(),
                            DataValues.encode(entry.value())});
                }
            }
            snapshots.add(new HandleSnapshot(data, versions));
        }
        writeChunks(session, UPSERT_SQL, upserts);
        writeChunks(session, DELETE_SQL, deletes);
        return snapshots;
    }

    private static void writeChunks(SqlSession session, String sql, List<Object[]> rows) {
        for (int from = 0; from < rows.size(); from += MAX_BATCH_ROWS) {
            int to = Math.min(from + MAX_BATCH_ROWS, rows.size());
            session.batch(sql, rows.subList(from, to));
        }
    }

    private void completeWrite(List<HandleSnapshot> snapshots, FlushCycle cycle, Throwable failure) {
        Throwable outcome = failure;
        if (outcome == null) {
            try {
                for (HandleSnapshot snapshot : snapshots) {
                    snapshot.data().commitDirty(snapshot.versions());
                }
            } catch (RuntimeException commitFailure) {
                outcome = commitFailure;
            }
        }
        finishCycle(cycle, outcome);
    }

    private void finishCycle(FlushCycle cycle, Throwable failure) {
        FlushCycle next = null;
        CompletableFuture<Void> failedPending = null;
        synchronized (flushLock) {
            activeFlush = null;
            if (failure == null) {
                if (pendingFlush != null) {
                    next = pendingFlush;
                    pendingFlush = null;
                    activeFlush = next;
                }
            } else if (pendingFlush != null) {
                failedPending = pendingFlush.future;
                pendingFlush = null;
            }
        }
        if (failure == null) {
            cycle.future.complete(null);
        } else {
            cycle.future.completeExceptionally(failure);
        }
        if (failedPending != null) {
            failedPending.completeExceptionally(failure);
        }
        if (next != null) {
            runCycle(next);
        }
    }

    private CompletableFuture<Void> closeFlush(long startedAt) {
        if (dirtyHandles.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        return requestFlush().handle((ignored, failure) -> {
            if (failure == null) {
                return closeFlush(startedAt);
            }
            Throwable cause = unwrap(failure);
            if (!isQueueFull(cause)) {
                return CompletableFuture.<Void>failedFuture(cause);
            }
            long remaining = CLOSE_RETRY_TIMEOUT_NANOS - (System.nanoTime() - startedAt);
            if (remaining <= 0) {
                return CompletableFuture.<Void>failedFuture(cause);
            }
            long delay = Math.min(CLOSE_RETRY_DELAY_MILLIS,
                    Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remaining)));
            Executor delayed = CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS);
            return CompletableFuture.<Void>supplyAsync(() -> null, delayed)
                    .thenCompose(none -> closeFlush(startedAt));
        }).thenCompose(next -> next);
    }

    private static Throwable unwrap(Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static boolean isQueueFull(Throwable cause) {
        return cause instanceof DatabaseException databaseFailure
                && databaseFailure.error() == DatabaseError.QUEUE_FULL;
    }

    private record ScopeKey(String scope, String id) {
    }

    private record LoadedValue(String key, Object value) {
    }

    private record HandleSnapshot(PersistentData data, Map<String, Long> versions) {
    }

    private static final class FlushCycle {

        private final CompletableFuture<Void> future = new CompletableFuture<>();
        private long target;

        private FlushCycle(long target) {
            this.target = target;
        }
    }
}
