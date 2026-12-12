package com.avrix.api.network;

import java.util.List;
import java.util.Objects;

/**
 * Describes a server request to close an admitted connection.
 *
 * @param reason classification of the server's request
 * @param affectedSlots named slots on the connection before the request, in slot order
 */
public record ServerDisconnectRequestedEvent(Reason reason, List<ConnectionPlayerSlot> affectedSlots) {

    /**
     * Creates an immutable snapshot for a server disconnect request.
     *
     * @param reason classification of the server's request
     * @param affectedSlots named slots on the connection before the request
     */
    public ServerDisconnectRequestedEvent {
        Objects.requireNonNull(reason, "Disconnect reason cannot be null");
        affectedSlots = List.copyOf(affectedSlots);
    }

    /**
     * Server lifecycle actions that request per-connection disconnection.
     */
    public enum Reason {
        /** The server was explicitly closed to connections. */
        SERVER_CLOSED
    }
}
