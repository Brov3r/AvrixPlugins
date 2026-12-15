package com.avrix.api.utils;

import com.avrix.api.network.ServerConnectionEventDispatcher;
import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.utils.ModerationDatabase.Account;
import com.avrix.api.utils.TemporarySanctionStore.Kind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.core.logger.LoggerManager;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.core.znet.SteamUtils;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.ServerWorldDatabase;
import zombie.network.Userlog;
import zombie.network.packets.character.ChangePlayerStatsPacket;

import java.net.InetAddress;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Server-side helpers for common moderation actions: kick, ban and chat mute.
 * <p>
 * Server mutations should run on the game thread. Overloads that accept an
 * {@code actor} verify the relevant capability through the Avrix permissions system;
 * overloads without an actor are intended for trusted plugin or console code. The
 * vanilla protection capabilities are checked for the account and for identifiable
 * affected connections. An offline IP address cannot be associated with an account by the game.
 */
public final class ModerationActionUtils {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModerationActionUtils.class);
    private static final String ISSUED_BY = "Avrix";

    private ModerationActionUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Kicks an online player.
     *
     * @param player target player
     * @param reason kick reason shown to the player, or {@code null} for the default message
     * @return {@code true} if the player was kicked
     */
    public static boolean kickPlayer(IsoPlayer player, String reason) {
        if (player == null || !GameServer.server) {
            return false;
        }
        UdpConnection connection = PlayerLookupUtils.getConnection(player).orElse(null);
        return connection != null && kickConnection(player, connection, reason);
    }

    /**
     * Kicks an online player by username.
     *
     * @param username target username
     * @param reason   kick reason shown to the player, or {@code null} for the default message
     * @return {@code true} if the player was found and kicked
     */
    public static boolean kickPlayer(String username, String reason) {
        return PlayerLookupUtils.getPlayerByUsername(username)
                .map(player -> kickPlayer(player, reason))
                .orElse(false);
    }

    /**
     * Kicks an online player after checking the actor's capability.
     *
     * @param actor  player performing the action
     * @param target target player
     * @param reason kick reason
     * @return {@code true} if the actor is allowed and the player was kicked
     */
    public static boolean kickPlayer(IsoPlayer actor, IsoPlayer target, String reason) {
        return PermissionsManager.hasCapability(actor, Capability.KickUser)
                && kickPlayer(target, reason);
    }

    /**
     * Kicks an online player by username after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param username target username
     * @param reason   kick reason
     * @return {@code true} if the actor is allowed and the player was kicked
     */
    public static boolean kickPlayer(IsoPlayer actor, String username, String reason) {
        return PermissionsManager.hasCapability(actor, Capability.KickUser)
                && kickPlayer(username, reason);
    }

    /**
     * Bans a user account by username and disconnects the player if online.
     *
     * @param username target username
     * @param reason   ban reason stored in the user log
     * @return whether the registered account ban was recorded
     */
    public static ModerationResult banPlayer(String username, String reason) {
        return setUserBanned(username, reason, true);
    }

    /**
     * Removes a username ban.
     *
     * @param username target username
     * @return whether an account with the banned role was restored to the default user role
     */
    public static ModerationResult unbanPlayer(String username) {
        return setUserBanned(username, "", false);
    }

    /**
     * Bans a user account after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param username target username
     * @param reason   ban reason
     * @return action result
     */
    public static ModerationResult banPlayer(IsoPlayer actor, String username, String reason) {
        return PermissionsManager.hasCapability(actor, Capability.BanUnbanUser)
                ? banPlayer(username, reason)
                : ModerationResult.failure("Insufficient permissions");
    }

    /**
     * Removes a username ban after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param username target username
     * @return action result
     */
    public static ModerationResult unbanPlayer(IsoPlayer actor, String username) {
        return PermissionsManager.hasCapability(actor, Capability.BanUnbanUser)
                ? unbanPlayer(username)
                : ModerationResult.failure("Insufficient permissions");
    }

    /**
     * Bans a SteamID and disconnects linked accounts if online.
     *
     * @param steamId unsigned SteamID64 string
     * @param reason  ban reason
     * @return whether the SteamID ban was recorded
     */
    public static ModerationResult banSteamId(String steamId, String reason) {
        return setSteamIdBanned(steamId, reason, true);
    }

    /**
     * Removes a SteamID ban.
     *
     * @param steamId unsigned SteamID64 string
     * @return whether the SteamID ban was removed
     */
    public static ModerationResult unbanSteamId(String steamId) {
        return setSteamIdBanned(steamId, "", false);
    }

    /**
     * Bans a SteamID after checking the actor's capability.
     *
     * @param actor   player performing the action
     * @param steamId unsigned SteamID64 string
     * @param reason  ban reason
     * @return action result
     */
    public static ModerationResult banSteamId(IsoPlayer actor, String steamId, String reason) {
        return PermissionsManager.hasCapability(actor, Capability.BanUnbanUser)
                ? banSteamId(steamId, reason)
                : ModerationResult.failure("Insufficient permissions");
    }

    /**
     * Removes a SteamID ban after checking the actor's capability.
     *
     * @param actor   player performing the action
     * @param steamId unsigned SteamID64 string
     * @return action result
     */
    public static ModerationResult unbanSteamId(IsoPlayer actor, String steamId) {
        return PermissionsManager.hasCapability(actor, Capability.BanUnbanUser)
                ? unbanSteamId(steamId)
                : ModerationResult.failure("Insufficient permissions");
    }

    /**
     * Bans an IP address.
     *
     * @param ip     IP address
     * @param reason ban reason
     * @return whether the address-only ban was recorded
     */
    public static ModerationResult banIp(String ip, String reason) {
        return setIpBanned(ip, reason, true);
    }

    /**
     * Removes an IP ban.
     *
     * @param ip IP address
     * @return whether an address-only ban was removed
     */
    public static ModerationResult unbanIp(String ip) {
        return setIpBanned(ip, "", false);
    }

    /**
     * Bans an IP address after checking the actor's capability.
     *
     * @param actor  player performing the action
     * @param ip     IP address
     * @param reason ban reason
     * @return action result
     */
    public static ModerationResult banIp(IsoPlayer actor, String ip, String reason) {
        return PermissionsManager.hasCapability(actor, Capability.BanUnbanUser)
                ? banIp(ip, reason)
                : ModerationResult.failure("Insufficient permissions");
    }

    /**
     * Removes an IP ban after checking the actor's capability.
     *
     * @param actor player performing the action
     * @param ip    IP address
     * @return action result
     */
    public static ModerationResult unbanIp(IsoPlayer actor, String ip) {
        return PermissionsManager.hasCapability(actor, Capability.BanUnbanUser)
                ? unbanIp(ip)
                : ModerationResult.failure("Insufficient permissions");
    }

    /**
     * Bans the IP address currently used by an online player.
     *
     * @param username target username
     * @param reason   ban reason
     * @return whether the address ban associated with the account was recorded
     */
    public static ModerationResult banPlayerIp(String username, String reason) {
        return setUserIpBanned(username, reason, true);
    }

    /**
     * Removes the IP ban associated with a username.
     *
     * @param username target username
     * @return whether any IP bans associated with that account were removed
     */
    public static ModerationResult unbanPlayerIp(String username) {
        return setUserIpBanned(username, "", false);
    }

    /**
     * Bans the IP address associated with a player after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param username target username
     * @param reason   ban reason
     * @return action result
     */
    public static ModerationResult banPlayerIp(IsoPlayer actor, String username, String reason) {
        return PermissionsManager.hasCapability(actor, Capability.BanUnbanUser)
                ? banPlayerIp(username, reason)
                : ModerationResult.failure("Insufficient permissions");
    }

    /**
     * Removes the IP ban associated with a username after checking the actor's capability.
     *
     * @param actor    player performing the action
     * @param username target username
     * @return action result
     */
    public static ModerationResult unbanPlayerIp(IsoPlayer actor, String username) {
        return PermissionsManager.hasCapability(actor, Capability.BanUnbanUser)
                ? unbanPlayerIp(username)
                : ModerationResult.failure("Insufficient permissions");
    }

    /**
     * Enables or disables the all-chat mute for a player.
     * <p>
     * The server blocks {@code /all} for the whole connection when any local player slot is muted.
     *
     * @param player target player
     * @param muted  {@code true} to mute, {@code false} to unmute
     * @return {@code true} if the player state was updated
     */
    public static boolean setMuted(IsoPlayer player, boolean muted) {
        if (player == null || !GameServer.server) {
            return false;
        }

        UdpConnection owner = PlayerLookupUtils.getConnection(player).orElse(null);
        TemporaryModerationUtils.updatePermanentMute(player, muted, owner);
        return true;
    }

    /**
     * Enables or disables the all-chat mute after checking the actor's capability.
     *
     * @param actor  player performing the action
     * @param player target player
     * @param muted  {@code true} to mute, {@code false} to unmute
     * @return {@code true} if the actor is allowed and the player state was updated
     */
    public static boolean setMuted(IsoPlayer actor, IsoPlayer player, boolean muted) {
        return PermissionsManager.hasCapability(actor, Capability.CanModifyPlayerStatsInThePlayerStatsUI)
                && setMuted(player, muted);
    }

    /**
     * Mutes all chat for a player after checking the actor's capability.
     *
     * @param actor  player performing the action
     * @param player target player
     * @return {@code true} if the actor is allowed and the player was muted
     */
    public static boolean mutePlayer(IsoPlayer actor, IsoPlayer player) {
        return PermissionsManager.hasCapability(actor, Capability.CanModifyPlayerStatsInThePlayerStatsUI)
                && mutePlayer(player);
    }

    /**
     * Removes the all-chat mute after checking the actor's capability.
     *
     * @param actor  player performing the action
     * @param player target player
     * @return {@code true} if the actor is allowed and the player was unmuted
     */
    public static boolean unmutePlayer(IsoPlayer actor, IsoPlayer player) {
        return PermissionsManager.hasCapability(actor, Capability.CanModifyPlayerStatsInThePlayerStatsUI)
                && unmutePlayer(player);
    }

    /**
     * Mutes all chat for a player.
     *
     * @param player target player
     * @return {@code true} if the player state was updated
     */
    public static boolean mutePlayer(IsoPlayer player) {
        return setMuted(player, true);
    }

    /**
     * Removes the all-chat mute from a player.
     *
     * @param player target player
     * @return {@code true} if the player state was updated
     */
    public static boolean unmutePlayer(IsoPlayer player) {
        return setMuted(player, false);
    }

    /**
     * Checks whether the player is blocked by a mute from sending {@code /all}.
     * Connected server players use the shared connection flag; local multiplayer clients aggregate the
     * per-player mute flags of their local players. For other players this returns the known personal mute state.
     *
     * @param player target player
     * @return {@code true} if the connection is blocked or the disconnected player has a personal mute
     */
    public static boolean isMuted(IsoPlayer player) {
        if (player == null) {
            return false;
        }
        if (!GameServer.server && GameClient.client && GameClient.connection != null && player.isLocalPlayer()) {
            return isClientConnectionMuted();
        }
        UdpConnection connection = PlayerLookupUtils.getConnection(player).orElse(null);
        return connection == null
                ? player.isAllChatMuted() || TemporaryModerationUtils.isTemporarilyMuted(player.getUsername())
                : connection.isAllChatMuted();
    }

    private static boolean isClientConnectionMuted() {
        for (int index = 0; index < IsoPlayer.numPlayers; index++) {
            IsoPlayer local = IsoPlayer.players[index];
            if (local != null && local.isAllChatMuted()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether a network connection is muted in all chat.
     *
     * @param connection target connection
     * @return {@code true} if the connection is muted
     */
    public static boolean isMuted(UdpConnection connection) {
        return connection != null && connection.isAllChatMuted();
    }

    static void syncPlayerStats(IsoPlayer player, UdpConnection owner) {
        syncPlayerStats(player, owner, player.isAllChatMuted());
    }

    static boolean syncPlayerStats(IsoPlayer player, UdpConnection owner, boolean clientMuted) {
        PacketTypes.PacketType packet = PacketTypes.PacketType.ChangePlayerStats;
        try {
            ByteBufferWriter buffer = owner.startPacket();
            boolean sent = false;
            try {
                packet.doPacket(buffer);
                int statsStart = buffer.position();
                boolean nativeMute = player.isAllChatMuted();
                ChangePlayerStatsPacket stats = new ChangePlayerStatsPacket();
                stats.setData(player);
                stats.write(buffer);
                if (clientMuted != nativeMute) {
                    setSerializedMute(buffer, statsStart, nativeMute, clientMuted);
                }
                // End the native packet directly so optional packet logging cannot fail after the lock is released.
                owner.endPacket(packet.packetPriority, packet.packetReliability, packet.orderingChannel);
                sent = true;
                return true;
            } finally {
                if (!sent) {
                    owner.cancelPacket();
                }
            }
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to synchronize mute state for '{}'", player.getUsername(), ex);
            return false;
        }
    }

    private static void setSerializedMute(ByteBufferWriter buffer, int start, boolean nativeMute, boolean clientMuted) {
        // Validate the vanilla change-player-stats shape before overriding only its mute flag bit for the client.
        ByteBufferReader stats = new ByteBufferReader(buffer.bb.duplicate().limit(buffer.position()).position(start));
        stats.getShort();
        for (int field = 0; field < 5; field++) {
            stats.getUTF();
        }
        int flagsOffset = stats.position();
        byte flags = stats.getByte();
        if (((flags & 1) != 0) != nativeMute || stats.remaining() != Integer.BYTES) {
            throw new IllegalStateException("Unexpected player stats mute field");
        }
        byte updatedFlags = clientMuted ? (byte) (flags | 1) : (byte) (flags & ~1);
        buffer.bb.put(flagsOffset, updatedFlags);
    }

    static boolean hasMutedSlot(UdpConnection connection, IsoPlayer target) {
        if (target != null && target.isAllChatMuted()) {
            return true;
        }
        if (connection.players != null) {
            for (IsoPlayer player : connection.players) {
                if (player != null && player != target && player.isAllChatMuted()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Kicks a player using an already resolved connection.
     *
     * @param player     target player
     * @param connection owning connection
     * @param reason     kick reason
     * @return {@code true} if the player was kicked
     */
    private static boolean kickConnection(IsoPlayer player, UdpConnection connection, String reason) {
        if (hasProtectedSlot(connection, Capability.CantBeKickedByUser)) {
            return false;
        }

        String username = player.getUsername();
        String cleanReason = normalize(reason);
        try {
            LoggerManager.getLogger("admin").write(ISSUED_BY + " kicked user " + username
                    + (cleanReason.isEmpty() ? "" : " (" + cleanReason + ")"));
            if (ServerWorldDatabase.instance != null && username != null && !username.isBlank()) {
                ServerWorldDatabase.instance.addUserlog(
                        username, Userlog.UserlogType.Kicked, cleanReason, ISSUED_BY, 1);
            }
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to write kick audit log for '{}'", username, ex);
        }

        if (cleanReason.isEmpty()) {
            GameServer.kick(connection, "UI_Policy_Kick", null);
        } else {
            GameServer.kick(connection, "UI_Policy_KickReason", cleanReason);
        }
        ServerConnectionEventDispatcher.requestKick(connection, username,
                () -> connection.forceDisconnect("avrix-kick"));
        return true;
    }

    /**
     * Updates the selected account's role without changing its IP or SteamID bans.
     *
     * @param username target username
     * @param reason   ban reason
     * @param ban      {@code true} to ban, {@code false} to unban
     * @return action result
     */
    private static synchronized ModerationResult setUserBanned(String username, String reason, boolean ban) {
        String cleanName = normalize(username);
        if (cleanName.isEmpty()) {
            return ModerationResult.failure("Username cannot be blank");
        }
        if (!GameServer.server) {
            return ModerationResult.failure("Server database is not available");
        }

        try {
            Connection connection = ModerationDatabase.connection();
            if (ban) {
                String rejection = validateBan(connection, Kind.USER, cleanName);
                if (rejection != null) {
                    return ModerationResult.failure(rejection);
                }
            }
            Account account = ModerationDatabase.findAccount(connection, cleanName);
            if (account == null) {
                return ModerationResult.failure("Account is not in the whitelist");
            }
            Role banned = Roles.getDefaultForBanned();
            Role replacement = ban ? banned : Roles.getDefaultForUser();
            if (banned == null || replacement == null) {
                return ModerationResult.failure("Server moderation roles are not available");
            }
            if (ban == (account.roleId() == banned.getId())) {
                return ModerationResult.failure(ban ? "Account is already banned" : "No username ban for this account");
            }
            if (!ModerationDatabase.changeRole(connection, account, replacement)) {
                return ModerationResult.failure("Account changed before its ban could be updated");
            }
            if (ban) {
                disconnectBannedSessions(Kind.USER, cleanName, reason);
            }
            logAccountBan(account.username(), reason);
            ModerationEventDispatch.ban(ModerationEvent.Target.USERNAME, account.username(), ban, null);
            return recordAction("user", account.username(), reason, ban);
        } catch (SQLException | RuntimeException ex) {
            LOGGER.error("Failed to {} user '{}'", ban ? "ban" : "unban", cleanName, ex);
            return ModerationResult.failure("Could not update username ban");
        }
    }

    /**
     * Updates the SteamID ban without changing linked account roles or allowlist entries.
     *
     * @param steamId target SteamID64
     * @param reason  ban reason
     * @param ban     {@code true} to ban, {@code false} to unban
     * @return action result
     */
    private static synchronized ModerationResult setSteamIdBanned(String steamId, String reason, boolean ban) {
        String cleanSteamId = canonicalSteamId(steamId);
        if (cleanSteamId == null) {
            return ModerationResult.failure("Invalid SteamID");
        }
        if (!GameServer.server || !SteamUtils.isSteamModeEnabled()) {
            return ModerationResult.failure("SteamID bans require a Steam server");
        }

        try {
            Connection connection = ModerationDatabase.connection();
            if (ban) {
                String rejection = validateBan(connection, Kind.STEAM, cleanSteamId);
                if (rejection != null) {
                    return ModerationResult.failure(rejection);
                }
            }
            if (!ModerationDatabase.changeSteamBan(connection, cleanSteamId, normalize(reason), ban)) {
                return ModerationResult.failure(ban ? "SteamID is already banned" : "No ban for this SteamID");
            }
            if (ban) {
                disconnectBannedSessions(Kind.STEAM, cleanSteamId, reason);
            }
            ModerationEventDispatch.ban(ModerationEvent.Target.STEAM_ID, cleanSteamId, ban, null);
            return recordAction("SteamID", cleanSteamId, reason, ban);
        } catch (SQLException | RuntimeException ex) {
            LOGGER.error("Failed to {} SteamID '{}'", ban ? "ban" : "unban", cleanSteamId, ex);
            return ModerationResult.failure("Could not update SteamID ban");
        }
    }

    /**
     * Updates the address-only IP ban, leaving account-associated entries intact.
     *
     * @param ip     target IP
     * @param reason ban reason
     * @param ban    {@code true} to ban, {@code false} to unban
     * @return action result
     */
    private static synchronized ModerationResult setIpBanned(String ip, String reason, boolean ban) {
        String cleanIp = normalize(ip);
        if (canonicalIp(cleanIp) == null) {
            return ModerationResult.failure("Invalid IP address");
        }
        if (!GameServer.server) {
            return ModerationResult.failure("Server database is not available");
        }

        try {
            Connection connection = ModerationDatabase.connection();
            if (ban) {
                String rejection = validateBan(connection, Kind.IP, cleanIp);
                if (rejection != null) {
                    return ModerationResult.failure(rejection);
                }
                for (UdpConnection peer : serverConnections()) {
                    if (matchesConnection(peer, Kind.IP, cleanIp) && !cleanIp.equals(peer.getIP())) {
                        return ModerationResult.failure("Use the connection's recorded IP address: " + peer.getIP());
                    }
                }
            }
            boolean changed = ban ? ModerationDatabase.addIpBan(connection, cleanIp, "", normalize(reason))
                    : ModerationDatabase.removeIpBan(connection, cleanIp);
            if (!changed) {
                return ModerationResult.failure(ban ? "Address is already banned" : "No address-only ban for this IP");
            }
            ModerationEventDispatch.ban(ModerationEvent.Target.IP, cleanIp, ban, null);
            return recordAction("IP", cleanIp, reason, ban);
        } catch (SQLException | RuntimeException ex) {
            LOGGER.error("Failed to {} IP '{}'", ban ? "ban" : "unban", cleanIp, ex);
            return ModerationResult.failure("Could not update IP ban");
        }
    }

    /**
     * Updates IP bans associated with the selected username without changing account roles.
     *
     * @param username target username
     * @param reason   ban reason
     * @param ban      {@code true} to ban, {@code false} to unban
     * @return action result
     */
    private static synchronized ModerationResult setUserIpBanned(String username, String reason, boolean ban) {
        String cleanName = normalize(username);
        if (cleanName.isEmpty()) {
            return ModerationResult.failure("Username cannot be blank");
        }
        if (!GameServer.server) {
            return ModerationResult.failure("Server database is not available");
        }

        try {
            Connection database = ModerationDatabase.connection();
            Account account = ModerationDatabase.findAccount(database, cleanName);
            String accountName = account == null ? cleanName : account.username();
            if (ban) {
                if (isProtectedAccount(account)) {
                    return ModerationResult.failure("This user cannot be banned");
                }
                UdpConnection connection = findAccountConnection(accountName);
                if (connection == null) {
                    return ModerationResult.failure("Player connection not found");
                }
                String ip = connection.getIP();
                String rejection = validateBan(database, Kind.IP, ip);
                if (rejection != null) {
                    return ModerationResult.failure(rejection);
                }
                if (!ModerationDatabase.addIpBan(database, ip, accountName, normalize(reason))) {
                    return ModerationResult.failure("An IP ban already exists for this account and address");
                }
            } else if (!ModerationDatabase.removeAccountIpBans(database, accountName)) {
                return ModerationResult.failure("No associated IP ban for this account");
            }
            ModerationEventDispatch.ban(ModerationEvent.Target.ACCOUNT_IP, accountName, ban, null);
            return recordAction("account IP", accountName, reason, ban);
        } catch (SQLException | RuntimeException ex) {
            LOGGER.error("Failed to {} IP for user '{}'", ban ? "ban" : "unban", cleanName, ex);
            return ModerationResult.failure("Could not update account IP ban");
        }
    }

    static String validateBan(Kind kind, String target) {
        try {
            return validateBan(ModerationDatabase.connection(), kind, target);
        } catch (SQLException | RuntimeException ex) {
            LOGGER.warn("Could not verify ban protection for '{}'", target, ex);
            return "Could not verify ban protection";
        }
    }

    private static String validateBan(Connection database, Kind kind, String target) throws SQLException {
        String identity = target;
        if (kind == Kind.USER) {
            if (target.length() > 32) {
                return "Invalid account name";
            }
            Account account = ModerationDatabase.findAccount(database, target);
            if (isProtectedAccount(account)) {
                return "This user cannot be banned";
            }
        } else if (kind == Kind.STEAM) {
            if (!SteamUtils.isSteamModeEnabled()) {
                return "SteamID bans require Steam mode";
            }
            identity = canonicalSteamId(target);
            if (identity == null) {
                return "Invalid SteamID";
            }
            if (ModerationDatabase.hasProtectedSteamAccount(database, identity)) {
                return "SteamID is associated with a protected account";
            }
        } else {
            identity = canonicalIp(target);
            if (identity == null || InetAddress.ofLiteral(identity).isLoopbackAddress()) {
                return "Invalid or local IP address";
            }
            if (SteamUtils.isSteamModeEnabled()) {
                return "Project Zomboid does not enforce IP bans in Steam mode";
            }
        }

        for (UdpConnection connection : serverConnections()) {
            if (!matchesConnection(connection, kind, identity)) {
                continue;
            }
            if (hasProtectedSlot(connection, Capability.CantBeBannedByUser)) {
                return "Ban would affect a protected player";
            }
            if (kind == Kind.IP && connection.getConnectionType() == UdpConnection.ConnectionType.Steam) {
                return "Cannot ban a shared Steam Relay address";
            }
            if (kind == Kind.USER && hasOtherSlot(connection, target)) {
                return "Cannot disconnect only this player from a shared connection";
            }
        }
        return null;
    }

    static boolean isProtectedFromBan(Role role) {
        return role.hasCapability(Capability.CantBeBannedByUser);
    }

    private static boolean isProtectedAccount(Account account) {
        if (account == null) {
            return false;
        }
        Role role = Roles.getRoleById(account.roleId());
        return role == null || isProtectedFromBan(role);
    }

    private static boolean hasProtectedSlot(UdpConnection connection, Capability capability) {
        if (connection.getRole() != null && connection.getRole().hasCapability(capability)) {
            return true;
        }
        if (connection.players != null) {
            for (IsoPlayer player : connection.players) {
                if (player != null && player.getRole() != null && player.getRole().hasCapability(capability)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasOtherSlot(UdpConnection connection, String username) {
        String identity = accountKey(username);
        if (connection.players != null) {
            for (IsoPlayer player : connection.players) {
                if (player != null && !identity.equals(accountKey(player.getUsername()))) {
                    return true;
                }
            }
        }
        if (connection.usernames != null) {
            for (String slot : connection.usernames) {
                if (slot != null && !identity.equals(accountKey(slot))) {
                    return true;
                }
            }
        }
        return false;
    }

    static void disconnectBannedSessions(Kind kind, String target, String reason) {
        for (UdpConnection connection : serverConnections()) {
            try {
                if (matchesConnection(connection, kind, target)) {
                    disconnectWithNotice(connection);
                }
            } catch (RuntimeException ex) {
                LOGGER.warn("Ban was recorded for '{}', but a session could not be disconnected: {}",
                        target, normalize(reason), ex);
            }
        }
    }

    private static void disconnectWithNotice(UdpConnection connection) {
        try {
            GameServer.kick(connection, "You were banned", null);
        } finally {
            connection.forceDisconnect("avrix-ban");
        }
    }

    private static UdpConnection findAccountConnection(String username) throws SQLException {
        UdpConnection match = null;
        for (UdpConnection connection : serverConnections()) {
            if (matchesConnection(connection, Kind.USER, username)) {
                if (match != null) {
                    throw new SQLException("More than one connection matches the username");
                }
                match = connection;
            }
        }
        return match;
    }

    private static List<UdpConnection> serverConnections() {
        return GameServer.udpEngine == null || GameServer.udpEngine.connections == null
                ? List.of() : new ArrayList<>(GameServer.udpEngine.connections);
    }

    private static boolean matchesConnection(UdpConnection connection, Kind kind, String target) {
        if (connection == null || target == null) {
            return false;
        }
        return switch (kind) {
            case USER -> hasAccountSlot(connection, accountKey(target));
            case STEAM -> target.equals(Long.toUnsignedString(connection.getSteamId()))
                    || target.equals(Long.toUnsignedString(connection.getOwnerId()));
            case IP -> canonicalIp(target).equals(canonicalIp(connection.getIP()));
            case MUTE -> false;
        };
    }

    private static boolean hasAccountSlot(UdpConnection connection, String target) {
        if (target.equals(accountKey(connection.getUserName()))) {
            return true;
        }
        if (connection.players != null) {
            for (IsoPlayer player : connection.players) {
                if (player != null && target.equals(accountKey(player.getUsername()))) {
                    return true;
                }
            }
        }
        if (connection.usernames != null) {
            for (String username : connection.usernames) {
                if (target.equals(accountKey(username))) {
                    return true;
                }
            }
        }
        return false;
    }

    static String accountKey(String username) {
        if (username == null) {
            return null;
        }
        // SQLite LOWER(), used by vanilla authentication, folds ASCII letters only.
        StringBuilder folded = null;
        for (int index = 0; index < username.length(); index++) {
            char character = username.charAt(index);
            if (character >= 'A' && character <= 'Z') {
                if (folded == null) {
                    folded = new StringBuilder(username);
                }
                folded.setCharAt(index, Character.toLowerCase(character));
            }
        }
        return folded == null ? username : folded.toString();
    }

    static String canonicalIp(String value) {
        try {
            return InetAddress.ofLiteral(normalize(value)).getHostAddress();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    static String canonicalSteamId(String value) {
        try {
            long id = Long.parseUnsignedLong(normalize(value));
            return id == 0 ? null : Long.toUnsignedString(id);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static ModerationResult recordAction(String kind, String target, String reason, boolean ban) {
        String message = (ban ? "Banned " : "Unbanned ") + kind + " " + target;
        LOGGER.info("{}: {}", message, normalize(reason));
        return ModerationResult.success(message);
    }

    private static void logAccountBan(String username, String reason) {
        try {
            ServerWorldDatabase.instance.addUserlog(username, Userlog.UserlogType.Banned,
                    normalize(reason), ISSUED_BY, 1);
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not write user log for '{}'", username, ex);
        }
    }

    /**
     * Normalizes optional text values.
     *
     * @param value raw value
     * @return stripped value, or an empty string when {@code value} is {@code null}
     */
    private static String normalize(String value) {
        return value == null ? "" : value.strip();
    }

    /**
     * Outcome of a moderation action.
     *
     * @param success whether the action was applied
     * @param message human-readable outcome
     */
    public record ModerationResult(boolean success, String message) {

        /**
         * Creates a successful result.
         *
         * @param message result message
         * @return successful result
         */
        public static ModerationResult success(String message) {
            return new ModerationResult(true, message);
        }

        /**
         * Creates a failed result.
         *
         * @param message failure reason
         * @return failed result
         */
        public static ModerationResult failure(String message) {
            return new ModerationResult(false, message);
        }

    }
}
