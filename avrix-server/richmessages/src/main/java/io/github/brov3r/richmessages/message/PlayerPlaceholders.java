package io.github.brov3r.richmessages.message;

import java.util.Map;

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
     * Formats a player ping.
     *
     * @param ping ping in milliseconds, or a negative value when unavailable
     * @return ping text, or {@link #UNKNOWN} when the ping is unavailable
     */
    static String ping(int ping) {
        return ping < 0 ? UNKNOWN : Integer.toString(ping);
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
