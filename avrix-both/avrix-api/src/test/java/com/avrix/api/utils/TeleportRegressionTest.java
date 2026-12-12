package com.avrix.api.utils;

import com.avrix.api.permissions.PermissionsManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import zombie.GameTime;
import zombie.Lua.LuaEventManager;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.NetworkPlayerAI;
import zombie.characters.animals.IsoAnimal;
import zombie.core.Core;
import zombie.core.math.PZMath;
import zombie.core.raknet.UdpConnection;
import zombie.core.raknet.UdpEngine;
import zombie.core.skinnedmodel.animation.debug.AnimationPlayerRecorder;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.LosUtil;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.areas.isoregion.IsoRegions;
import zombie.iso.objects.IsoDoor;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteGrid;
import zombie.iso.sprite.IsoSpriteManager;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.PacketTypes;
import zombie.network.packets.RemoveItemFromSquarePacket;
import zombie.pathfind.nativeCode.PathfindNative;
import zombie.vehicles.BaseVehicle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TeleportRegressionTest {
    private IsoWorld previousWorld;
    private boolean previousServer;
    private boolean previousClient;
    private UdpEngine previousEngine;
    private IsoCell cell;
    private IsoChunk loadedChunk;

    @BeforeEach
    void setUp() {
        previousWorld = IsoWorld.instance;
        previousServer = GameServer.server;
        previousClient = GameClient.client;
        previousEngine = GameServer.udpEngine;
        GameClient.client = false;
        GameServer.server = false;
        GameServer.udpEngine = null;
        cell = mock(IsoCell.class);
        IsoWorld.instance = mock(IsoWorld.class);
        IsoWorld.instance.currentCell = cell;
        loadedChunk = mock(IsoChunk.class);
        loadedChunk.loaded = true;
        when(cell.getGridSquare(anyDouble(), anyDouble(), anyDouble())).thenAnswer(call -> cell.getGridSquare(
                PZMath.fastfloor(call.<Double>getArgument(0)), PZMath.fastfloor(call.<Double>getArgument(1)),
                PZMath.fastfloor(call.<Double>getArgument(2))));
    }

    @AfterEach
    void restoreWorld() {
        GameServer.udpEngine = previousEngine;
        GameServer.server = previousServer;
        GameClient.client = previousClient;
        IsoWorld.instance = previousWorld;
    }

    @Test
    void registeredMovingObjectTransfersMembershipAndPreservesDestinationCoordinates() {
        IsoGridSquare source = square(10, 20, -1);
        IsoGridSquare destination = square(70, 20, 2);
        IsoMovingObject object = movingObject(source);

        assertThat(TeleportUtils.teleportObject(object, 70.25f, 20.75f, 2)).isTrue();
        assertThat(source.getMovingObjects()).isEmpty();
        assertThat(destination.getMovingObjects()).containsExactly(object);
        assertThat(object.getMovingSquare()).isSameAs(destination);
        assertThat(object.getCurrentSquare()).isSameAs(destination);
        assertThat(object.getLastSquare()).isSameAs(destination);
        assertThat(object.getX()).isEqualTo(70.25f);
        assertThat(object.getY()).isEqualTo(20.75f);
        assertThat(object.getZ()).isEqualTo(2);
        assertThat(object.getLastX()).isEqualTo(object.getX());
        assertThat(object.getNextY()).isEqualTo(object.getY());
    }

    @Test
    void invalidPositionUnloadedSquareAndMissingFloorDoNotChangeRegistration() {
        IsoGridSquare source = square(10, 20, 0);
        IsoGridSquare unloaded = square(70, 20, 0);
        unloaded.chunk = mock(IsoChunk.class);
        IsoGridSquare noFloor = square(71, 20, 0);
        noFloor.getProperties().unset(IsoFlagType.solidfloor);
        square(0, 20, 0);
        IsoMovingObject object = movingObject(source);

        assertThat(TeleportUtils.teleportObject(object, Float.NaN, 20, 0)).isFalse();
        assertThat(TeleportUtils.teleportObject(object, 10, 20, 32)).isFalse();
        assertThat(TeleportUtils.teleportObject(object, unloaded)).isFalse();
        assertThat(TeleportUtils.teleportObject(object, noFloor)).isFalse();
        assertThat(object.getCurrentSquare()).isSameAs(source);
        assertThat(source.getMovingObjects()).containsExactly(object);
        assertThat(unloaded.getMovingObjects()).isEmpty();
        assertThat(noFloor.getMovingObjects()).isEmpty();
    }

    @Test
    void playerPassedAsObjectUsesServerTeleportBeforeLeavingTheSource() {
        IsoGridSquare source = square(10, 20, 0);
        IsoGridSquare destination = spy(square(70, 20, 0));
        when(cell.getGridSquare(70, 20, 0)).thenReturn(destination);
        doReturn(false).when(destination).isVehicleIntersecting();
        IsoPlayer player = player(source);
        UdpConnection connection = mock(UdpConnection.class);
        when(connection.isFullyConnected()).thenReturn(true);
        when(connection.hasPlayer(player)).thenReturn(true);
        when(player.getNetworkCharacterAI()).thenReturn(mock(NetworkPlayerAI.class));
        GameServer.server = true;
        GameServer.udpEngine = mock(UdpEngine.class);

        try (MockedStatic<GameServer> server = mockStatic(GameServer.class)) {
            server.when(() -> GameServer.getConnectionFromPlayer(player)).thenReturn(connection);
            server.when(() -> GameServer.sendTeleport(player, 70.5f, 20.5f, 0)).thenAnswer(call -> {
                verify(player, never()).setForceX(anyFloat());
                assertThat(source.getMovingObjects()).containsExactly(player);
                assertThat(destination.getMovingObjects()).isEmpty();
                return null;
            });

            assertThat(TeleportUtils.teleportObject(player, destination)).isTrue();
            server.verify(() -> GameServer.sendTeleport(player, 70.5f, 20.5f, 0));
        }

        assertThat(source.getMovingObjects()).isEmpty();
        assertThat(destination.getMovingObjects()).containsExactly(player);
        verify(player).setCurrentSquare(destination);
        verify(player).setForceX(70.5f);
        verify(player).setForceY(20.5f);
    }

    @Test
    void deadMountedAndAnimalTargetsRemainInTheirSourceSquare() {
        IsoGridSquare source = square(10, 20, 0);
        IsoGridSquare destination = square(70, 20, 0);
        IsoPlayer dead = player(source);
        when(dead.isDead()).thenReturn(true);
        IsoPlayer mounted = player(source);
        when(mounted.getVehicle()).thenReturn(mock(BaseVehicle.class));
        IsoAnimal animal = mock(IsoAnimal.class);
        when(animal.getSquare()).thenReturn(source);
        source.getMovingObjects().add(animal);

        assertThat(TeleportUtils.teleportPlayer(dead, destination)).isFalse();
        assertThat(TeleportUtils.teleportPlayer(mounted, destination)).isFalse();
        assertThat(TeleportUtils.teleportObject(animal, destination)).isFalse();
        assertThat(source.getMovingObjects()).containsExactly(dead, mounted, animal);
        assertThat(destination.getMovingObjects()).isEmpty();
    }

    @Test
    void permissionToTeleportToCoordinatesDoesNotGrantTeleportingAnotherPlayerAsAnObject() {
        IsoGridSquare source = square(10, 20, 0);
        IsoGridSquare destination = square(70, 20, 0);
        IsoPlayer actor = mock(IsoPlayer.class);
        IsoPlayer target = player(source);

        try (MockedStatic<PermissionsManager> permissions = mockStatic(PermissionsManager.class)) {
            permissions.when(() -> PermissionsManager.hasCapability(actor, Capability.TeleportToCoordinates))
                    .thenReturn(true);

            assertThat(TeleportUtils.teleportObject(actor, target, 70.5f, 20.5f, 0)).isFalse();
        }

        assertThat(source.getMovingObjects()).containsExactly(target);
        assertThat(destination.getMovingObjects()).isEmpty();
    }

    @Test
    void serverMovesDoorRegistrationAndReplicatesRemovalThenAddition() {
        IsoGridSquare source = spy(square(10, 20, 0));
        IsoGridSquare destination = spy(square(70, 20, 0));
        when(cell.getGridSquare(10, 20, 0)).thenReturn(source);
        when(cell.getGridSquare(70, 20, 0)).thenReturn(destination);
        square(9, 20, 0);
        square(69, 20, 0);
        IsoDoor door = spy(doorAt(source));
        source.getObjects().set(0, door);
        source.getSpecialObjects().set(0, door);
        doNothing().when(door).removeFromWorld();
        doNothing().when(door).addToWorld();
        doNothing().when(source).RecalcAllWithNeighbours(true);
        doNothing().when(destination).RecalcAllWithNeighbours(true);
        doReturn(false).when(destination).isVehicleIntersecting();
        doAnswer(call -> {
            assertThat(door.getSquare()).isSameAs(destination);
            assertThat(destination.getSpecialObjects()).containsExactly(door);
            return null;
        }).when(door).transmitCompleteItemToClients();

        boolean previousNativePaths = PathfindNative.useNativeCode;
        float previousLightTime = IsoGridSquare.getRecalcLightTime();
        float previousLightUpdate = GameTime.instance.lightSourceUpdate;
        int previousDirtyLights = Core.dirtyGlobalLightsCount;
        boolean[] previousLosCache = LosUtil.cachecleared.clone();
        PathfindNative.useNativeCode = true;
        GameServer.server = true;
        GameServer.udpEngine = mock(UdpEngine.class);
        GameTime.instance.lightSourceUpdate = 0;
        try (MockedStatic<LuaEventManager> ignoredEvents = mockStatic(LuaEventManager.class);
             MockedStatic<IsoRegions> ignoredRegions = mockStatic(IsoRegions.class);
             MockedConstruction<RemoveItemFromSquarePacket> packets = mockConstruction(
                     RemoveItemFromSquarePacket.class, (packet, context) -> doAnswer(call -> {
                         assertThat(door.getSquare()).isSameAs(source);
                         assertThat(door.getObjectIndex()).isZero();
                         return null;
                     }).when(packet).set(door))) {
            assertThat(TeleportUtils.teleportObject(door, destination)).isTrue();

            assertThat(source.getObjects()).isEmpty();
            assertThat(source.getSpecialObjects()).isEmpty();
            assertThat(destination.getObjects()).containsExactly(door);
            assertThat(destination.getSpecialObjects()).containsExactly(door);
            assertThat(VisibilityUtils.hasLineOfSight(cell, 9, 20, 0, 10, 20, 0)).isTrue();
            assertThat(VisibilityUtils.hasLineOfSight(cell, 69, 20, 0, 70, 20, 0)).isFalse();
            assertThat(GameTime.instance.lightSourceUpdate).isEqualTo(100);
            verify(source).RecalcAllWithNeighbours(true);
            verify(destination).RecalcAllWithNeighbours(true);
            RemoveItemFromSquarePacket packet = packets.constructed().getFirst();
            var replication = inOrder(packet, door);
            replication.verify(packet).sendToRelativeClients(PacketTypes.PacketType.RemoveItemFromSquare, null, 10, 20);
            replication.verify(door).transmitCompleteItemToClients();
        } finally {
            PathfindNative.useNativeCode = previousNativePaths;
            IsoGridSquare.setRecalcLightTime(previousLightTime);
            GameTime.instance.lightSourceUpdate = previousLightUpdate;
            Core.dirtyGlobalLightsCount = previousDirtyLights;
            System.arraycopy(previousLosCache, 0, LosUtil.cachecleared, 0, previousLosCache.length);
        }
    }

    @Test
    void multiTileDoorCannotBePartiallyMoved() {
        IsoGridSquare source = square(10, 20, 0);
        IsoGridSquare destination = square(70, 20, 0);
        IsoDoor door = doorAt(source);
        door.getSprite().setSpriteGrid(new IsoSpriteGrid(2, 1));

        assertThat(TeleportUtils.teleportObject(door, destination)).isFalse();
        assertThat(door.getSquare()).isSameAs(source);
        assertThat(source.getObjects()).containsExactly(door);
        assertThat(source.getSpecialObjects()).containsExactly(door);
        assertThat(destination.getObjects()).isEmpty();
        assertThat(destination.getSpecialObjects()).isEmpty();
    }

    private IsoGridSquare square(int x, int y, int z) {
        IsoGridSquare square = new IsoGridSquare(cell, null, x, y, z);
        square.chunk = loadedChunk;
        square.getProperties().set(IsoFlagType.solidfloor);
        when(cell.getGridSquare(x, y, z)).thenReturn(square);
        return square;
    }

    private static IsoMovingObject movingObject(IsoGridSquare source) {
        IsoMovingObject object;
        // The animation recorder scans the game's recording directory on first construction.
        try (MockedConstruction<AnimationPlayerRecorder> ignored = mockConstruction(AnimationPlayerRecorder.class)) {
            object = new IsoMovingObject(false);
        }
        object.setPosition(source.getX() + 0.5f, source.getY() + 0.5f, source.getZ());
        object.setSquare(source);
        object.setCurrentSquare(source);
        object.setLast(source);
        object.setMovingSquare(source);
        return object;
    }

    private static IsoPlayer player(IsoGridSquare source) {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getSquare()).thenReturn(source);
        doCallRealMethod().when(player).setMovingSquare(any(IsoGridSquare.class));
        player.setMovingSquare(source);
        return player;
    }

    private IsoDoor doorAt(IsoGridSquare source) {
        IsoDoor door = new IsoDoor(cell);
        door.setSprite(IsoSprite.CreateSprite(IsoSpriteManager.instance));
        door.setSquare(source);
        source.getObjects().add(door);
        source.getSpecialObjects().add(door);
        return door;
    }
}
