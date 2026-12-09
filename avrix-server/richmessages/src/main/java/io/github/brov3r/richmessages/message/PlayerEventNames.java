package io.github.brov3r.richmessages.message;

/**
 * Custom server event names used by the player lifecycle listener.
 */
final class PlayerEventNames {
    static final String PLAYER_CONNECTED = "OnPlayerConnected";
    static final String PLAYER_DISCONNECT = "OnPlayerDisconnect";

    private PlayerEventNames() {
        throw new UnsupportedOperationException("Static utility class cannot be instantiated");
    }
}
