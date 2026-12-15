package io.github.brov3r.citizens.api;

/**
 * Outcome of a citizen activity request.
 */
public enum ActivityResult {
    /** Activity was accepted as a simulation without real world or inventory effects. */
    SIMULATED,
    /** Activity was performed with real world or inventory effects. */
    PERFORMED,
    /** Activity was rejected and had no effect. */
    REFUSED
}
