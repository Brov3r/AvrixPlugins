package io.github.brov3r.citizens.api;

import io.github.brov3r.citizens.npc.Citizen;

/**
 * Names and argument contracts of events published by the Citizens plugin.
 * <p>
 * Citizen lifecycle events carry one immutable {@link Citizen} snapshot as their single argument.
 * {@link #READY} carries the registered {@link CitizensApi}, and dialogue events carry one
 * {@link DialogueContext}. Listeners are invoked synchronously by the Avrix event manager from
 * {@code CitizenService}; internal state has already been updated before publication.
 */
public final class CitizensEvents {

    /**
     * Published after the Citizens API is ready for use by other plugins.
     * <p>
     * The single argument is the registered {@link CitizensApi} instance.
     */
    public static final String READY = "Citizens_Ready";

    /**
     * Published after a citizen was created or spawned and its persistence was requested.
     * <p>
     * The single argument is the immutable {@code Citizen} snapshot that was stored.
     */
    public static final String CREATED = "Citizens_Created";

    /**
     * Published after a citizen was removed from the world and its deletion was requested.
     * <p>
     * The single argument is the immutable {@code Citizen} snapshot that was removed.
     */
    public static final String REMOVED = "Citizens_Removed";

    /**
     * Published after a non-lethal hit reduced a citizen's health and requested persistence.
     * <p>
     * The single argument is the immutable {@code Citizen} snapshot with the remaining health.
     * Lethal hits publish {@link #DIED} instead.
     */
    public static final String DAMAGED = "Citizens_Damaged";

    /**
     * Published after a citizen died from lethal damage and its death presentation started.
     * <p>
     * The single argument is the immutable {@code Citizen} snapshot at the time of death.
     */
    public static final String DIED = "Citizens_Died";

    /**
     * Published after a citizen finished an approaching navigation successfully.
     * <p>
     * The single argument is the immutable {@code Citizen} snapshot at its final position.
     */
    public static final String ARRIVED = "Citizens_Arrived";

    /**
     * Published after an approaching navigation was blocked or stopped by a navigation error.
     * <p>
     * The single argument is the immutable {@code Citizen} snapshot at its last position.
     */
    public static final String PATH_FAILED = "Citizens_PathFailed";

    /**
     * Published when a citizen starts a dialogue.
     * <p>
     * The single argument is the {@link DialogueContext} published by the dialogue subsystem.
     */
    public static final String DIALOGUE_STARTED = "Citizens_DialogueStarted";

    /**
     * Published when a citizen ends a dialogue.
     * <p>
     * The single argument is the {@link DialogueContext} published by the dialogue subsystem.
     */
    public static final String DIALOGUE_ENDED = "Citizens_DialogueEnded";

    /**
     * Prevents instantiation of the event name constants holder.
     *
     * @throws UnsupportedOperationException always
     */
    private CitizensEvents() {
        throw new UnsupportedOperationException("This is a constants class and cannot be instantiated.");
    }
}
