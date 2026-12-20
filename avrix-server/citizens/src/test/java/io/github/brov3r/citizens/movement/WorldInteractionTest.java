package io.github.brov3r.citizens.movement;

import io.github.brov3r.citizens.npc.Citizen;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoPlayer;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldInteractionTest {

    private static final float TOLERANCE = 1e-4f;
    private static final float STEP_BUDGET = Navigator.SPEED * 0.1f;

    @Test
    void autonomousRouteOpensDoorAndStopsAtSolidCabinet() {
        FakeGrid grid = corridorGrid(3, 0);
        FakePassage door = new FakePassage();
        grid.passage(0, 0, 1, 0, door);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator route = Navigator.autonomous(start, 3, 0, null, grid);

        Citizen end = runToEnd(route, start, 3, 0);

        assertTrue(route.done());
        assertFalse(route.blocked());
        assertEquals(2.5f, end.x(), TOLERANCE);
        assertEquals(0.5f, end.y(), TOLERANCE);
        assertEquals(1, door.openCalls);
        assertEquals(1, door.closeCalls);
    }

    @Test
    void approachStopsBesideSolidCabinetWithoutUsingPassagesOrClimbing() {
        FakeGrid grid = new FakeGrid();
        grid.solidTarget(3, 0);
        grid.setTargetApproachable(true);
        FakePassage door = new FakePassage();
        grid.passage(2, 0, 3, 0, door);
        Citizen start = citizen(0.5f, 0.5f, 0f);

        assertNull(Navigator.approach(start, 0, 0, null, grid));
        Navigator navigator = Navigator.approach(start, 3, 0, null, grid);
        assertNotNull(navigator);
        Citizen current = start;
        for (int i = 0; i < 200 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f, null);
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            assertFalse(isInTile(current.x(), current.y(), 3, 0));
            assertNull(navigator.climbing());
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(2.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
        assertEquals(0, door.openCalls);
        assertEquals(0, door.clearCalls);
        assertEquals(0, door.closeCalls);
    }

    @Test
    void approachRevalidatesAndBlocksWhenFinalEdgeBecomesUnreachable() {
        FakeGrid grid = new FakeGrid();
        grid.solidTarget(3, 0);
        grid.setTargetApproachable(true);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.approach(start, 3, 0, null, grid);
        assertNotNull(navigator);
        Citizen current = start;
        boolean flipped = false;
        for (int i = 0; i < 300 && !navigator.done(); i++) {
            if (!flipped && current.x() >= 1.5f - TOLERANCE) {
                grid.setTargetApproachable(false);
                flipped = true;
            }
            current = navigator.advance(current, 0.1f, null);
            assertFalse(isInTile(current.x(), current.y(), 3, 0));
        }

        assertTrue(flipped);
        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
        assertFalse(isInTile(current.x(), current.y(), 3, 0));
    }

    @Test
    void approachNeverFinishesFromDiagonalNeighbor() {
        FakeGrid grid = new FakeGrid();
        grid.solidTarget(3, 0);
        grid.setTargetApproachable(true);
        grid.blockCell(2, 0);
        grid.blockCell(4, 0);
        grid.blockCell(3, 1);
        grid.blockCell(3, -1);
        Citizen start = citizen(2.5f, 1.5f, 0f);
        Navigator navigator = Navigator.approach(start, 3, 0, null, grid);
        assertNotNull(navigator);
        Citizen current = start;
        for (int i = 0; i < 200 && !navigator.done(); i++) {
            current = navigator.advance(current, 0.1f, null);
            assertFalse(isInTile(current.x(), current.y(), 3, 0));
        }

        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
    }

    @Test
    void approachNeverOpensPassageOrClimbsBlockedEdge() {
        FakeGrid passageGrid = corridorGrid(2, 0);
        FakePassage door = new FakePassage();
        passageGrid.passage(0, 0, 1, 0, door);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator passageNavigator = Navigator.approach(start, 2, 0, null, passageGrid);
        assertNotNull(passageNavigator);
        runToEnd(passageNavigator, start, 2, 0);

        assertTrue(passageNavigator.done());
        assertTrue(passageNavigator.blocked());
        assertEquals(0, door.openCalls);
        assertEquals(0, door.clearCalls);
        assertEquals(0, door.closeCalls);

        FakeGrid climbGrid = corridorGrid(2, 0);
        climbGrid.climb(0, 0, 1, 0, new Climb(0, 0, 1, 0, 0, false));
        Navigator climbNavigator = Navigator.approach(start, 2, 0, null, climbGrid);
        assertNotNull(climbNavigator);
        runToEnd(climbNavigator, start, 2, 0);

        assertTrue(climbNavigator.done());
        assertTrue(climbNavigator.blocked());
        assertNull(climbNavigator.climbing());
    }

    @Test
    void regularComeRemainsUnchangedForSolidTarget() {
        WorldGrid.StepCheck solidCabinet = (x, y, nx, ny, z) -> {
            if (Math.abs(nx - x) + Math.abs(ny - y) != 1) {
                return false;
            }
            return !((x == 3 && y == 0) || (nx == 3 && ny == 0));
        };
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 3, 0, solidCabinet);
        Citizen current = start;
        for (int i = 0; i < 100 && !navigator.done(); i++) {
            current = navigator.advance(current, 0.1f, null);
            assertFalse(isInTile(current.x(), current.y(), 3, 0));
        }

        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
    }

    @Test
    void stepCheckCanApproachDefaultsToCanWalk() {
        WorldGrid.StepCheck open = (x, y, nx, ny, z) -> true;
        WorldGrid.StepCheck blocked = (x, y, nx, ny, z) -> false;

        assertTrue(open.canApproach(0, 0, 1, 0, 0));
        assertFalse(blocked.canApproach(0, 0, 1, 0, 0));
    }

    @Test
    void worldInteractionRejectsMissingInputs() {
        Citizen start = citizen(0.5f, 0.5f, 0f);

        assertFalse(WorldInteraction.reachable(null, 1, 0, 0));
        assertFalse(WorldInteraction.reachable(start, 0, 0, 0));
        assertFalse(WorldInteraction.door(null, null, 1, 0, 0, true));
        assertFalse(WorldInteraction.door(start, null, 1, 0, 0, true));
    }

    private static FakeGrid corridorGrid(int targetX, int targetY) {
        FakeGrid grid = new FakeGrid();
        grid.solidTarget(targetX, targetY);
        grid.setTargetApproachable(true);
        grid.allowCell(0, 0);
        grid.allowCell(1, 0);
        grid.allowCell(2, 0);
        grid.blockEdge(0, 0, 1, 0);
        return grid;
    }

    private static Citizen runToEnd(Navigator navigator, Citizen start, int targetX, int targetY) {
        Citizen current = start;
        for (int i = 0; i < 200 && !navigator.done(); i++) {
            current = navigator.advance(current, 0.1f, null);
            assertFalse(isInTile(current.x(), current.y(), targetX, targetY));
        }
        return current;
    }

    private static Citizen citizen(float x, float y, float angle) {
        return new Citizen(UUID.fromString("00000000-0000-0000-0000-000000000005"), "Alice",
                false, List.of(), "", x, y, 0, angle);
    }

    private static boolean isInTile(float x, float y, int tileX, int tileY) {
        return (int) Math.floor(x) == tileX && (int) Math.floor(y) == tileY;
    }

    private static float distance(float ax, float ay, float bx, float by) {
        float dx = bx - ax;
        float dy = by - ay;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static float wrap(float angle) {
        return (float) Math.atan2(Math.sin(angle), Math.cos(angle));
    }

    private static long tileKey(int x, int y) {
        return ((long) x << 32) | (y & 0xFFFFFFFFL);
    }

    private static final class FakeGrid implements WorldGrid.StepCheck {
        private final Set<Long> blockedCells = new HashSet<>();
        private final Set<Long> allowedCells = new HashSet<>();
        private final Set<EdgeKey> blockedEdges = new HashSet<>();
        private final Map<EdgeKey, Passage> passages = new HashMap<>();
        private final Map<EdgeKey, Climb> climbs = new HashMap<>();
        private int targetX;
        private int targetY;
        private boolean solidTarget;
        private boolean targetApproachable;

        void solidTarget(int x, int y) {
            this.targetX = x;
            this.targetY = y;
            this.solidTarget = true;
        }

        void setTargetApproachable(boolean value) {
            this.targetApproachable = value;
        }

        void blockCell(int x, int y) {
            blockedCells.add(tileKey(x, y));
        }

        void allowCell(int x, int y) {
            allowedCells.add(tileKey(x, y));
        }

        void blockEdge(int x, int y, int nx, int ny) {
            blockedEdges.add(new EdgeKey(x, y, nx, ny));
            blockedEdges.add(new EdgeKey(nx, ny, x, y));
        }

        void passage(int x, int y, int nx, int ny, Passage passage) {
            passages.put(new EdgeKey(x, y, nx, ny), passage);
            passages.put(new EdgeKey(nx, ny, x, y), passage);
        }

        void climb(int x, int y, int nx, int ny, Climb climb) {
            climbs.put(new EdgeKey(x, y, nx, ny), climb);
            climbs.put(new EdgeKey(nx, ny, x, y), climb);
        }

        @Override
        public boolean canStep(int x, int y, int nx, int ny, int z) {
            if (Math.abs(nx - x) + Math.abs(ny - y) != 1) {
                return false;
            }
            if (blockedCells.contains(tileKey(x, y)) || blockedCells.contains(tileKey(nx, ny))) {
                return false;
            }
            if (!allowedCells.isEmpty()
                    && (!allowedCells.contains(tileKey(x, y))
                    || !allowedCells.contains(tileKey(nx, ny)))) {
                return false;
            }
            if (blockedEdges.contains(new EdgeKey(x, y, nx, ny))) {
                return false;
            }
            return !solidTarget || !((x == targetX && y == targetY)
                    || (nx == targetX && ny == targetY));
        }

        @Override
        public boolean canApproach(int x, int y, int nx, int ny, int z) {
            if (nx == targetX && ny == targetY) {
                return targetApproachable && Math.abs(nx - x) + Math.abs(ny - y) == 1;
            }
            return canWalk(x, y, nx, ny, z);
        }

        @Override
        public Passage passage(int x, int y, int nx, int ny, int z) {
            return passages.get(new EdgeKey(x, y, nx, ny));
        }

        @Override
        public Climb climb(int x, int y, int nx, int ny, int z) {
            return climbs.get(new EdgeKey(x, y, nx, ny));
        }
    }

    private static final class FakePassage implements Passage {
        private int openCalls;
        private int closeCalls;
        private int clearCalls;

        @Override
        public boolean window() {
            return false;
        }

        @Override
        public boolean open(IsoPlayer actor) {
            openCalls++;
            return true;
        }

        @Override
        public boolean clear() {
            clearCalls++;
            return true;
        }

        @Override
        public void close(IsoPlayer actor) {
            closeCalls++;
        }
    }

    private record EdgeKey(int x, int y, int nx, int ny) {
    }
}
