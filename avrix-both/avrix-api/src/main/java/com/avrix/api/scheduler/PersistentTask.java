package com.avrix.api.scheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Immutable description of a task that survives process restarts.
 *
 * <p>An instance is always valid: {@code id} and {@code handlerId} must not be blank, {@code payload} must not be
 * null, {@code scheduledAt} is normalized to whole milliseconds, and {@code interval} must be a non-negative whole
 * number of milliseconds. A non-zero interval is required unless the policy is {@link MissedRunPolicy#RUN_ONCE},
 * which allows the zero interval of a one-shot task. Use {@link #once} or {@link #repeating} to create instances.</p>
 *
 * @param id          stable identifier of this task, unique within its store and never blank
 * @param handlerId   identifier of the handler that executes the task, never blank
 * @param payload     opaque handler-specific data, never null and possibly empty
 * @param scheduledAt next run instant, normalized to whole milliseconds
 * @param interval    time between runs, zero for a one-shot task or a positive whole number of milliseconds
 * @param policy      behavior when runs were missed while the process was stopped
 */
public record PersistentTask(String id, String handlerId, String payload, Instant scheduledAt, Duration interval,
                             MissedRunPolicy policy) {

    /**
     * Validates the components and normalizes the scheduled instant.
     *
     * @throws IllegalArgumentException if an identifier is blank, the interval is negative, is not a whole number
     *                                  of milliseconds or does not fit in an epoch millisecond value, the interval
     *                                  is zero for a repeating task, or {@code scheduledAt} does not fit in an
     *                                  epoch millisecond value
     * @throws NullPointerException     if an identifier, payload, scheduled instant, interval or policy is null
     */
    public PersistentTask {
        id = requireNonBlank(id, "id");
        handlerId = requireNonBlank(handlerId, "handlerId");
        payload = Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(scheduledAt, "scheduledAt");
        scheduledAt = normalize(scheduledAt);
        Objects.requireNonNull(interval, "interval");
        policy = Objects.requireNonNull(policy, "policy");
        validateInterval(interval, policy);
    }

    /**
     * Creates a one-shot task that runs once at the given instant under {@link MissedRunPolicy#RUN_ONCE}.
     *
     * @param id          stable identifier of this task, unique within its store
     * @param handlerId   identifier of the handler that executes the task
     * @param payload     opaque handler-specific data, never null and possibly empty
     * @param scheduledAt instant at which the task is due
     * @return a one-shot task with a zero interval
     * @throws IllegalArgumentException if an identifier is blank or {@code scheduledAt} does not fit in an
     *                                  epoch millisecond value
     * @throws NullPointerException     if an identifier, payload or scheduled instant is null
     */
    public static PersistentTask once(String id, String handlerId, String payload, Instant scheduledAt) {
        return new PersistentTask(id, handlerId, payload, scheduledAt, Duration.ZERO, MissedRunPolicy.RUN_ONCE);
    }

    /**
     * Creates a task that repeats on a fixed interval aligned to its first run.
     *
     * @param id        stable identifier of this task, unique within its store
     * @param handlerId identifier of the handler that executes the task
     * @param payload   opaque handler-specific data, never null and possibly empty
     * @param firstRun  instant of the first run that anchors the schedule
     * @param interval  positive time between runs, a whole number of milliseconds
     * @param policy    behavior when runs were missed while the process was stopped
     * @return a repeating task with the given schedule and policy
     * @throws IllegalArgumentException if an identifier is blank, the interval is zero, negative, not a whole number
     *                                  of milliseconds or does not fit in an epoch millisecond value, or
     *                                  {@code firstRun} does not fit in an epoch millisecond value
     * @throws NullPointerException     if an identifier, payload, first run, interval or policy is null
     */
    public static PersistentTask repeating(String id, String handlerId, String payload, Instant firstRun,
                                           Duration interval, MissedRunPolicy policy) {
        Objects.requireNonNull(interval, "interval");
        if (interval.isZero()) {
            throw new IllegalArgumentException("A repeating task must have a positive interval");
        }
        return new PersistentTask(id, handlerId, payload, firstRun, interval, policy);
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static Instant normalize(Instant instant) {
        try {
            return Instant.ofEpochMilli(instant.toEpochMilli());
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("scheduledAt does not fit in an epoch millisecond value", exception);
        }
    }

    private static void validateInterval(Duration interval, MissedRunPolicy policy) {
        if (interval.isNegative()) {
            throw new IllegalArgumentException("The interval must not be negative but was " + interval);
        }
        long millis;
        try {
            millis = interval.toMillis();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("The interval must fit in an epoch millisecond value", exception);
        }
        if (interval.compareTo(Duration.ofMillis(millis)) != 0) {
            throw new IllegalArgumentException("The interval must be a whole number of milliseconds but was "
                    + interval);
        }
        if (millis == 0 && policy != MissedRunPolicy.RUN_ONCE) {
            throw new IllegalArgumentException("A repeating task must have a positive interval");
        }
    }
}
