package com.avrix.api.mixins.common;

/**
 * Internal access to the population manager's lifecycle and current chunk limits.
 * Callers must hold the population manager's monitor.
 */
public interface ZombiePopulationAccess {

    /**
     * Checks whether native population setup completed and shutdown has not begun.
     *
     * @return whether the native population accepts requests
     */
    boolean avrixIsPopulationReady();

    /**
     * Returns the current minimum population limit.
     *
     * @return minimum zombies per chunk
     */
    float avrixGetMinPerChunk();

    /**
     * Returns the current maximum population limit.
     *
     * @return maximum zombies per chunk
     */
    float avrixGetMaxPerChunk();
}
