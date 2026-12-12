package com.avrix.api.network;

import java.util.List;
import java.util.Objects;

/**
 * Describes a requested administrative kick of a connection.
 *
 * @param targetUsername in-game username selected by the administrator
 * @param affectedSlots named slots on the same connection before the request, in slot order
 */
public record PlayerKickedEvent(String targetUsername, List<ConnectionPlayerSlot> affectedSlots) {

    /**
     * Creates an immutable snapshot for an administrative kick.
     *
     * @param targetUsername in-game username selected by the administrator
     * @param affectedSlots named slots on the same connection before the request
     */
    public PlayerKickedEvent {
        Objects.requireNonNull(targetUsername, "Kick target cannot be null");
        affectedSlots = List.copyOf(affectedSlots);
    }
}
