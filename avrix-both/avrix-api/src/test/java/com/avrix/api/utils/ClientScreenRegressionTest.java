package com.avrix.api.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.iso.IsoCamera;
import zombie.iso.PlayerCamera;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;

class ClientScreenRegressionTest {

    private static final int BOTTOM_RIGHT = 3;

    private IsoPlayer[] previousPlayers;
    private int previousPlayerCount;
    private int previousWidth;
    private int previousHeight;
    private float previousInitialWidth;
    private PlayerCamera previousCamera;
    private float previousZoom;

    @BeforeEach
    void setUp() {
        previousPlayers = IsoPlayer.players.clone();
        previousPlayerCount = IsoPlayer.numPlayers;
        previousWidth = Core.width;
        previousHeight = Core.height;
        previousInitialWidth = Core.initialWidth;
        previousCamera = IsoCamera.cameras[BOTTOM_RIGHT];
        previousZoom = Core.getInstance().offscreenBuffer.getZoom(BOTTOM_RIGHT);

        Arrays.fill(IsoPlayer.players, null);
        IsoPlayer.numPlayers = 1;
        Core.width = 1280;
        Core.height = 720;
        Core.initialWidth = 1280.0f;
    }

    @AfterEach
    void tearDown() {
        System.arraycopy(previousPlayers, 0, IsoPlayer.players, 0, previousPlayers.length);
        IsoPlayer.numPlayers = previousPlayerCount;
        Core.width = previousWidth;
        Core.height = previousHeight;
        Core.initialWidth = previousInitialWidth;
        IsoCamera.cameras[BOTTOM_RIGHT] = previousCamera;
        Core.getInstance().offscreenBuffer.setZoom(BOTTOM_RIGHT, previousZoom);
    }

    @Test
    void roundTripsFractionalWorldCoordinatesOnAnUpperFloorInTheZoomedBottomRightViewport() {
        IsoPlayer.numPlayers = 4;
        IsoPlayer.players[BOTTOM_RIGHT] = mock(IsoPlayer.class);
        PlayerCamera camera = new PlayerCamera(BOTTOM_RIGHT);
        camera.offX = 200.75f;
        camera.offY = 100.25f;
        camera.rightClickX = 10.5f;
        camera.rightClickY = -5.0f;
        IsoCamera.cameras[BOTTOM_RIGHT] = camera;
        Core.getInstance().offscreenBuffer.setZoom(BOTTOM_RIGHT, 1.5f);

        ClientScreenUtils.ScreenPoint screen =
                ClientScreenUtils.worldToScreen(12.328125f, 8.1015625f, 2.0f, BOTTOM_RIGHT);

        assertThat(ClientScreenUtils.getZoom(BOTTOM_RIGHT)).isEqualTo(1.5f);
        assertThat(screen.x()).isCloseTo(679.6667f, within(0.0001f));
        assertThat(screen.y()).isEqualTo(476.5f);
        ClientScreenUtils.WorldPoint world = ClientScreenUtils.screenToWorld(screen.x(), screen.y(), 2, BOTTOM_RIGHT);
        assertThat(world.x()).isCloseTo(12.328125f, within(0.00001f));
        assertThat(world.y()).isCloseTo(8.1015625f, within(0.00001f));
        assertThat(world.z()).isEqualTo(2);
    }

    @Test
    void reportsNominalGeometryOutsideAWorldButDoesNotExposeACameraForTheEmptySlot() {
        assertThat(IsoCamera.cameras[0]).isNotNull();
        assertThat(ClientScreenUtils.getViewportWidth(0)).isEqualTo(1280);
        assertThat(ClientScreenUtils.getViewportHeight(0)).isEqualTo(720);

        assertThat(ClientScreenUtils.isOnScreen(new ClientScreenUtils.ScreenPoint(10.0f, 10.0f), 0)).isFalse();
        assertThatThrownBy(() -> ClientScreenUtils.getZoom(0)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> ClientScreenUtils.worldToScreen(0.0f, 0.0f, 0.0f, 0))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void treatsEmptySplitScreenQuadrantsAsInactiveAndUsesExclusiveRightAndBottomEdges() {
        IsoPlayer.numPlayers = 4;
        IsoPlayer.players[0] = mock(IsoPlayer.class);
        IsoPlayer.players[BOTTOM_RIGHT] = mock(IsoPlayer.class);
        ClientScreenUtils.ScreenPoint inside = new ClientScreenUtils.ScreenPoint(640.0f, 360.0f);

        assertThat(ClientScreenUtils.isOnScreen(inside, BOTTOM_RIGHT)).isTrue();
        assertThat(ClientScreenUtils.isOnScreen(new ClientScreenUtils.ScreenPoint(1280.0f, 360.0f), BOTTOM_RIGHT))
                .isFalse();
        assertThat(ClientScreenUtils.isOnScreen(new ClientScreenUtils.ScreenPoint(640.0f, 720.0f), BOTTOM_RIGHT))
                .isFalse();
        assertThat(ClientScreenUtils.getViewportLeft(1)).isEqualTo(640);
        assertThat(ClientScreenUtils.isOnScreen(new ClientScreenUtils.ScreenPoint(700.0f, 10.0f), 1)).isFalse();
        assertThatThrownBy(() -> ClientScreenUtils.screenToWorld(700.0f, 10.0f, 0, 1))
                .isInstanceOf(IllegalStateException.class);

        IsoPlayer.players[BOTTOM_RIGHT] = null;
        assertThat(ClientScreenUtils.isOnScreen(inside, BOTTOM_RIGHT)).isFalse();
    }
}
