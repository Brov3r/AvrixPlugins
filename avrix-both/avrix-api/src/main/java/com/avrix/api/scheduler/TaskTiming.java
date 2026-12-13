package com.avrix.api.scheduler;

/**
 * Computes persistence timing decisions for {@link PersistentTask} instances.
 */
final class TaskTiming {

    /**
     * Prevents instantiation of this static timing helper.
     *
     * @throws UnsupportedOperationException always
     */
    private TaskTiming() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated");
    }

    /**
     * Reports whether a run that became due before startup must be dropped instead of executed.
     * Only {@link MissedRunPolicy#SKIP} drops such a run; a task that is merely late within the current session,
     * with its scheduled instant at or after startup, is still executed.
     *
     * @param task          task being evaluated
     * @param startedMillis scheduler start time in epoch milliseconds
     * @return whether the run scheduled before startup is skipped
     */
    static boolean skip(PersistentTask task, long startedMillis) {
        return task.policy() == MissedRunPolicy.SKIP && task.scheduledAt().toEpochMilli() < startedMillis;
    }

    /**
     * Computes the next scheduled run in epoch milliseconds.
     *
     * <p>A task without an interval is finished, {@link MissedRunPolicy#CATCH_UP} advances by exactly one interval,
     * and the other policies jump to the first aligned instant strictly after the later of the current time and
     * the scheduled instant. The computation is constant time and never overflows.</p>
     *
     * @param task      task to advance
     * @param nowMillis current time in epoch milliseconds
     * @return the next run in epoch milliseconds, or {@code null} when the task is finished or no later instant
     *         fits in an epoch millisecond value
     */
    static Long next(PersistentTask task, long nowMillis) {
        long intervalMillis = task.interval().toMillis();
        long scheduledMillis = task.scheduledAt().toEpochMilli();
        if (intervalMillis == 0) {
            return null;
        }
        if (task.policy() == MissedRunPolicy.CATCH_UP) {
            return addExact(scheduledMillis, intervalMillis);
        }
        long threshold = Math.max(nowMillis, scheduledMillis);
        // Work with residues so that the difference between a distant instant and the schedule cannot overflow.
        long phase = Math.floorMod(
                Math.floorMod(threshold, intervalMillis) - Math.floorMod(scheduledMillis, intervalMillis),
                intervalMillis);
        try {
            return Math.addExact(threshold, intervalMillis - phase);
        } catch (ArithmeticException exception) {
            return null;
        }
    }

    private static Long addExact(long left, long right) {
        try {
            return Math.addExact(left, right);
        } catch (ArithmeticException exception) {
            return null;
        }
    }
}
