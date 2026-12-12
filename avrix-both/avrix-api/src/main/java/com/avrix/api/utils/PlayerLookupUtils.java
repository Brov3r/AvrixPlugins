package com.avrix.api.utils;

import com.avrix.api.permissions.PermissionsManager;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Server-side helpers for querying online {@link IsoPlayer} instances.
 * <p>
 * List results are immutable snapshots. Run queries on the server thread for a
 * consistent view of the player roster and player state.
 */
public final class PlayerLookupUtils {

    private PlayerLookupUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Returns an immutable snapshot of all online players.
     *
     * @return online players, or an empty list when the server is not running
     */
    public static List<IsoPlayer> getOnlinePlayers() {
        return collectOnlinePlayers(player -> true);
    }

    /**
     * Returns the number of online players.
     *
     * @return online player count
     */
    public static int getOnlinePlayerCount() {
        int count = 0;
        for (IsoPlayer player : onlinePlayersForQuery()) {
            if (player != null) {
                count++;
            }
        }
        return count;
    }

    /**
     * Finds an online player by username, ignoring surrounding whitespace.
     * <p>
     * An exact spelling takes precedence. A case-insensitive match is accepted
     * only when it identifies a single online player.
     *
     * @param username target username
     * @return matching player, or empty if the name is missing or ambiguous
     */
    public static Optional<IsoPlayer> getPlayerByUsername(String username) {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }

        return Optional.ofNullable(findByUsername(username.strip(), null));
    }

    /**
     * Finds all online players whose username contains the given text.
     * <p>
     * The comparison is case-insensitive and surrounding whitespace is ignored.
     *
     * @param usernamePart username fragment
     * @return matching players in server iteration order, or an empty list
     */
    public static List<IsoPlayer> getPlayersByUsernamePart(String usernamePart) {
        if (usernamePart == null || usernamePart.isBlank()) {
            return List.of();
        }

        String needle = usernamePart.strip().toLowerCase(Locale.ROOT);
        return collectOnlinePlayers(player -> usernameContains(player, needle));
    }

    /**
     * Finds the first online player whose username contains the given text.
     *
     * @param usernamePart username fragment
     * @return first matching player, or empty if no player matches
     * @see #getPlayersByUsernamePart(String)
     */
    public static Optional<IsoPlayer> getPlayerByUsernamePart(String usernamePart) {
        if (usernamePart == null || usernamePart.isBlank()) {
            return Optional.empty();
        }

        String needle = usernamePart.strip().toLowerCase(Locale.ROOT);
        return findOnlinePlayer(player -> usernameContains(player, needle));
    }

    /**
     * Finds an online player by the network online identifier.
     *
     * @param onlineId short online identifier assigned by the server
     * @return matching player, or empty if no player has that identifier
     */
    public static Optional<IsoPlayer> getPlayerByOnlineId(short onlineId) {
        if (GameServer.server && onServerThread() && onlineId >= 0) {
            // PZ assigns unique IDs, but updates the roster, index and entity separately.
            IsoPlayer indexed = GameServer.IDToPlayerMap.get(onlineId);
            if (indexed != null && indexed.getOnlineID() == onlineId && GameServer.Players.contains(indexed)) {
                return Optional.of(indexed);
            }
        }
        return findOnlinePlayer(player -> player.getOnlineID() == onlineId);
    }

    /**
     * Finds an online player by 64-bit SteamID.
     *
     * @param steamId SteamID64 value
     * @return matching player, or empty if no player has that SteamID
     */
    public static Optional<IsoPlayer> getPlayerBySteamId(long steamId) {
        if (steamId == 0L) {
            return Optional.empty();
        }

        return findOnlinePlayer(player -> resolveSteamId(player) == steamId);
    }

    /**
     * Finds an online player by an unsigned 64-bit SteamID string.
     *
     * @param steamId SteamID64 as an unsigned decimal string
     * @return matching player, or empty if the value is invalid or no player matches
     */
    public static Optional<IsoPlayer> getPlayerBySteamId(String steamId) {
        if (steamId == null || steamId.isBlank()) {
            return Optional.empty();
        }

        try {
            return getPlayerBySteamId(Long.parseUnsignedLong(steamId.strip()));
        } catch (NumberFormatException _) {
            return Optional.empty();
        }
    }

    /**
     * Finds all online players assigned to the given role.
     * <p>
     * Role names are compared case-insensitively.
     *
     * @param roleName role name
     * @return matching players, or an empty list
     */
    public static List<IsoPlayer> getPlayersByRole(String roleName) {
        if (roleName == null || roleName.isBlank()) {
            return List.of();
        }

        String cleanName = roleName.strip();
        return collectOnlinePlayers(player -> {
            Role role = player.getRole();
            return role != null && cleanName.equalsIgnoreCase(role.getName());
        });
    }

    /**
     * Finds all online players assigned to the given role.
     *
     * @param role target role
     * @return matching players, or an empty list when {@code role} is {@code null}
     */
    public static List<IsoPlayer> getPlayersByRole(Role role) {
        return role != null ? getPlayersByRole(role.getName()) : List.of();
    }

    /**
     * Finds all online players possessing a native Project Zomboid capability.
     *
     * @param capability target capability
     * @return matching players, or an empty list
     */
    public static List<IsoPlayer> getPlayersWithCapability(Capability capability) {
        if (capability == null || capability == Capability.None) {
            return List.of();
        }

        return collectOnlinePlayers(player -> PermissionsManager.hasCapability(player, capability));
    }

    /**
     * Finds all online players possessing a custom permission node.
     *
     * @param permissionNode permission node or capability name
     * @return matching players, or an empty list
     */
    public static List<IsoPlayer> getPlayersWithPermission(String permissionNode) {
        if (permissionNode == null || permissionNode.isBlank()) {
            return List.of();
        }

        return collectOnlinePlayers(player -> PermissionsManager.hasPermission(player, permissionNode));
    }

    /**
     * Checks whether the given player instance is currently online.
     *
     * @param player player to check
     * @return {@code true} if the instance or an unambiguous username match is online
     */
    public static boolean isOnline(IsoPlayer player) {
        return player != null && findByUsername(player.getUsername(), player) != null;
    }

    private static IsoPlayer findByUsername(String username, IsoPlayer identity) {
        IsoPlayer caseInsensitiveMatch = null;
        boolean ambiguous = false;
        for (IsoPlayer player : onlinePlayersForQuery()) {
            if (player == null) {
                continue;
            }
            if (player == identity) {
                return player;
            }
            String playerName = player.getUsername();
            if (playerName == null || username == null) {
                continue;
            }
            if (username.equals(playerName)) {
                return player;
            }
            if (player != caseInsensitiveMatch && username.equalsIgnoreCase(playerName)) {
                ambiguous |= caseInsensitiveMatch != null;
                caseInsensitiveMatch = player;
            }
        }
        return ambiguous ? null : caseInsensitiveMatch;
    }

    private static boolean usernameContains(IsoPlayer player, String needle) {
        String username = player.getUsername();
        return username != null && username.toLowerCase(Locale.ROOT).contains(needle);
    }

    private static List<IsoPlayer> collectOnlinePlayers(Predicate<IsoPlayer> matches) {
        List<IsoPlayer> result = new ArrayList<>();
        for (IsoPlayer player : onlinePlayersForQuery()) {
            if (player != null && matches.test(player)) {
                result.add(player);
            }
        }
        return result.isEmpty() ? List.of() : Collections.unmodifiableList(result);
    }

    private static Optional<IsoPlayer> findOnlinePlayer(Predicate<IsoPlayer> matches) {
        for (IsoPlayer player : onlinePlayersForQuery()) {
            if (player != null && matches.test(player)) {
                return Optional.of(player);
            }
        }
        return Optional.empty();
    }

    private static List<IsoPlayer> onlinePlayersForQuery() {
        if (!GameServer.server) {
            return List.of();
        }
        // Off-thread callers can only get a best-effort copy of PZ's unsynchronized list.
        return onServerThread() ? GameServer.Players : new ArrayList<>(GameServer.Players);
    }

    private static boolean onServerThread() {
        return Thread.currentThread() == GameServer.mainThread;
    }

    /**
     * Resolves the unsigned 64-bit SteamID of a player.
     * <p>
     * When the player entity has no SteamID, the owning network connection is consulted.
     *
     * @param player target player
     * @return unsigned SteamID64 string, or empty when unavailable
     */
    public static Optional<String> getSteamId(IsoPlayer player) {
        long steamId = resolveSteamId(player);
        return steamId == 0L ? Optional.empty() : Optional.of(Long.toUnsignedString(steamId));
    }

    /**
     * Resolves the network connection that owns the given player.
     *
     * @param player target player
     * @return owning connection, or empty when the player is not connected
     */
    public static Optional<UdpConnection> getConnection(IsoPlayer player) {
        if (player == null || !GameServer.server || GameServer.udpEngine == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(GameServer.getConnectionFromPlayer(player));
    }

    /**
     * Resolves the SteamID from the player entity or its connection.
     *
     * @param player target player
     * @return SteamID64 value, or {@code 0} when unavailable
     */
    private static long resolveSteamId(IsoPlayer player) {
        if (player == null) {
            return 0L;
        }

        long steamId = player.getSteamID();
        if (steamId != 0L) {
            return steamId;
        }

        UdpConnection connection = getConnection(player).orElse(null);
        return connection != null ? connection.getSteamId() : 0L;
    }
}
