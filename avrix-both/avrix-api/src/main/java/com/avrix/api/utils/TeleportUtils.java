package com.avrix.api.utils;

import com.avrix.api.permissions.PermissionsManager;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.animals.IsoAnimal;
import zombie.core.math.PZMath;
import zombie.core.properties.IsoPropertyType;
import zombie.core.raknet.UdpConnection;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.IsoObjectUtils;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoBarricade;
import zombie.iso.objects.IsoDoor;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.packets.RemoveItemFromSquarePacket;

/**
 * Teleports supported players and world objects between loaded squares.
 * <p>
 * Call on the world update thread in single-player or on the multiplayer server.
 * Multiplayer clients cannot initiate a move through these utilities.
 */
public final class TeleportUtils {

    private TeleportUtils() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Teleports a living human player to the given coordinates on a standable square.
     * Players in vehicles, asleep, falling, climbing, ragdolling, grappling, or leading animals
     * must leave that state first. On a server the player must have an active connection.
     *
     * @param player target player
     * @param x      destination X
     * @param y      destination Y
     * @param z      destination Z
     * @return {@code true} if the move was accepted; {@code false} if the player or destination is unsupported
     */
    public static boolean teleportPlayer(IsoPlayer player, float x, float y, float z) {
        return teleportObject(player, x, y, z);
    }

    /**
     * Teleports a player to the center of the specified loaded grid square.
     *
     * @param player target player
     * @param square destination square
     * @return {@code true} if the player was moved
     */
    public static boolean teleportPlayer(IsoPlayer player, IsoGridSquare square) {
        return teleportObject(player, square);
    }

    /**
     * Teleports a player to the position of another living human player on a loaded square.
     *
     * @param player      target player
     * @param destination destination player
     * @return {@code true} if the player was moved
     */
    public static boolean teleportPlayerToPlayer(IsoPlayer player, IsoPlayer destination) {
        if (destination == null || destination instanceof IsoAnimal || destination.isAnimal() || destination.isDead()) {
            return false;
        }
        IsoGridSquare square = destination.getSquare();
        return square != null && teleportObject(player, destination.getX(), destination.getY(), destination.getZ(),
                square);
    }

    /**
     * Teleports a player after checking the actor's teleport capability.
     *
     * @param actor  player performing the action
     * @param target target player
     * @param x      destination X
     * @param y      destination Y
     * @param z      destination Z
     * @return {@code true} if the actor is allowed and the player was moved
     */
    public static boolean teleportPlayer(IsoPlayer actor, IsoPlayer target, float x, float y, float z) {
        Capability capability = actor == target
                ? Capability.TeleportToCoordinates
                : Capability.TeleportPlayerToAnotherPlayer;
        if (!PermissionsManager.hasCapability(actor, capability)) {
            return false;
        }
        return teleportPlayer(target, x, y, z);
    }

    /**
     * Teleports a player to another player after checking the actor's capability.
     *
     * @param actor       player performing the action
     * @param target      target player
     * @param destination destination player
     * @return {@code true} if the actor is allowed and the player was moved
     */
    public static boolean teleportPlayerToPlayer(IsoPlayer actor, IsoPlayer target, IsoPlayer destination) {
        Capability capability = actor == target
                ? Capability.TeleportToPlayer
                : Capability.TeleportPlayerToAnotherPlayer;
        if (!PermissionsManager.hasCapability(actor, capability)) {
            return false;
        }
        return teleportPlayerToPlayer(target, destination);
    }

    /**
     * Teleports a supported world object to the given coordinates.
     * <p>
     * Human players follow the same rules as {@link #teleportPlayer(IsoPlayer, float, float, float)}.
     * Registered base moving objects can move in single-player only. Tile moves support base tile objects
     * and unbarricaded single-tile doors; they use the destination tile, without a fractional offset.
     * Animals, vehicles, corpses, zombies, and other specialized objects have separate world registration or
     * synchronization and are unsupported, as are multi-tile objects, floors, stairs and tabletop objects.
     *
     * @param object target object
     * @param x      destination X
     * @param y      destination Y
     * @param z      destination Z
     * @return {@code true} if the move was accepted; {@code false} if the object or destination is unsupported
     */
    public static boolean teleportObject(IsoObject object, float x, float y, float z) {
        return teleportObject(object, x, y, z, null);
    }

    /**
     * Teleports a supported world object to the center of the specified loaded grid square.
     *
     * @param object target object
     * @param square destination square
     * @return {@code true} if the object was moved
     */
    public static boolean teleportObject(IsoObject object, IsoGridSquare square) {
        if (square == null) {
            return false;
        }
        return teleportObject(object, square.getX() + 0.5f, square.getY() + 0.5f, square.getZ(), square);
    }

    /**
     * Teleports a world object after checking the actor's teleport capability.
     * Player targets use the same permission check as the actor-aware player overload.
     *
     * @param actor  player performing the action
     * @param object target object
     * @param x      destination X
     * @param y      destination Y
     * @param z      destination Z
     * @return {@code true} if the actor is allowed and the object was moved
     */
    public static boolean teleportObject(IsoPlayer actor, IsoObject object, float x, float y, float z) {
        if (object instanceof IsoPlayer player) {
            return teleportPlayer(actor, player, x, y, z);
        }
        return PermissionsManager.hasCapability(actor, Capability.TeleportToCoordinates)
                && teleportObject(object, x, y, z);
    }

    private static boolean teleportObject(IsoObject object, float x, float y, float z, IsoGridSquare expected) {
        if (object == null || GameClient.client || IsoWorld.instance == null
                || !(x >= Integer.MIN_VALUE && x < 0x1.0p31f && y >= Integer.MIN_VALUE && y < 0x1.0p31f
                && z >= -32 && z <= 31)) {
            return false;
        }

        IsoCell cell = IsoWorld.instance.currentCell;
        IsoGridSquare source = object.getSquare();
        if (cell == null || !isActive(source, false)
                || cell.getGridSquare(source.getX(), source.getY(), source.getZ()) != source) {
            return false;
        }
        IsoGridSquare square = cell.getGridSquare(PZMath.fastfloor(x), PZMath.fastfloor(y), PZMath.fastfloor(z));
        if (!isActive(square, false) || (expected != null && expected != square)) {
            return false;
        }

        if (object instanceof IsoPlayer player) {
            return movePlayer(player, square, x, y, z);
        }
        if (object instanceof IsoMovingObject moving) {
            if (GameServer.server || moving.getClass() != IsoMovingObject.class || moving.isDestroyed()
                    || moving.getMovingSquare() != source || !source.getMovingObjects().contains(moving)
                    || !canStandOn(square, false)) {
                return false;
            }
            moveEntity(moving, square, x, y, z);
            return true;
        }
        return moveTileObject(cell, object, source, square);
    }

    private static boolean movePlayer(IsoPlayer player, IsoGridSquare square, float x, float y, float z) {
        if (player instanceof IsoAnimal || player.isAnimal() || player.isDead()
                || player.getVehicle() != null || player.isAsleep()
                || player.isClimbing() || player.isFalling() || player.isRagdoll()
                || player.isGrappling() || player.isBeingGrappled() || player.hasAttachedAnimals()
                || !canStandOn(square, false)) {
            return false;
        }
        if (GameServer.server) {
            UdpConnection connection = GameServer.udpEngine == null ? null : GameServer.getConnectionFromPlayer(player);
            if (connection == null || !connection.isFullyConnected() || !connection.hasPlayer(player)
                    || GameServer.isDelayedDisconnect(connection) || player.getNetworkCharacterAI() == null) {
                return false;
            }
            // Vanilla compares the player's current position with the destination when syncing new observers.
            GameServer.sendTeleport(player, x, y, z);
        }
        player.setSitOnFurnitureObject(null);
        moveEntity(player, square, x, y, z);
        return true;
    }

    private static void moveEntity(IsoMovingObject object, IsoGridSquare square, float x, float y, float z) {
        object.setForceX(x);
        object.setForceY(y);
        object.setZ(z);
        object.setSquare(square);
        object.setCurrentSquare(square);
        object.setLast(square);
        object.setMovingSquare(square);
    }

    private static boolean moveTileObject(IsoCell cell, IsoObject object, IsoGridSquare source, IsoGridSquare square) {
        Class<?> type = object.getClass();
        int sourceIndex = source.getObjects().indexOf(object);
        if ((type != IsoObject.class && type != IsoDoor.class) || sourceIndex < 0
                || object.isFloor() || object.isStairsObject() || object.isTableTopObject()
                || object.hasProperty(IsoPropertyType.DOUBLE_DOOR) || object.hasProperty(IsoPropertyType.GARAGE_DOOR)
                || IsoObjectUtils.isObjectMultiSquare(object)) {
            return false;
        }
        if (source == square) {
            return true;
        }
        if (!isActive(source, true) || !isActive(square, true) || !canStandOn(square, true)
                || square.getObjects().contains(object) || square.getSpecialObjects().contains(object)
                || (GameServer.server && (GameServer.udpEngine == null || sourceIndex > Short.MAX_VALUE))) {
            return false;
        }

        boolean special = source.getSpecialObjects().contains(object);
        if (object instanceof IsoDoor door && (!special || !isActive(door.getOppositeSquare(), true)
                || door.isBarricaded() || !canPlaceDoor(cell, door, square))) {
            return false;
        }

        // The remove packet identifies the old square and index, so capture it before changing registration.
        RemoveItemFromSquarePacket removal = null;
        if (GameServer.server) {
            removal = new RemoveItemFromSquarePacket();
            removal.set(object);
        }
        if (source.RemoveTileObject(object, false) < 0) {
            return false;
        }
        object.setSquare(square);
        for (int i = 0; i < object.getContainerCount(); i++) {
            object.getContainerByIndex(i).setSourceGrid(square);
        }
        if (special) {
            square.AddSpecialObject(object);
        } else {
            square.AddTileObject(object);
        }
        if (removal != null) {
            object.flagForHotSave();
            removal.sendToRelativeClients(
                    PacketTypes.PacketType.RemoveItemFromSquare, null, source.getX(), source.getY());
            object.transmitCompleteItemToClients();
        }
        return true;
    }

    private static boolean canPlaceDoor(IsoCell cell, IsoDoor door, IsoGridSquare square) {
        return isClearDoorEdge(cell, square, door.getSpriteEdge(true))
                && (!door.isOpen() || isClearDoorEdge(cell, square, door.getSpriteEdge(false)));
    }

    private static boolean isClearDoorEdge(IsoCell cell, IsoGridSquare square, IsoDirections edge) {
        int x = square.getX() + edge.dx();
        int y = square.getY() + edge.dy();
        IsoGridSquare opposite = cell.getGridSquare(x, y, square.getZ());
        IsoGridSquare owner = edge == IsoDirections.N || edge == IsoDirections.W ? square : opposite;
        boolean northSouth = edge == IsoDirections.N || edge == IsoDirections.S;
        return isActive(opposite, true) && owner.getDoorOrWindow(northSouth) == null
                && IsoBarricade.GetBarricadeOnSquare(square, edge) == null
                && IsoBarricade.GetBarricadeOnSquare(opposite, edge.Rot180()) == null;
    }

    private static boolean isActive(IsoGridSquare square, boolean writable) {
        IsoChunk chunk = square == null ? null : square.getChunk();
        return chunk != null && chunk.loaded && (!writable || !chunk.preventHotSave);
    }

    private static boolean canStandOn(IsoGridSquare square, boolean requireUnoccupied) {
        return square.isFree(requireUnoccupied) && (!square.isWaterSquare() || square.hasFloorOverWater())
                && !square.isVehicleIntersecting();
    }
}
