package com.avrix.api.network;

import java.util.Objects;

/**
 * Identifies an occupied local player slot in a connection snapshot.
 *
 * @param index zero-based local player slot
 * @param username in-game username assigned to the slot
 */
public record ConnectionPlayerSlot(int index, String username) {

    /**
     * Creates a snapshot of a named player slot.
     *
     * @param index zero-based local player slot
     * @param username in-game username assigned to the slot
     */
    public ConnectionPlayerSlot {
        Objects.requireNonNull(username, "Slot username cannot be null");
    }
}
