package io.github.brov3r.protegon.modules;

import io.github.brov3r.protegon.enums.PunishType;
import io.github.brov3r.protegon.utils.ModuleUtils;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.core.network.ByteBufferReader;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;

/**
 * Guards player-stat updates from the authorized server packet handler.
 *
 * <p>Vanilla {@code ChangePlayerStatsPacket#processServer} trusts the target player and
 * the admin name carried in the packet. The game's own contract for a legitimate edit is
 * {@code GameServer#canModifyPlayerStats}: a role with
 * {@link Capability#CanModifyPlayerStatsInThePlayerStatsUI} may edit any player, while
 * every connection may always edit one of its own players. Foreign edits are checked
 * against the connection's primary account because this packet carries no sender slot.</p>
 */
public class ChangeStatsModule extends Module {
    private static final String CONFIG_SECTION = "changeStats";

    private static volatile ChangeStatsModule active;

    /**
     * Creates the statistics policy descriptor.
     */
    public ChangeStatsModule() {
        super(CONFIG_SECTION, "Change Stats",
                "Blocking the ability to change the data of other players");
    }

    /**
     * Makes this policy reachable from the change-stats mixin.
     */
    @Override
    public void onEnable() {
        active = this;
    }

    /**
     * Makes this policy unreachable when it is disabled or shut down.
     */
    @Override
    public void onDisable() {
        if (active == this) {
            active = null;
        }
    }

    /**
     * Checks whether the parsed statistics update must be cancelled.
     *
     * <p>The target player is supplied by the parsed {@code ChangePlayerStatsPacket}. A
     * punishment of {@link PunishType#NOTHING} or {@link PunishType#LOGGING} does not
     * cancel the call; a kick or ban does.</p>
     *
     * @param targetPlayer player whose statistics the packet wants to change
     * @param connection   connection that sent the packet
     * @return {@code true} when vanilla must not process the update
     */
    public static boolean shouldCancel(IsoPlayer targetPlayer, UdpConnection connection) {
        ChangeStatsModule module = active;
        if (module == null || !module.isEnabled()) {
            return false;
        }

        return module.shouldCancelForConnection(targetPlayer, connection);
    }

    /**
     * Checks whether the pending statistics update must be cancelled from a raw payload.
     *
     * <p>The target id is read from a duplicate of the packet payload, so vanilla still
     * sees the original reader position. This overload is retained for compatibility with
     * the previous payload-based hook; new callers should pass the parsed target player.</p>
     *
     * @param reader     authorized packet payload
     * @param connection connection that sent the packet
     * @return {@code true} when vanilla must not process the update
     */
    public static boolean shouldCancel(ByteBufferReader reader, UdpConnection connection) {
        ChangeStatsModule module = active;
        if (module == null || !module.isEnabled()) {
            return false;
        }
        if (reader == null || connection == null || reader.remaining() < Short.BYTES) {
            return false;
        }

        short targetId = reader.bb.duplicate().order(reader.bb.order()).getShort();
        return module.shouldCancelForConnection(GameServer.IDToPlayerMap.get(targetId), connection);
    }

    private boolean shouldCancelForConnection(IsoPlayer targetPlayer, UdpConnection connection) {
        if (targetPlayer == null || connection == null) {
            return false;
        }

        if (canModifyPlayerStats(connection, targetPlayer)) {
            return false;
        }

        IsoPlayer primaryPlayer = primaryPlayer(connection);
        if (primaryPlayer == null || ModuleUtils.isExempt(getConfigName(), primaryPlayer)) {
            return false;
        }

        int punishment = ModuleUtils.punishPlayer(
                getConfigName(),
                connection,
                "stats update for player id " + targetPlayer.getOnlineID() + " ('"
                        + targetPlayer.getUsername() + "') without permission"
        );
        return punishment >= PunishType.KICK.ordinal();
    }

    private static boolean canModifyPlayerStats(UdpConnection connection, IsoPlayer targetPlayer) {
        if (connection.getRole() != null
                && connection.getRole().hasCapability(Capability.CanModifyPlayerStatsInThePlayerStatsUI)) {
            return true;
        }

        return connection.hasPlayer(targetPlayer);
    }

    private static IsoPlayer primaryPlayer(UdpConnection connection) {
        String primaryName = connection.getUserName();
        if (primaryName == null || primaryName.isBlank()) {
            return null;
        }

        for (IsoPlayer player : connection.players) {
            if (player != null && primaryName.equalsIgnoreCase(player.getUsername())) {
                return player;
            }
        }
        return null;
    }
}
