package io.github.brov3r.richmessages.message;

import com.avrix.api.utils.PlayerLookupUtils;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;

/**
 * Identity fields used to match role and player message overrides.
 *
 * @param username account username, or an empty string when unknown
 * @param steamId  SteamID64 value, or {@code 0} when unavailable
 * @param roleName assigned role name, or an empty string when unavailable
 */
public record PlayerIdentity(String username, long steamId, String roleName) {

    /**
     * Creates an identity with normalized strings.
     *
     * @param username account username; {@code null} becomes an empty string
     * @param steamId  SteamID64 value, or {@code 0} when unavailable
     * @param roleName assigned role name; {@code null} becomes an empty string
     */
    public PlayerIdentity {
        username = username == null ? "" : username;
        roleName = roleName == null ? "" : roleName;
    }

    /**
     * Builds an identity from an online player.
     *
     * @param player player to read, or {@code null}
     * @return identity, or {@code null} when the player is {@code null}
     */
    public static PlayerIdentity of(IsoPlayer player) {
        if (player == null) {
            return null;
        }
        Role role = player.getRole();
        String roleName = role == null ? "" : role.getName();
        return new PlayerIdentity(
                player.getUsername(),
                PlayerPlaceholders.steamId(PlayerLookupUtils.getSteamId(player)),
                roleName
        );
    }
}
