package com.avrix.api.events;

/**
 * Describes a phase of a native server save. A normal return does not certify durability or the
 * success of individual writes.
 *
 * @param phase current phase of the save call
 * @param shutdown whether the save is part of native server shutdown
 * @param elapsedNanos elapsed time in the save call, or zero when it is starting
 */
public record ServerSavePhaseEvent(Phase phase, boolean shutdown, long elapsedNanos) {

    /**
     * Identifies when the notification was sent relative to the native save call.
     */
    public enum Phase {
        /** The save call is about to begin. */
        STARTED,
        /** The save call returned normally. */
        RETURNED
    }
}
