package com.avrix.api.database;

import java.time.Duration;
import java.util.Objects;

/**
 * Immutable tuning options for a {@link SqliteDatabase} handle.
 *
 * <p>An instance is always valid: the queue capacity must be between 1 and 1 000 000 transactions,
 * and the busy timeout must not be negative and must be a whole number of milliseconds that fits
 * into an {@code int}. Use {@link #defaults()} for the defaults or {@link #builder()} to change
 * a single option.</p>
 *
 * @param queueCapacity maximum number of transactions that may wait for the worker thread
 * @param busyTimeout   time a statement waits for a locked database before it fails
 */
public record DatabaseOptions(int queueCapacity, Duration busyTimeout) {

    private static final int MIN_QUEUE_CAPACITY = 1;
    private static final int MAX_QUEUE_CAPACITY = 1_000_000;
    private static final int DEFAULT_QUEUE_CAPACITY = 64;
    private static final Duration MAX_BUSY_TIMEOUT = Duration.ofMillis(Integer.MAX_VALUE);
    private static final Duration DEFAULT_BUSY_TIMEOUT = Duration.ofSeconds(2);

    /**
     * Validates the given options.
     *
     * @throws IllegalArgumentException if the queue capacity is out of range, the busy timeout is
     *                                  negative, exceeds {@link Integer#MAX_VALUE} milliseconds or
     *                                  is not a whole number of milliseconds
     * @throws NullPointerException     if {@code busyTimeout} is null
     */
    public DatabaseOptions {
        if (queueCapacity < MIN_QUEUE_CAPACITY || queueCapacity > MAX_QUEUE_CAPACITY) {
            throw new IllegalArgumentException("queueCapacity must be between " + MIN_QUEUE_CAPACITY
                    + " and " + MAX_QUEUE_CAPACITY + " but was " + queueCapacity);
        }
        Objects.requireNonNull(busyTimeout, "busyTimeout");
        if (busyTimeout.isNegative()) {
            throw new IllegalArgumentException("busyTimeout must not be negative but was " + busyTimeout);
        }
        if (busyTimeout.compareTo(MAX_BUSY_TIMEOUT) > 0) {
            throw new IllegalArgumentException("busyTimeout must not exceed " + MAX_BUSY_TIMEOUT
                    + " but was " + busyTimeout);
        }
        if (busyTimeout.compareTo(Duration.ofMillis(busyTimeout.toMillis())) != 0) {
            throw new IllegalArgumentException("busyTimeout must be a whole number of milliseconds but was "
                    + busyTimeout);
        }
    }

    /**
     * Returns the default options: a queue of 64 transactions and a two-second busy timeout.
     *
     * @return options with the default queue capacity and busy timeout
     */
    public static DatabaseOptions defaults() {
        return new DatabaseOptions(DEFAULT_QUEUE_CAPACITY, DEFAULT_BUSY_TIMEOUT);
    }

    /**
     * Returns a builder pre-filled with the {@linkplain #defaults() default options}.
     *
     * @return a new builder that starts from the default values
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Mutable builder for {@link DatabaseOptions} that starts from the default values.
     */
    public static final class Builder {

        private int queueCapacity = DEFAULT_QUEUE_CAPACITY;
        private Duration busyTimeout = DEFAULT_BUSY_TIMEOUT;

        private Builder() {
        }

        /**
         * Sets the maximum number of transactions that may wait for the worker thread.
         *
         * @param queueCapacity positive queue capacity, validated by {@link #build()}
         * @return this builder for chaining
         */
        public Builder queueCapacity(int queueCapacity) {
            this.queueCapacity = queueCapacity;
            return this;
        }

        /**
         * Sets how long a statement waits for a locked database before it fails.
         *
         * @param busyTimeout non-negative whole number of milliseconds, validated by {@link #build()}
         * @return this builder for chaining
         */
        public Builder busyTimeout(Duration busyTimeout) {
            this.busyTimeout = busyTimeout;
            return this;
        }

        /**
         * Creates validated options from the configured values.
         *
         * @return options built from the current values
         * @throws IllegalArgumentException if a configured value is out of range
         * @throws NullPointerException     if the configured busy timeout is null
         */
        public DatabaseOptions build() {
            return new DatabaseOptions(queueCapacity, busyTimeout);
        }
    }
}
