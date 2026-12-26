package io.github.brov3r.bettermap.map;

import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.utils.TeleportUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import se.krka.kahlua.integration.LuaReturn;
import se.krka.kahlua.vm.KahluaTable;
import zombie.GameWindow;
import zombie.Lua.LuaManager;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;
import zombie.core.raknet.UdpConnection;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.worldMap.WorldMapRemotePlayer;
import zombie.worldMap.WorldMapRemotePlayers;

import java.util.List;

/**
 * Game-thread context actions for the local map administrator.
 */
final class WorldAdmin {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldAdmin.class);

    /**
     * Prevents instantiation of the utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private WorldAdmin() {
        throw new UnsupportedOperationException("WorldAdmin is a utility class and cannot be instantiated.");
    }

    /**
     * Evaluates the context actions currently available to the local administrator.
     * Must be called on the game thread.
     *
     * @return immutable command set for the current local player and connection state
     */
    static MapCommand permissions() {
        if (actor() == null) {
            return MapCommand.none();
        }
        if (!GameClient.client) {
            return Role.isUsingDebugMode()
                    ? new MapCommand(true, false, false, false, true)
                    : MapCommand.none();
        }
        return new MapCommand(
                mpCapability(Capability.TeleportToCoordinates),
                mpCapability(Capability.TeleportToPlayer),
                mpCapability(Capability.TeleportPlayerToAnotherPlayer),
                zoneCapability(),
                mpCapability(Capability.SeeWorldMap));
    }

    /**
     * Teleports the local player to the given map point.
     * In single-player this requires debug mode; in multiplayer a server command is sent and true only means the
     * command was accepted locally.
     * Must be called on the game thread.
     *
     * @param point destination map point
     * @return true when the move was accepted or the command was sent, false when the action is unavailable
     */
    static boolean teleport(MapScene.Point point) {
        IsoPlayer actor = actor();
        if (actor == null || point == null) {
            return false;
        }
        Bounds bounds = worldBounds();
        if (bounds == null) {
            return false;
        }
        if (!GameClient.client) {
            if (!Role.isUsingDebugMode()) {
                return false;
            }
            int[] tile = MapCommand.floorWithin(point, bounds.minX(), bounds.minY(), bounds.maxX(), bounds.maxY());
            if (tile == null) {
                return false;
            }
            if (!Role.isUsingDebugMode() || actor() != actor) {
                return false;
            }
            return TeleportUtils.teleportPlayer(actor, actor, tile[0], tile[1], 0.0f);
        }
        if (!mpCapability(Capability.TeleportToCoordinates)) {
            return false;
        }
        MapCommand commands = new MapCommand(true, false, false, false);
        String command = commands.buildCoordinates(point, bounds.minX(), bounds.minY(), bounds.maxX(), bounds.maxY());
        if (command == null) {
            return false;
        }
        if (!mpCapability(Capability.TeleportToCoordinates) || actor() != actor) {
            return false;
        }
        GameClient.SendCommandToServer(command);
        return true;
    }

    /**
     * Teleports the local player to another player or brings that player to the local player in multiplayer.
     * The target is re-resolved against the map snapshot and the current remote player list on every call.
     * Must be called on the game thread.
     *
     * @param username exact username of the remote target player
     * @param bring whether to teleport the target player to the local player instead of moving the local player
     * @return true when the server command was sent, false when the action is unavailable or the target is invalid
     */
    static boolean teleportTo(String username, boolean bring) {
        IsoPlayer actor = actor();
        if (actor == null || !GameClient.client) {
            return false;
        }
        Capability capability = bring
                ? Capability.TeleportPlayerToAnotherPlayer
                : Capability.TeleportToPlayer;
        if (!mpCapability(capability) || !validTarget(actor, username)) {
            return false;
        }
        MapCommand commands = bring
                ? new MapCommand(false, false, true, false)
                : new MapCommand(false, true, false, false);
        String command = bring
                ? commands.buildBringPlayer(username, actor.getUsername())
                : commands.buildToPlayer(username);
        if (command == null) {
            return false;
        }
        if (!mpCapability(capability) || actor() != actor) {
            return false;
        }
        GameClient.SendCommandToServer(command);
        return true;
    }

    /**
     * Opens the vanilla multiplayer zone editor when the local administrator has zone setup permissions.
     * Must be called on the game thread.
     *
     * @return true when the editor was invoked successfully, false when the action is unavailable or the call failed
     */
    static boolean zones() {
        IsoPlayer actor = actor();
        if (actor == null || !GameClient.client || !zoneCapability()) {
            return false;
        }
        KahluaTable env = LuaManager.env;
        if (env == null) {
            return false;
        }
        Object editorObject = env.rawget("ISMultiplayerZoneEditor");
        if (!(editorObject instanceof KahluaTable editor)) {
            return false;
        }
        Object showEditor = editor.rawget("ShowEditor");
        if (showEditor == null || LuaManager.thread == null || LuaManager.caller == null) {
            return false;
        }
        if (!zoneCapability() || actor() != actor) {
            return false;
        }
        try {
            LuaReturn result = LuaManager.caller.protectedCall(LuaManager.thread, showEditor);
            if (result == null) {
                LOGGER.error("BetterMap failed to open the multiplayer zone editor: no result returned");
                return false;
            }
            if (!result.isSuccess()) {
                RuntimeException javaError = result.getJavaException();
                if (javaError != null) {
                    LOGGER.error("BetterMap failed to open the multiplayer zone editor: {}",
                            result.getErrorString(), javaError);
                } else {
                    LOGGER.error("BetterMap failed to open the multiplayer zone editor: {}",
                            result.getErrorString());
                }
                return false;
            }
            return true;
        } catch (RuntimeException exception) {
            LOGGER.error("BetterMap failed to open the multiplayer zone editor", exception);
            return false;
        }
    }

    private static IsoPlayer actor() {
        if (GameWindow.gameThread == null || Thread.currentThread() != GameWindow.gameThread) {
            return null;
        }
        IsoPlayer[] players = IsoPlayer.players;
        if (players == null || players.length == 0 || IsoPlayer.numPlayers <= 0) {
            return null;
        }
        IsoPlayer actor = players[0];
        if (actor == null || actor.isDead()) {
            return null;
        }
        MapAccess access = WorldPlayers.access();
        if (access == null || !access.allowed()) {
            return null;
        }
        return actor;
    }

    private static boolean mpCapability(Capability capability) {
        if (!WorldPlayers.connectedClient()) {
            return false;
        }
        UdpConnection connection = GameClient.connection;
        if (!PermissionsManager.hasCapability(connection, capability)) {
            return false;
        }
        Role role = connection.getRole();
        return role != null && role.hasCapability(capability);
    }

    private static boolean zoneCapability() {
        return mpCapability(Capability.CanSetupNonPVPZone)
                || mpCapability(Capability.CanSetupSafehouses);
    }

    private static boolean validTarget(IsoPlayer actor, String username) {
        if (username == null || MapCommand.q(username) == null
                || username.equalsIgnoreCase(actor.getUsername())) {
            return false;
        }
        List<MapScene.Person> snapshot = WorldPlayers.snapshot(0);
        if (snapshot == null || snapshot.isEmpty()) {
            return false;
        }
        int snapshotMatches = 0;
        for (MapScene.Person person : snapshot) {
            if (person != null && username.equals(person.name())) {
                if (person.local()) {
                    return false;
                }
                snapshotMatches++;
            }
        }
        if (snapshotMatches != 1) {
            return false;
        }
        WorldMapRemotePlayer target = null;
        for (WorldMapRemotePlayer remote : WorldMapRemotePlayers.instance.getPlayers()) {
            if (remote == null || !remote.hasFullData() || remote.isDisguised()) {
                continue;
            }
            if (!username.equals(remote.getUsername())) {
                continue;
            }
            if (target != null) {
                return false;
            }
            target = remote;
        }
        if (target == null) {
            return false;
        }
        GameClient client = GameClient.instance;
        IsoPlayer remoteIso = client == null ? null : client.getPlayerByOnlineID(target.getOnlineID());
        if (remoteIso == null) {
            return true;
        }
        return remoteIso != actor && !remoteIso.isDead()
                && username.equals(remoteIso.getUsername());
    }

    private static Bounds worldBounds() {
        IsoWorld world = IsoWorld.instance;
        if (world == null) {
            return null;
        }
        IsoMetaGrid metaGrid = world.getMetaGrid();
        if (metaGrid == null) {
            return null;
        }
        long minX = (long) metaGrid.getMinX() * 256L;
        long minY = (long) metaGrid.getMinY() * 256L;
        long maxX = (long) metaGrid.getMaxX() * 256L + 255L;
        long maxY = (long) metaGrid.getMaxY() * 256L + 255L;
        if (minX > maxX || minY > maxY) {
            return null;
        }
        return new Bounds(minX, minY, maxX, maxY);
    }

    private record Bounds(long minX, long minY, long maxX, long maxY) {
    }
}
