package com.avrix.api.utils;

import com.avrix.api.mixins.common.ZombiePopulationAccess;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import zombie.iso.IsoCell;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.popman.ZombiePopulationManager;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ZombiePopulationUtilsTest {

    @Test
    void doesNotCallPopulationBeforeInitializationOrAfterShutdown() {
        ZombiePopulationManager manager = mock(ZombiePopulationManager.class);
        ZombiePopulationAccess access = mock(ZombiePopulationAccess.class);
        IsoMetaGrid grid = mock(IsoMetaGrid.class);
        when(access.avrixIsPopulationReady()).thenReturn(false, true, false);
        ZombiePopulationUtils.PopulationRequest request = (population, lifecycle, metaGrid) -> {
            assertTrue(Thread.holdsLock(population));
            population.createHordeFromTo(100, 200, 101, 201, 2);
            return true;
        };

        assertFalse(ZombiePopulationUtils.withInitializedPopulation(manager, access, grid, request));
        verifyNoInteractions(manager);
        assertTrue(ZombiePopulationUtils.withInitializedPopulation(manager, access, grid, request));
        assertFalse(ZombiePopulationUtils.withInitializedPopulation(manager, access, grid, request));
        InOrder calls = inOrder(manager);
        calls.verify(manager).createHordeFromTo(100, 200, 101, 201, 2);
        calls.verifyNoMoreInteractions();
    }

    @Test
    void minimumCanEqualTheExistingPositiveMaximum() {
        ZombiePopulationManager manager = mock(ZombiePopulationManager.class);
        ZombiePopulationAccess access = mock(ZombiePopulationAccess.class);
        when(access.avrixGetMaxPerChunk()).thenReturn(6.5f);

        assertTrue(ZombiePopulationUtils.applyChunkLimit(manager, access, 6.5f, true));

        InOrder calls = inOrder(manager);
        calls.verify(manager).setZombiesMinPerChunk(6.5f);
        calls.verify(manager).onConfigReloaded();
        calls.verifyNoMoreInteractions();
    }

    @Test
    void maximumCanBeZeroWhenTheExistingMinimumIsZero() {
        ZombiePopulationManager manager = mock(ZombiePopulationManager.class);
        ZombiePopulationAccess access = mock(ZombiePopulationAccess.class);
        when(access.avrixGetMinPerChunk()).thenReturn(0.0f);

        assertTrue(ZombiePopulationUtils.applyChunkLimit(manager, access, 0.0f, false));

        InOrder calls = inOrder(manager);
        calls.verify(manager).setZombiesMaxPerChunk(0.0f);
        calls.verify(manager).onConfigReloaded();
        calls.verifyNoMoreInteractions();
    }

    @Test
    void maximumCannotFallBelowTheMinimumJustAppliedToTheManager() {
        ZombiePopulationManager manager = mock(ZombiePopulationManager.class);
        ZombiePopulationAccess access = mock(ZombiePopulationAccess.class);
        AtomicReference<Float> minimum = new AtomicReference<>(0.0f);
        when(access.avrixGetMinPerChunk()).thenAnswer(invocation -> minimum.get());
        when(access.avrixGetMaxPerChunk()).thenReturn(10.0f);
        doAnswer(invocation -> {
            minimum.set(invocation.getArgument(0));
            return null;
        }).when(manager).setZombiesMinPerChunk(anyFloat());

        assertTrue(ZombiePopulationUtils.applyChunkLimit(manager, access, 6.5f, true));
        assertEquals(6.5f, minimum.get().floatValue());
        assertFalse(ZombiePopulationUtils.applyChunkLimit(manager, access, 0.0f, false));

        InOrder calls = inOrder(manager);
        calls.verify(manager).setZombiesMinPerChunk(6.5f);
        calls.verify(manager).onConfigReloaded();
        calls.verifyNoMoreInteractions();
    }

    @Test
    void publicCellCommandsRejectALoadedJavaWorldWithoutAReadyNativePopulation() {
        IsoWorld previousWorld = IsoWorld.instance;
        boolean previousServer = GameServer.server;
        boolean previousClient = GameClient.client;
        Thread previousThread = GameServer.mainThread;
        try {
            GameServer.server = true;
            GameClient.client = false;
            GameServer.mainThread = Thread.currentThread();
            IsoWorld.instance = mock(IsoWorld.class);
            IsoWorld.instance.currentCell = mock(IsoCell.class);
            when(IsoWorld.instance.getMetaGrid()).thenReturn(mock(IsoMetaGrid.class));

            assertFalse(ZombiePopulationUtils.clearCell(0, 0));
            assertFalse(ZombiePopulationUtils.spawnNow(0, 0));
        } finally {
            IsoWorld.instance = previousWorld;
            GameServer.server = previousServer;
            GameClient.client = previousClient;
            GameServer.mainThread = previousThread;
        }
    }

    @Test
    void invalidChunkLimitsDoNotMutateOrReloadTheManager() {
        ZombiePopulationManager manager = mock(ZombiePopulationManager.class);
        ZombiePopulationAccess access = mock(ZombiePopulationAccess.class);
        when(access.avrixGetMaxPerChunk()).thenReturn(12.0f);
        when(access.avrixGetMinPerChunk()).thenReturn(4.0f);

        for (float invalid : new float[]{Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, -1.0f}) {
            assertFalse(ZombiePopulationUtils.applyChunkLimit(manager, access, invalid, true));
            assertFalse(ZombiePopulationUtils.applyChunkLimit(manager, access, invalid, false));
        }
        assertFalse(ZombiePopulationUtils.applyChunkLimit(manager, access, 12.01f, true));
        assertFalse(ZombiePopulationUtils.applyChunkLimit(manager, access, 3.99f, false));
        verifyNoInteractions(manager);
    }

    @Test
    void spawnAreaUsesAnInclusiveLastSquareWithoutIntegerOverflow() {
        IsoMetaGrid grid = mock(IsoMetaGrid.class);
        when(grid.isValidSquare(254, 254)).thenReturn(true);
        when(grid.isValidSquare(255, 255)).thenReturn(true);

        assertTrue(ZombiePopulationUtils.isValidSpawnArea(grid, 254, 254, 2, 2));
        assertTrue(ZombiePopulationUtils.isValidSpawnArea(grid, 255, 255, 1, 1));
        assertFalse(ZombiePopulationUtils.isValidSpawnArea(grid, 254, 254, 3, 2));
        assertFalse(ZombiePopulationUtils.isValidSpawnArea(grid, 254, 254, 0, 2));
        assertFalse(ZombiePopulationUtils.isValidSpawnArea(grid, 254, 254, Integer.MAX_VALUE, 2));
    }

    @Test
    void populationCellBoundsIncludeBothEdgesAndExcludeOutOfMapCoordinates() {
        IsoMetaGrid grid = mock(IsoMetaGrid.class);
        when(grid.getMinX()).thenReturn(-2);
        when(grid.getMaxX()).thenReturn(3);
        when(grid.getMinY()).thenReturn(4);
        when(grid.getMaxY()).thenReturn(8);

        assertTrue(ZombiePopulationUtils.isValidPopulationCell(grid, -2, 4));
        assertTrue(ZombiePopulationUtils.isValidPopulationCell(grid, 3, 8));
        assertFalse(ZombiePopulationUtils.isValidPopulationCell(grid, -3, 4));
        assertFalse(ZombiePopulationUtils.isValidPopulationCell(grid, 3, 9));
    }
}
