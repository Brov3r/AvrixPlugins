package com.avrix.api.mixins.server;

/**
 * Internal access to the server climate manager's transient precipitation controls.
 */
public interface ClimatePrecipitationAccess {

    /**
     * Forces liquid precipitation while remembering the previous admin precipitation settings.
     *
     * @param intensity positive rain intensity in the range {@code 0-1}
     */
    void avrixStartRain(float intensity);

    /**
     * Suppresses the current underlying liquid precipitation after forced rain is released.
     */
    void avrixSuppressCurrentRain();

    /**
     * Stops the active weather period and thunder while preserving unrelated climate settings.
     */
    void avrixStopWeather();
}
