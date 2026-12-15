package io.github.brov3r.bettermap.map;

import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3f;
import zombie.GameWindow;
import zombie.SandboxOptions;
import zombie.characters.Capability;
import zombie.characters.Faction;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;
import zombie.core.Core;
import zombie.iso.areas.SafeHouse;
import zombie.network.GameClient;
import zombie.network.ServerOptions;
import zombie.vehicles.BaseVehicle;
import zombie.worldMap.WorldMapRemotePlayer;
import zombie.worldMap.WorldMapRemotePlayers;

/**
 * Collects live game state for the BetterMap map scenes.
 */
final class WorldPlayers {
    /**
     * Prevents instantiation of the utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private WorldPlayers() {
        throw new UnsupportedOperationException("WorldPlayers is a utility class and cannot be instantiated.");
    }

    /**
     * Reads the current map availability settings from the game.
     *
     * @return immutable map availability snapshot for the current game state
     */
    static MapAccess access() {
        return new MapAccess(Core.getInstance().isTutorial(),
                SandboxOptions.getInstance().map.allowWorldMap.getValue());
    }

    /**
     * Reports whether this client is in an active multiplayer session.
     * Client-side fully connected flags are not reliable in Build 42, so the session state is checked instead.
     *
     * @return true when the multiplayer client is in game and connected to a live server connection
     */
    static boolean connectedClient() {
        return GameClient.client
                && GameClient.ingame
                && GameClient.instance != null
                && GameClient.instance.connected
                && !GameWindow.serverDisconnected
                && GameClient.connection != null;
    }

    /**
     * Takes an immutable snapshot of the local and remote players visible on the world map.
     * Must be called on the game thread.
     *
     * @param playerNum index of the active local player
     * @return immutable list containing the active player first followed by visible split players and
     *         remote players, or an empty list when the active player is invalid or dead
     */
    static List<MapScene.Person> snapshot(int playerNum) {
        if (playerNum < 0 || playerNum >= IsoPlayer.numPlayers || playerNum >= IsoPlayer.players.length) {
            return List.of();
        }
        IsoPlayer active = IsoPlayer.players[playerNum];
        if (active == null || active.isDead()) {
            return List.of();
        }
        List<MapScene.Person> people = new ArrayList<>();
        people.add(localPerson(active, true));
        int splitPlayers = Math.min(IsoPlayer.numPlayers, IsoPlayer.players.length);
        for (int pn = 0; pn < splitPlayers; pn++) {
            if (pn == playerNum) {
                continue;
            }
            IsoPlayer player = IsoPlayer.players[pn];
            if (player != null && !player.isDead()) {
                people.add(localPerson(player, false));
            }
        }
        if (GameClient.client) {
            appendRemotePlayers(people);
        }
        return List.copyOf(people);
    }

    private static MapScene.Person localPerson(IsoPlayer player, boolean local) {
        float x = player.getX();
        float y = player.getY();
        double heading = Math.atan2(player.getForwardDirectionY(), player.getForwardDirectionX());
        double speedKph = 0.0;
        BaseVehicle vehicle = player.getVehicle();
        if (vehicle != null) {
            x = vehicle.getX();
            y = vehicle.getY();
            Vector3f forward = vehicle.getForwardVector(new Vector3f());
            if (forward != null && Float.isFinite(forward.x) && Float.isFinite(forward.y)
                    && Float.isFinite(forward.z)) {
                double horizontal = Math.hypot(forward.x, forward.z);
                if (Double.isFinite(horizontal) && horizontal > 1.0e-4) {
                    heading = Math.atan2(forward.z, forward.x);
                }
            }
            double currentSpeed = vehicle.getCurrentSpeedKmHour();
            if (Double.isFinite(currentSpeed)) {
                speedKph = Math.abs(currentSpeed);
            }
        }
        return new MapScene.Person(player.getUsername(), new MapScene.Point(x, y), heading, local, speedKph);
    }

    private static void appendRemotePlayers(List<MapScene.Person> people) {
        for (WorldMapRemotePlayer remotePlayer : WorldMapRemotePlayers.instance.getPlayers()) {
            if (remotePlayer != null && shouldShowRemotePlayer(remotePlayer)) {
                // Remote map data carries no heading, so the marker points east until another source exists.
                people.add(new MapScene.Person(remotePlayer.getUsername(),
                        new MapScene.Point(remotePlayer.getX(), remotePlayer.getY()), 0.0, false));
            }
        }
    }

    private static boolean shouldShowRemotePlayer(WorldMapRemotePlayer remotePlayer) {
        int mode = ServerOptions.getInstance().mapRemotePlayerVisibility.getValue();
        if (!remotePlayer.hasFullData()) {
            return MapAccess.remoteVisible(mode, false, false, false, false, false, false);
        }
        boolean privileged = isPrivileged(remotePlayer);
        boolean invisible = remotePlayer.isInvisible();
        if (invisible) {
            return MapAccess.remoteVisible(mode, true, true, privileged, false, false, false);
        }
        if (privileged) {
            return MapAccess.remoteVisible(mode, true, false, true, false, false, false);
        }
        boolean ally = (mode == 2 || mode == 3) && hasAlly(remotePlayer);
        boolean visible = mode == 3 && !ally && isVisible(remotePlayer);
        boolean canSee = mode == 4 && canSee(remotePlayer);
        return MapAccess.remoteVisible(mode, true, false, false, ally, visible, canSee);
    }

    private static boolean hasAlly(WorldMapRemotePlayer remotePlayer) {
        String username = remotePlayer.getUsername();
        int localPlayers = Math.min(IsoPlayer.numPlayers, IsoPlayer.players.length);
        for (int pn = 0; pn < localPlayers; pn++) {
            IsoPlayer player = IsoPlayer.players[pn];
            if (player != null && (Faction.isInSameFaction(player, username)
                    || SafeHouse.isInSameSafehouse(player.getUsername(), username))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isVisible(WorldMapRemotePlayer remotePlayer) {
        IsoPlayer remoteIsoPlayer = GameClient.instance.getPlayerByOnlineID(remotePlayer.getOnlineID());
        if (remoteIsoPlayer == null || !remoteIsoPlayer.getUsername().equals(remotePlayer.getUsername())) {
            return false;
        }
        int localPlayers = Math.min(IsoPlayer.numPlayers, IsoPlayer.players.length);
        for (int pn = 0; pn < localPlayers; pn++) {
            IsoPlayer player = IsoPlayer.players[pn];
            if (player != null && player.checkCanSeeClient(remoteIsoPlayer)) {
                return true;
            }
        }
        return false;
    }

    private static boolean canSee(WorldMapRemotePlayer remotePlayer) {
        int localPlayers = Math.min(IsoPlayer.numPlayers, IsoPlayer.players.length);
        for (int pn = 0; pn < localPlayers; pn++) {
            IsoPlayer player = IsoPlayer.players[pn];
            if (player != null && (!player.isInvisible() || remotePlayer.canSeeInvisiblePlayer())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPrivileged(WorldMapRemotePlayer remotePlayer) {
        int localPlayers = Math.min(IsoPlayer.numPlayers, IsoPlayer.players.length);
        for (int pn = 0; pn < localPlayers; pn++) {
            IsoPlayer player = IsoPlayer.players[pn];
            if (player == null) {
                continue;
            }
            Role role = player.getRole();
            if (role != null && role.hasCapability(Capability.CanSeeAll)
                    && role.getCapabilities().size() >= remotePlayer.getRolePower()) {
                return true;
            }
        }
        return false;
    }
}
