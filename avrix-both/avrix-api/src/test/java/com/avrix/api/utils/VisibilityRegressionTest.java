package com.avrix.api.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.core.properties.IsoPropertyType;
import zombie.core.properties.PropertyContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.LosUtil;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoWindow;
import zombie.iso.sprite.IsoSprite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VisibilityRegressionTest {
    private IsoWorld previousWorld;
    private IsoCell cell;

    @BeforeEach
    void setUp() {
        previousWorld = IsoWorld.instance;
        cell = mock(IsoCell.class);
        IsoWorld.instance = mock(IsoWorld.class);
        IsoWorld.instance.currentCell = cell;
    }

    @AfterEach
    void restoreWorld() {
        IsoWorld.instance = previousWorld;
    }

    @Test
    void openTraceAndSameSquareAreClearWithoutHits() {
        for (int x = 10; x <= 14; x++) {
            square(x, 20);
        }

        assertThat(VisibilityUtils.hasLineOfSight(10.2f, 20.8f, 0, 14.8f, 20.4f, 0)).isTrue();
        assertThat(VisibilityUtils.raycast(10.2f, 20.8f, 0, 14.8f, 20.4f, 0)).isEmpty();
        assertThat(VisibilityUtils.hasLineOfSight(cell, 10.1f, 20.2f, 0, 10.8f, 20.9f, 0)).isTrue();
        assertThat(VisibilityUtils.raycast(cell, 10.1f, 20.2f, 0, 10.8f, 20.9f, 0)).isEmpty();
    }

    @Test
    void loadedDiagonalUsesTheGamesTileTraversalAndCollision() {
        for (int x = 10; x <= 14; x++) {
            for (int y = 20; y <= 22; y++) {
                square(x, y);
            }
        }
        IsoGridSquare blocker = cell.getGridSquare(12, 21, 0);
        blocker.visionMatrix = IsoGridSquare.setMatrixBit(blocker.visionMatrix, 0, 1, 1, true);

        assertThat(LosUtil.lineClear(cell, 10, 20, 0, 14, 22, 0, false)).isEqualTo(LosUtil.TestResults.Blocked);
        assertThat(VisibilityUtils.hasLineOfSight(cell, 10, 20, 0, 14, 22, 0)).isFalse();
        assertThat(VisibilityUtils.raycast(cell, 10, 20, 0, 14, 22, 0))
                .contains(new VisibilityUtils.RaycastHit(blocker, 12, 21.5f, 0.5f, LosUtil.TestResults.Blocked));
    }

    @Test
    void closedDoorBlocksAfterAWindowAndOpeningItClearsTheRay() {
        square(10, 20);
        IsoGridSquare windowSquare = square(11, 20);
        square(12, 20);
        IsoGridSquare doorSquare = square(13, 20);
        square(14, 20);

        IsoWindow window = new IsoWindow(cell);
        window.setSquare(windowSquare);
        windowSquare.getSpecialObjects().add(window);
        IsoDoor door = new IsoDoor(cell);
        IsoSprite sprite = mock(IsoSprite.class);
        PropertyContainer doorProperties = mock(PropertyContainer.class);
        when(sprite.getProperties()).thenReturn(doorProperties);
        when(doorProperties.has(IsoPropertyType.DOOR_TRANS)).thenReturn(true);
        door.setSprite(sprite);
        door.setSquare(doorSquare);
        doorSquare.getSpecialObjects().add(door);

        assertThat(VisibilityUtils.hasLineOfSight(cell, 10, 20, 0, 12, 20, 0)).isTrue();
        assertThat(VisibilityUtils.raycast(cell, 10, 20, 0, 12, 20, 0)).isEmpty();
        assertThat(VisibilityUtils.hasLineOfSight(cell, 10, 20, 0, 14, 20, 0)).isFalse();
        assertThat(VisibilityUtils.raycast(cell, 10, 20, 0, 14, 20, 0)).contains(
                new VisibilityUtils.RaycastHit(doorSquare, 13, 20.5f, 0.5f,
                        LosUtil.TestResults.ClearThroughClosedDoor));

        door.setOpen(true);
        assertThat(VisibilityUtils.hasLineOfSight(cell, 10, 20, 0, 14, 20, 0)).isTrue();
        assertThat(VisibilityUtils.raycast(cell, 10, 20, 0, 14, 20, 0)).isEmpty();
    }

    @Test
    void unloadedInteriorSquareLeavesTheRayUnresolvedInBothDirections() {
        square(10, 20);
        square(12, 20);

        assertThat(VisibilityUtils.hasLineOfSight(cell, 10, 20, 0, 12, 20, 0)).isFalse();
        assertThat(VisibilityUtils.hasLineOfSight(cell, 12, 20, 0, 10, 20, 0)).isFalse();
        assertThat(VisibilityUtils.raycast(cell, 10, 20, 0, 12, 20, 0)).isEmpty();
        assertThat(VisibilityUtils.raycast(cell, 12, 20, 0, 10, 20, 0)).isEmpty();
    }

    @Test
    void invalidCoordinatesCannotResolveToLoadedSquares() {
        square(0, 20);
        square(1, 20);
        square(2_000_000_000, 20);

        assertThat(VisibilityUtils.hasLineOfSight(cell, Float.NaN, 20, 0, 1, 20, 0)).isFalse();
        assertThat(VisibilityUtils.raycast(cell, 1, 20, 0, Float.NaN, 20, 0)).isEmpty();
        assertThat(VisibilityUtils.hasLineOfSight(cell, 0, 20, 0, 2_000_000_000, 20, 0)).isFalse();
        assertThat(VisibilityUtils.raycast(cell, 2_000_000_000, 20, 0, 0, 20, 0)).isEmpty();
    }

    private IsoGridSquare square(int x, int y) {
        IsoGridSquare square = new IsoGridSquare(cell, null, x, y, 0);
        when(cell.getGridSquare(x, y, 0)).thenReturn(square);
        return square;
    }
}
