package com.avrix.api.utils;

import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameClient;
import zombie.network.GameServer;

final class GameplayPlayer {

    private static final int ONLINE_ID_LIMIT = 1024;

    private GameplayPlayer() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    static boolean canChange(IsoPlayer player) {
        return player != null && !player.isDead() && !GameClient.client
                && (GameServer.server ? readyConnection(player) != null : player.isLocalPlayer());
    }

    static UdpConnection readyConnection(IsoPlayer player) {
        short onlineId = player.getOnlineID();
        if (player.isDead() || onlineId < 0 || onlineId >= ONLINE_ID_LIMIT
                || GameServer.IDToPlayerMap.get(onlineId) != player) {
            return null;
        }
        UdpConnection connection = PlayerLookupUtils.getConnection(player).orElse(null);
        return connection != null && connection.isFullyConnected() && connection.hasPlayer(player)
                && !GameServer.isDelayedDisconnect(connection) ? connection : null;
    }
}
