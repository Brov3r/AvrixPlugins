package com.avrix.api.ui;

/**
 * Describes why the overlay became available or unavailable.
 */
public enum OverlayAvailabilityReason {
    /**
     * The first overlay generation received its initial viewport.
     */
    INITIALIZED,
    /**
     * A display replacement retired the old generation or made its successor ready.
     */
    RECREATED,
    /**
     * An already available overlay was disabled after a failure.
     */
    FAILED,
    /**
     * The render loop permanently closed the overlay.
     */
    SHUTDOWN
}
