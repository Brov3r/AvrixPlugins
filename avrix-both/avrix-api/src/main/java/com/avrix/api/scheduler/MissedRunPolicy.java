package com.avrix.api.scheduler;

/**
 * Describes how a persistent task treats runs that became due while the process was stopped.
 */
public enum MissedRunPolicy {

    /**
     * Executes at most one due run and then resumes the fixed schedule; a task without an interval is removed
     * after that run.
     */
    RUN_ONCE,

    /**
     * Drops runs that became due before startup and resumes at the first aligned instant after the current time.
     */
    SKIP,

    /**
     * Executes every missed run in order, one interval apart, until the schedule reaches the current time.
     */
    CATCH_UP
}
