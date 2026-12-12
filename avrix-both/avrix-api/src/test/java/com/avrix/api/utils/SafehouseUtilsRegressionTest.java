package com.avrix.api.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoPlayer;
import zombie.core.random.RandStandard;
import zombie.core.raknet.UdpEngine;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.areas.IsoBuilding;
import zombie.iso.areas.SafeHouse;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.ServerOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SafehouseUtilsRegressionTest {
    private final boolean previousClient = GameClient.client;
    private final boolean previousServer = GameServer.server;
    private final UdpEngine previousEngine = GameServer.udpEngine;
    private final IsoWorld previousWorld = IsoWorld.instance;
    private final List<SafeHouse> previousHouses = new ArrayList<>(SafeHouse.getSafehouseList());

    @BeforeAll
    static void initializeGameRandomizer() {
        RandStandard.INSTANCE.init();
    }

    @BeforeEach
    void resetRegistry() {
        GameClient.client = false;
        GameServer.server = false;
        GameServer.udpEngine = null;
        SafeHouse.getSafehouseList().clear();
    }

    @AfterEach
    void restoreGameState() {
        SafeHouse.getSafehouseList().clear();
        SafeHouse.getSafehouseList().addAll(previousHouses);
        IsoWorld.instance = previousWorld;
        GameServer.udpEngine = previousEngine;
        GameClient.client = previousClient;
        GameServer.server = previousServer;
    }

    @Test
    void administrativeCreationAcceptsDisjointRectanglesAndRejectsDuplicateOrInvalidBounds() {
        IsoPlayer owner = player("owner");

        SafeHouse house = SafehouseUtils.create(owner, 100, 200, 5, 6, "  Workshop  ");

        assertThat(house).isNotNull();
        assertThat(house.getTitle()).isEqualTo("Workshop");
        assertThat(SafehouseUtils.getAt(104, 205)).isSameAs(house);
        assertThat(SafehouseUtils.create(owner, 100, 200, 5, 6, "Duplicate")).isNull();
        assertThat(SafehouseUtils.create(owner, 98, 198, 4, 4, "Overlap")).isNull();
        assertThat(SafehouseUtils.create(owner, Integer.MAX_VALUE - 1, 200, 2, 6, "Overflow")).isNull();
        assertThat(SafehouseUtils.create(owner, -1, 0, 1, 1, "Reserved ID")).isNull();
        SafeHouse adjacent = SafehouseUtils.create(owner, 105, 200, 5, 6, "Adjacent");
        assertThat(adjacent).isNotNull();
        assertThat(SafehouseUtils.getSafehouses()).containsExactly(house, adjacent);
    }

    @Test
    void removalAndMembershipRequireRealChangesToTheRegisteredHouse() {
        SafeHouse house = SafehouseUtils.create(player("owner"), 100, 200, 5, 6, null);
        assertThat(house).isNotNull();

        assertThat(SafehouseUtils.removeMember(house, " owner ")).isFalse();
        assertThat(SafehouseUtils.kickMember(house, "owner")).isFalse();
        assertThat(SafehouseUtils.addMember(house, "  guest ")).isTrue();
        assertThat(SafehouseUtils.addMember(house, "guest")).isFalse();
        house.setRespawnInSafehouse(true, "guest");
        assertThat(SafehouseUtils.kickMember(house, " guest ")).isTrue();
        assertThat(house.isRespawnInSafehouse("guest")).isFalse();
        assertThat(SafehouseUtils.removeMember(house, "guest")).isFalse();
        assertThat(SafehouseUtils.remove(house)).isTrue();
        assertThat(SafehouseUtils.remove(house)).isFalse();
        assertThat(SafehouseUtils.addMember(house, "guest")).isFalse();
        assertThat(SafehouseUtils.getSafehouses()).isEmpty();
    }

    @Test
    void removingAnOnlineMemberUpdatesTheConnectedCountImmediately() {
        SafeHouse house = new SafeHouse(100, 200, 5, 6, "owner");
        SafeHouse.getSafehouseList().add(house);
        GameServer.server = true;
        short playerId = 52;
        IsoPlayer previous = GameServer.IDToPlayerMap.put(playerId, player("guest"));
        try {
            assertThat(SafehouseUtils.addMember(house, "guest")).isTrue();
            assertThat(house.getPlayerConnected()).isEqualTo(1);
            assertThat(SafehouseUtils.removeMember(house, "guest")).isTrue();
            assertThat(house.getPlayerConnected()).isZero();
        } finally {
            if (previous == null) {
                GameServer.IDToPlayerMap.remove(playerId);
            } else {
                GameServer.IDToPlayerMap.put(playerId, previous);
            }
        }
    }

    @Test
    void claimRejectsSoloDisabledAndNonBuildingSquaresAndAcceptsAValidBuilding() {
        IsoPlayer player = player("claimant");
        IsoGridSquare square = mock(IsoGridSquare.class);
        ServerOptions options = ServerOptions.getInstance();
        boolean previousPlayerOption = options.playerSafehouse.getValue();
        boolean previousAdminOption = options.adminSafehouse.getValue();
        boolean previousNonResidential = options.safehouseAllowNonResidential.getValue();
        int previousDays = options.safehouseDaySurvivedToClaim.getValue();
        try {
            assertThat(SafehouseUtils.getClaimRejection(square, player)).contains("multiplayer");
            GameServer.server = true;
            options.playerSafehouse.setValue(false);
            options.adminSafehouse.setValue(false);
            assertThat(SafehouseUtils.getClaimRejection(square, player)).contains("not enabled");

            options.playerSafehouse.setValue(true);
            options.safehouseAllowNonResidential.setValue(true);
            options.safehouseDaySurvivedToClaim.setValue(0);
            when(square.isOutside()).thenReturn(true);
            assertThat(SafehouseUtils.getClaimRejection(square, player)).contains("inside a building");
            when(square.isOutside()).thenReturn(false);
            assertThat(SafehouseUtils.getClaimRejection(square, player)).contains("inside a building");

            IsoBuilding building = mock(IsoBuilding.class);
            BuildingDef bounds = mock(BuildingDef.class);
            when(square.getBuilding()).thenReturn(building);
            when(building.getDef()).thenReturn(bounds);
            when(bounds.getX()).thenReturn(100);
            when(bounds.getY()).thenReturn(200);
            when(bounds.getX2()).thenReturn(105);
            when(bounds.getY2()).thenReturn(206);
            when(bounds.getW()).thenReturn(5);
            when(bounds.getH()).thenReturn(6);
            when(player.getX()).thenReturn(101.0f);
            when(player.getY()).thenReturn(201.0f);
            when(player.getCurrentSquare()).thenReturn(square);
            IsoWorld world = mock(IsoWorld.class);
            IsoCell cell = mock(IsoCell.class);
            world.currentCell = cell;
            when(world.getCell()).thenReturn(cell);
            when(cell.getObjectList()).thenReturn(Set.of());
            IsoWorld.instance = world;

            assertThat(SafehouseUtils.getClaimRejection(square, player)).isEmpty();
            SafeHouse.getSafehouseList().add(new SafeHouse(106, 200, 2, 2, "neighbor"));
            assertThat(SafehouseUtils.getClaimRejection(square, player)).contains("overlaps");
        } finally {
            options.playerSafehouse.setValue(previousPlayerOption);
            options.adminSafehouse.setValue(previousAdminOption);
            options.safehouseAllowNonResidential.setValue(previousNonResidential);
            options.safehouseDaySurvivedToClaim.setValue(previousDays);
        }
    }

    private static IsoPlayer player(String username) {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn(username);
        return player;
    }
}
