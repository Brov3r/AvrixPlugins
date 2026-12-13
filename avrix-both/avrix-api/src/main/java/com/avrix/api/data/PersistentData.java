package com.avrix.api.data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Persistent record bound to one scope and record id.
 *
 * <p>Values live in memory and are written to the database only on an explicit flush. Reads and
 * writes are thread-safe. A handle is invalidated when its scope is evicted from the owning store;
 * any later access to an invalidated handle fails with {@link IllegalStateException}.</p>
 */
public final class PersistentData {

    private static final int MAX_DIRTY_KEYS = 100_000;

    private final DataStore store;
    private final String scope;
    private final String id;
    private final ConcurrentHashMap<String, Object> values = new ConcurrentHashMap<>();
    private final Map<String, DirtyValue> dirty = new LinkedHashMap<>();
    private final Object writeLock = new Object();

    private long nextVersion;
    private volatile boolean valid = true;

    PersistentData(DataStore store, String scope, String id, Map<String, Object> initial) {
        this.store = Objects.requireNonNull(store, "store");
        this.scope = Objects.requireNonNull(scope, "scope");
        this.id = Objects.requireNonNull(id, "id");
        if (initial != null) {
            values.putAll(initial);
        }
    }

    /**
     * Stores a value in memory and marks the key for the next flush.
     * This method performs no database work.
     *
     * @param key   key to store, validated by {@link DataKey#validateName(String)}
     * @param value non-null value to store
     * @throws NullPointerException     if {@code key} or {@code value} is null
     * @throws IllegalArgumentException if {@code key} is invalid or {@code value} is not supported
     * @throws IllegalStateException    if this handle is invalid, the store is closed or the dirty key
     *                                  limit is exceeded
     */
    public void set(String key, Object value) {
        String name = DataKey.validateName(key);
        Object stored = DataValues.validate(Objects.requireNonNull(value, "value"));
        setValue(name, stored);
    }

    /**
     * Stores a value of the type declared by the key and marks it for the next flush.
     * The value is validated and cast to the key type before it is stored.
     *
     * @param key   typed key that declares the value type
     * @param value non-null value to store
     * @param <T>   value type declared by the key
     * @throws NullPointerException     if {@code key} or {@code value} is null
     * @throws IllegalArgumentException if the value is unsupported or does not match the key type
     * @throws IllegalStateException    if this handle is invalid, the store is closed or the dirty
     *                                  key limit is exceeded
     */
    public <T> void set(DataKey<T> key, T value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        T checked = DataValues.cast(key.type(), value);
        setValue(key.name(), checked);
    }

    /**
     * Returns the value stored under the key, cast to the type declared by the key.
     *
     * @param key      typed key to read
     * @param fallback value returned when the key is absent or the stored value is incompatible
     * @param <T>      value type declared by the key
     * @return the stored value, or {@code fallback} when it is absent or incompatible
     * @throws NullPointerException  if {@code key} is null
     * @throws IllegalStateException if this handle is invalid
     */
    public <T> T get(DataKey<T> key, T fallback) {
        Objects.requireNonNull(key, "key");
        Object value = readValue(key.name());
        return convert(key.type(), value, fallback);
    }

    /**
     * Returns a stored integral value, or the fallback when it is absent or incompatible.
     *
     * @param key      key to read
     * @param fallback value returned when the key is absent or the stored value is not an integer
     * @return the stored integer value, or {@code fallback}
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid
     */
    public int getInt(String key, int fallback) {
        return read(key, Integer.class, fallback);
    }

    /**
     * Returns a stored integral value, or the fallback when it is absent or incompatible.
     *
     * @param key      key to read
     * @param fallback value returned when the key is absent or the stored value is not a long
     * @return the stored long value, or {@code fallback}
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid
     */
    public long getLong(String key, long fallback) {
        return read(key, Long.class, fallback);
    }

    /**
     * Returns a stored floating-point value, or the fallback when it is absent or incompatible.
     *
     * @param key      key to read
     * @param fallback value returned when the key is absent or the stored value is not a double
     * @return the stored double value, or {@code fallback}
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid
     */
    public double getDouble(String key, double fallback) {
        return read(key, Double.class, fallback);
    }

    /**
     * Returns a stored string, or the fallback when it is absent or incompatible.
     *
     * @param key      key to read
     * @param fallback value returned when the key is absent or the stored value is not a string
     * @return the stored string value, or {@code fallback}
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid
     */
    public String getString(String key, String fallback) {
        return read(key, String.class, fallback);
    }

    /**
     * Returns a stored boolean, or the fallback when it is absent or incompatible.
     *
     * @param key      key to read
     * @param fallback value returned when the key is absent or the stored value is not a boolean
     * @return the stored boolean value, or {@code fallback}
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid
     */
    public boolean getBoolean(String key, boolean fallback) {
        return read(key, Boolean.class, fallback);
    }

    /**
     * Returns a stored floating-point value, or the fallback when it is absent or incompatible.
     *
     * @param key      key to read
     * @param fallback value returned when the key is absent or the stored value is not a float
     * @return the stored float value, or {@code fallback}
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid
     */
    public float getFloat(String key, float fallback) {
        return read(key, Float.class, fallback);
    }

    /**
     * Returns a stored UUID, or the fallback when it is absent or incompatible.
     *
     * @param key      key to read
     * @param fallback value returned when the key is absent or the stored value is not a UUID
     * @return the stored UUID value, or {@code fallback}
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid
     */
    public UUID getUuid(String key, UUID fallback) {
        return read(key, UUID.class, fallback);
    }

    /**
     * Reports whether a value is currently stored under the key.
     *
     * @param key key to check, validated by {@link DataKey#validateName(String)}
     * @return {@code true} if a value is present in memory
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid
     */
    public boolean has(String key) {
        String name = DataKey.validateName(key);
        ensureReadable();
        return values.containsKey(name);
    }

    /**
     * Returns an immutable snapshot of the currently stored keys.
     *
     * @return keys present in memory at the time of the call
     * @throws IllegalStateException if this handle is invalid
     */
    public Set<String> keys() {
        ensureReadable();
        return Set.copyOf(values.keySet());
    }

    /**
     * Removes a value from memory and marks the key for deletion during the next flush.
     *
     * @param key key to remove, validated by {@link DataKey#validateName(String)}
     * @return {@code true} if a stored value was removed
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid, the store is closed or the dirty
     *                                  key limit is exceeded
     */
    public boolean remove(String key) {
        String name = DataKey.validateName(key);
        store.beginWrite();
        try {
            synchronized (writeLock) {
                ensureWritable();
                if (!values.containsKey(name)) {
                    return false;
                }
                markDirty(name, null, true);
                values.remove(name);
                return true;
            }
        } finally {
            store.endWrite();
        }
    }

    /**
     * Removes every value from memory and marks every removed key for deletion.
     *
     * @throws IllegalStateException if this handle is invalid, the store is closed or the removal
     *                               would exceed the dirty key limit
     */
    public void clear() {
        store.beginWrite();
        try {
            synchronized (writeLock) {
                ensureWritable();
                if (values.isEmpty()) {
                    return;
                }
                List<String> keys = new ArrayList<>(values.keySet());
                int additions = 0;
                for (String key : keys) {
                    if (!dirty.containsKey(key)) {
                        additions++;
                    }
                }
                if (dirty.size() + additions > MAX_DIRTY_KEYS) {
                    throw dirtyLimit();
                }
                for (String key : keys) {
                    markDirty(key, null, true);
                }
                values.clear();
            }
        } finally {
            store.endWrite();
        }
    }

    /**
     * Increments a long counter and returns the exact new value.
     * A missing counter starts at {@code 0} and the result is stored as a {@link Long}.
     *
     * @param key   counter key, validated by {@link DataKey#validateName(String)}
     * @param delta amount to add
     * @return the new counter value
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid, the store is closed, the stored
     *                                  value is not a long or the dirty key limit is exceeded
     * @throws ArithmeticException      if the addition overflows a long
     */
    public long increment(String key, long delta) {
        return add(key, delta, true);
    }

    /**
     * Decrements a long counter and returns the exact new value.
     * A missing counter starts at {@code 0} and the result is stored as a {@link Long}.
     *
     * @param key   counter key, validated by {@link DataKey#validateName(String)}
     * @param delta amount to subtract
     * @return the new counter value
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid, the store is closed, the stored
     *                                  value is not a long or the dirty key limit is exceeded
     * @throws ArithmeticException      if the subtraction overflows a long
     */
    public long decrement(String key, long delta) {
        return add(key, delta, false);
    }

    /**
     * Requests a durable write of every pending change tracked by the owning store.
     * The future completes when the changes present at the time of this call are committed.
     *
     * @return future completed when the flush finishes, or completed exceptionally when it fails
     * @throws IllegalStateException if this handle is invalid
     */
    public CompletableFuture<Void> flushAsync() {
        ensureReadable();
        return store.flushAsync();
    }

    /**
     * Stores a value and returns a future that completes after the change is durable.
     *
     * @param key   key to store, validated by {@link DataKey#validateName(String)}
     * @param value non-null value to store
     * @return future completed after the flush of the change
     * @throws NullPointerException     if {@code key} or {@code value} is null
     * @throws IllegalArgumentException if {@code key} is invalid or {@code value} is not supported
     * @throws IllegalStateException    if this handle is invalid, the store is closed or the dirty key
     *                                  limit is exceeded
     */
    public CompletableFuture<Void> setAsync(String key, Object value) {
        set(key, value);
        return store.flushAsync();
    }

    /**
     * Increments a long counter and returns a future completed with the new value once it is durable.
     *
     * @param key   counter key, validated by {@link DataKey#validateName(String)}
     * @param delta amount to add
     * @return future completed with the new counter value after the flush
     * @throws NullPointerException     if {@code key} is null
     * @throws IllegalArgumentException if {@code key} is invalid
     * @throws IllegalStateException    if this handle is invalid, the store is closed, the stored
     *                                  value is not a long or the dirty key limit is exceeded
     * @throws ArithmeticException      if the addition overflows a long
     */
    public CompletableFuture<Long> incrementAsync(String key, long delta) {
        long result = increment(key, delta);
        return store.flushAsync().thenApply(ignored -> result);
    }

    boolean isValid() {
        return valid;
    }

    String scope() {
        return scope;
    }

    String id() {
        return id;
    }

    boolean evictIfClean() {
        synchronized (writeLock) {
            if (!valid || !dirty.isEmpty()) {
                return false;
            }
            valid = false;
            store.removeDirty(this);
            return true;
        }
    }

    List<DirtyEntry> snapshotDirty() {
        synchronized (writeLock) {
            if (dirty.isEmpty()) {
                return List.of();
            }
            List<DirtyEntry> snapshot = new ArrayList<>(dirty.size());
            for (Map.Entry<String, DirtyValue> entry : dirty.entrySet()) {
                DirtyValue value = entry.getValue();
                snapshot.add(new DirtyEntry(entry.getKey(), value.value(), value.removed(), value.version()));
            }
            return snapshot;
        }
    }

    void commitDirty(Map<String, Long> versions) {
        synchronized (writeLock) {
            for (Map.Entry<String, Long> committed : versions.entrySet()) {
                DirtyValue current = dirty.get(committed.getKey());
                if (current != null && current.version() == committed.getValue()) {
                    dirty.remove(committed.getKey());
                }
            }
            if (dirty.isEmpty()) {
                store.removeDirty(this);
            }
        }
    }

    private void setValue(String name, Object stored) {
        store.beginWrite();
        try {
            synchronized (writeLock) {
                ensureWritable();
                DirtyValue pending = dirty.get(name);
                Object current = values.get(name);
                if (pending == null) {
                    if (current != null && current.equals(stored)) {
                        return;
                    }
                } else if (!pending.removed() && Objects.equals(pending.value(), stored)) {
                    return;
                }
                markDirty(name, stored, false);
                values.put(name, stored);
            }
        } finally {
            store.endWrite();
        }
    }

    private long add(String key, long delta, boolean increment) {
        String name = DataKey.validateName(key);
        store.beginWrite();
        try {
            synchronized (writeLock) {
                ensureWritable();
                Object current = values.get(name);
                long base = current == null ? 0L : longValue(name, current);
                long result = increment ? Math.addExact(base, delta) : Math.subtractExact(base, delta);
                markDirty(name, result, false);
                values.put(name, result);
                return result;
            }
        } finally {
            store.endWrite();
        }
    }

    private void markDirty(String key, Object value, boolean removed) {
        if (dirty.get(key) == null && dirty.size() >= MAX_DIRTY_KEYS) {
            throw dirtyLimit();
        }
        boolean first = dirty.isEmpty();
        dirty.put(key, new DirtyValue(value, removed, nextVersion++));
        if (first) {
            store.addDirty(this);
        }
        store.recordModification();
    }

    private IllegalStateException dirtyLimit() {
        return new IllegalStateException("Persistent data for scope '" + scope + "' and id '" + id
                + "' exceeds the dirty key limit of " + MAX_DIRTY_KEYS);
    }

    private <T> T read(String key, Class<T> type, T fallback) {
        String name = DataKey.validateName(key);
        return convert(type, readValue(name), fallback);
    }

    private Object readValue(String name) {
        ensureReadable();
        return values.get(name);
    }

    private static <T> T convert(Class<T> type, Object value, T fallback) {
        if (value == null || !type.isInstance(value)) {
            return fallback;
        }
        return type.cast(value);
    }

    private static long longValue(String key, Object value) {
        if (value instanceof Long number) {
            return number;
        }
        throw new IllegalStateException("Persistent value for key '" + key + "' is not a long");
    }

    private void ensureReadable() {
        if (!valid) {
            throw staleHandle();
        }
    }

    private void ensureWritable() {
        if (!valid) {
            throw staleHandle();
        }
        store.ensureWritable();
    }

    private IllegalStateException staleHandle() {
        return new IllegalStateException("Persistent data handle for scope '" + scope + "' and id '" + id
                + "' was evicted from the cache");
    }

    /**
     * Immutable snapshot of one key that must be written by the next flush.
     *
     * @param key     changed key
     * @param value   absolute value to store, or null for a deletion
     * @param removed whether the key must be deleted instead of written
     * @param version version of the change, used to keep concurrent updates dirty
     */
    record DirtyEntry(String key, Object value, boolean removed, long version) {
    }

    private record DirtyValue(Object value, boolean removed, long version) {
    }
}
