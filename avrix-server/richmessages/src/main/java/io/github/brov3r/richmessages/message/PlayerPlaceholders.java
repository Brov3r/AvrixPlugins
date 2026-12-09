package io.github.brov3r.richmessages.message;

import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Formats subject-specific placeholder values shared by every message type.
 */
final class PlayerPlaceholders {
    static final String UNKNOWN = "Unknown";

    private PlayerPlaceholders() {
        throw new UnsupportedOperationException("Static utility class cannot be instantiated");
    }

    /**
     * Writes role, ping, and SteamID placeholders into a message context.
     *
     * @param context   message placeholder map
     * @param prefix    optional placeholder prefix such as {@code ATTACKER}; empty for the subject
     * @param roleName  role name, or {@code null}
     * @param ping      ping in milliseconds, or a negative value when unavailable
     * @param steamId   player SteamID, or {@code 0} in nosteam mode
     */
    static void put(Map<String, String> context, String prefix, String roleName, int ping, long steamId) {
        String keyPrefix = prefix == null || prefix.isBlank() ? "" : prefix + "_";
        context.put(keyPrefix + "ROLE", role(roleName));
        context.put(keyPrefix + "PING", ping(ping));
        context.put(keyPrefix + "STEAMID", steamId(steamId));
    }

    /**
     * Writes unknown role, ping, and SteamID placeholders into a message context.
     *
     * @param context message placeholder map
     * @param prefix  optional placeholder prefix such as {@code VICTIM}; empty for the subject
     */
    static void putUnknown(Map<String, String> context, String prefix) {
        put(context, prefix, null, -1, 0L);
    }

    /**
     * Formats a SteamID64 value.
     *
     * @param steamId player SteamID, or {@code 0} in nosteam mode
     * @return SteamID text, or {@link #UNKNOWN} when no SteamID is available
     */
    static String steamId(long steamId) {
        return steamId <= 0 ? UNKNOWN : Long.toString(steamId);
    }

    /**
     * Parses an unsigned SteamID returned by the Avrix API.
     *
     * @param value unsigned SteamID text, or empty when the game has no SteamID
     * @return parsed SteamID, or {@code 0} when the value is absent or malformed
     */
    static long steamId(Optional<String> value) {
        if (value == null || value.isEmpty()) {
            return 0L;
        }
        try {
            return Long.parseUnsignedLong(value.get().trim());
        } catch (NumberFormatException exception) {
            return 0L;
        }
    }

    /**
     * Formats a player ping.
     *
     * @param ping ping in milliseconds, or a negative value when unavailable
     * @return ping text, or {@link #UNKNOWN} when the ping is unavailable
     */
    static String ping(int ping) {
        return ping < 0 ? UNKNOWN : Integer.toString(ping);
    }

    /**
     * Resolves a connection ping with a safe unknown fallback.
     *
     * @param lastPing ping reported by the player connection, or empty when offline
     * @return ping in milliseconds, or {@code -1} when unavailable
     */
    static int connectionPing(OptionalInt lastPing) {
        return lastPing == null ? -1 : lastPing.orElse(-1);
    }

    /**
     * Formats a role name.
     *
     * @param roleName role name, or {@code null}
     * @return role name, or {@link #UNKNOWN} when no role is assigned
     */
    static String role(String roleName) {
        return roleName == null || roleName.isBlank() ? UNKNOWN : roleName;
    }
}
