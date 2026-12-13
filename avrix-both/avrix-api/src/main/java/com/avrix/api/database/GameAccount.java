package com.avrix.api.database;

/**
 * One whitelist account of a player, as stored by Project Zomboid Build 42.
 *
 * @param id          numeric identifier of the whitelist row
 * @param username    login name of the account, or null when the stored row has none, which can
 *                    happen for malformed legacy entries returned by a Steam identifier lookup
 * @param displayName display name shown in game, or null when the account has none
 * @param steamId     Steam identifier of the account, or null when the account has none
 * @param roleId      numeric identifier of the assigned role, or 0 when no role is assigned
 * @param roleName    name of the assigned role, or null when no role is assigned
 */
public record GameAccount(long id, String username, String displayName, String steamId, int roleId,
        String roleName) {
}
