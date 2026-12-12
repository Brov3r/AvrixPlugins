package com.avrix.api.network;

import java.util.Objects;

/**
 * Describes an admission rejection without exposing the connection or the login identity.
 *
 * @param reason classification of the server's admission decision
 * @param scope whether the whole connection or only an additional local slot was rejected
 */
public record ConnectionRejectedEvent(Reason reason, Scope scope) {

    /**
     * Creates a notification for an admission decision.
     *
     * @param reason classification of the server's admission decision
     * @param scope whether the whole connection or only an additional local slot was rejected
     */
    public ConnectionRejectedEvent {
        Objects.requireNonNull(reason, "Rejection reason cannot be null");
        Objects.requireNonNull(scope, "Rejection scope cannot be null");
    }

    /**
     * Stable, non-localized admission outcomes used by server listeners.
     */
    public enum Reason {
        /** The server was closed to incoming connections. */
        SERVER_CLOSED,
        /** No connection slot was available. */
        SERVER_FULL,
        /** The server declined a connection while busy. */
        SERVER_BUSY,
        /** The account was already connected. */
        ALREADY_CONNECTED,
        /** The game denied admission without a public reason category. */
        DENIED,
        /** A temporary moderation restriction prevented admission. */
        TEMPORARY_MODERATION
    }

    /**
     * Part of the session affected by an admission rejection.
     */
    public enum Scope {
        /** The connection as a whole was rejected. */
        CONNECTION,
        /** The refusal affected an additional local player without requesting connection closure. */
        LOCAL_SLOT
    }
}
