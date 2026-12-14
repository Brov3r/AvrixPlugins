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
import static org.junit.jupiter.api.Assertions.assertTrue;

class PassageRecoveryTest {

    private static final float TOLERANCE = 1e-4f;
    private static final float STEP_BUDGET = Navigator.SPEED * 0.1f;

    @Test
    void replansAroundFailedDirectedPassageEdge() {
        TestGrid grid = new TestGrid();
        FakePassage door = new FakePassage(false);
        door.setOpenAllowed(false);
        grid.passage(1, 0, 2, 0, door);
        grid.block(3, 1);
        grid.block(3, -1);
        grid.block(4, 0);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 3, 0, grid);
        Citizen current = start;

        for (int i = 0; i < 200 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f, null);
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            assertFalse(isInTile(current.x(), current.y(), 3, 0));
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(2.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
        assertEquals(1, door.openCalls);
        assertEquals(0, door.closeCalls);
        assertEquals("", navigator.blockedReason());
    }

    @Test
    void allowsWalkingAcrossExcludedPassageEdgeWhenItBecomesClear() {
        TestGrid grid = new TestGrid();
        isolatePassage(grid);
        FakePassage door = new FakePassage(false);
        door.setOpenAllowed(false);
        grid.passage(0, 0, 1, 0, door);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 0, grid);

        Citizen stopped = navigator.advance(start, 0.1f, null);
        assertEquals(0.5f, stopped.x(), TOLERANCE);
        assertEquals(0.5f, stopped.y(), TOLERANCE);
        assertFalse(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(1, door.openCalls);
        assertEquals(0, door.closeCalls);

        grid.removePassage(0, 0, 1, 0);
        Citizen current = stopped;
        for (int i = 0; i < 50 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f, null);
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(1, door.openCalls);
        assertEquals(0, door.closeCalls);
    }

    @Test
    void endsApproachAtClosedDoorFromFinalNeighborAndLeavesItOpen() {
        TestGrid grid = new TestGrid();
        FakePassage door = new FakePassage(false);
        grid.passage(1, 0, 2, 0, door);
        Citizen start = citizen(0.5f, 0.5f, (float) Math.PI);
        Navigator navigator = Navigator.come(start, 2, 0, grid);

        Citizen current = navigator.advance(start, 0.1f, null);
        assertFalse(navigator.done());
        assertEquals(0, door.openCalls);
        assertEquals(0, door.closeCalls);
        assertEquals(0, door.clearCalls);
        boolean opened = false;

        for (int i = 0; i < 100 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f, null);
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            assertFalse(isInTile(current.x(), current.y(), 2, 0));
            if (!opened && door.openCalls > 0) {
                opened = true;
                assertEquals(1.5f, current.x(), TOLERANCE);
                assertEquals(0.5f, current.y(), TOLERANCE);
                assertEquals(0f, wrap(current.angle()), TOLERANCE);
                assertTrue(navigator.done());
                assertFalse(navigator.blocked());
            }
        }

        assertTrue(opened);
        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
        assertEquals(1, door.openCalls);
        assertEquals(0, door.closeCalls);
        assertTrue(door.clearCalls >= 1);
        assertTrue(door.isOpen());
        assertEquals("", navigator.blockedReason());
        navigator.advance(current, 0.1f, null);
        assertEquals(0, door.closeCalls);
        assertTrue(door.isOpen());
    }

    @Test
    void revalidatesFinalDoorBeforeOpening() {
        TestGrid grid = new TestGrid();
        FakePassage door = new FakePassage(false);
        grid.passage(1, 0, 2, 0, door);
        grid.block(2, 1);
        grid.block(2, -1);
        grid.block(3, 0);
        Citizen start = citizen(1.5f, 0.5f, (float) Math.PI);
        Navigator navigator = Navigator.come(start, 2, 0, grid);

        Citizen current = navigator.advance(start, 0.1f, null);
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertFalse(navigator.done());
        assertEquals(0, door.openCalls);
        assertEquals(0, door.clearCalls);
        assertEquals(0, door.closeCalls);

        FakePassage window = new FakePassage(true);
        grid.passage(1, 0, 2, 0, window);
        for (int i = 0; i < 100 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f, null);
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            assertFalse(isInTile(current.x(), current.y(), 2, 0));
        }

        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0, door.openCalls);
        assertEquals(0, door.closeCalls);
        assertEquals(0, window.openCalls);
        assertEquals(0, window.clearCalls);
        assertEquals(0, window.closeCalls);
    }

    @Test
    void rejectsWindowAndWallAsFinalDoorApproach() {
        TestGrid windowGrid = new TestGrid();
        FakePassage window = new FakePassage(true);
        windowGrid.passage(1, 0, 2, 0, window);
        blockOtherTargetNeighbors(windowGrid);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator windowNavigator = Navigator.come(start, 2, 0, windowGrid);
        Citizen windowEnd = runToEnd(windowNavigator, start, 2, 0);

        assertTrue(windowNavigator.done());
        assertTrue(windowNavigator.blocked());
        assertEquals(0.5f, windowEnd.x(), TOLERANCE);
        assertEquals(0.5f, windowEnd.y(), TOLERANCE);
        assertEquals(0, window.openCalls);
        assertEquals(0, window.clearCalls);
        assertEquals(0, window.closeCalls);

        TestGrid wallGrid = new TestGrid();
        wallGrid.blockEdge(1, 0, 2, 0);
        blockOtherTargetNeighbors(wallGrid);
        Navigator wallNavigator = Navigator.come(start, 2, 0, wallGrid);
        Citizen wallEnd = runToEnd(wallNavigator, start, 2, 0);

        assertTrue(wallNavigator.done());
        assertTrue(wallNavigator.blocked());
        assertEquals(0.5f, wallEnd.x(), TOLERANCE);
        assertEquals(0.5f, wallEnd.y(), TOLERANCE);
    }

    @Test
    void blockedReasonReportsTargetAndFailureCause() {
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator exhausted = Navigator.come(start, 3, 0, (x, y, nx, ny, z) -> false);
        exhausted.advance(start, 0.1f, null);

        assertTrue(exhausted.blocked());
        assertTrue(exhausted.blockedReason().contains("target=(3, 0)"));
        assertTrue(exhausted.blockedReason().contains("search exhausted"));

        Set<Long> blocked = new HashSet<>();
        blocked.add(tileKey(9, 10));
        blocked.add(tileKey(11, 10));
        blocked.add(tileKey(10, 9));
        blocked.add(tileKey(10, 11));
        WorldGrid.StepCheck bounded = (x, y, nx, ny, z) -> {
            if (nx < 0 || ny < 0 || nx >= 48 || ny >= 48) {
                return false;
            }
            return !blocked.contains(tileKey(x, y)) && !blocked.contains(tileKey(nx, ny));
        };
        Navigator limited = Navigator.come(start, 10, 10, bounded);
        for (int i = 0; i < 40 && !limited.done(); i++) {
            limited.advance(start, 0.1f, null);
        }

        assertTrue(limited.blocked());
        assertTrue(limited.blockedReason().contains("target=(10, 10)"));
        assertTrue(limited.blockedReason().contains("expansion limit"));

        TestGrid grid = new TestGrid();
        isolatePassage(grid);
        FakePassage door = new FakePassage(false);
        door.setOpenAllowed(false);
        grid.passage(0, 0, 1, 0, door);
        Navigator replanned = Navigator.come(start, 2, 0, grid);
        Citizen current = start;
        for (int i = 0; i < 60 && !replanned.done(); i++) {
            current = replanned.advance(current, 0.1f, null);
        }

        assertTrue(replanned.blocked());
        assertTrue(replanned.blockedReason().contains("target=(2, 0)"));
        assertTrue(replanned.blockedReason().contains("replan"));
    }

    private static Citizen runToEnd(Navigator navigator, Citizen start, int targetX, int targetY) {
        Citizen current = start;
        for (int i = 0; i < 100 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f, null);
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            assertFalse(isInTile(current.x(), current.y(), targetX, targetY));
        }
        return current;
    }

    private static void blockOtherTargetNeighbors(TestGrid grid) {
        grid.block(2, 1);
        grid.block(2, -1);
        grid.block(3, 0);
    }

    private static void isolatePassage(TestGrid grid) {
        grid.block(-1, 0);
        grid.block(0, 1);
        grid.block(0, -1);
        grid.block(1, 1);
        grid.block(1, -1);
    }

    private static Citizen citizen(float x, float y, float angle) {
        return new Citizen(UUID.fromString("00000000-0000-0000-0000-000000000004"), "Alice", false,
                List.of(), "", x, y, 0, angle);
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

    private static final class FakePassage implements Passage {
        private final boolean window;
        private boolean clear = true;
        private boolean openAllowed = true;
        private boolean opened;
        private boolean npcOpened;
        private int openCalls;
        private int closeCalls;
        private int clearCalls;

        FakePassage(boolean window) {
            this.window = window;
        }

        void setClear(boolean clear) {
            this.clear = clear;
        }

        void setOpenAllowed(boolean openAllowed) {
            this.openAllowed = openAllowed;
        }

        boolean isOpen() {
            return opened;
        }

        @Override
        public boolean window() {
            return window;
        }

        @Override
        public boolean open(IsoPlayer actor) {
            openCalls++;
            if (!openAllowed) {
                return false;
            }
            if (!opened) {
                opened = true;
                npcOpened = true;
            }
            return true;
        }

        @Override
        public boolean clear() {
            clearCalls++;
            return clear && opened;
        }

        @Override
        public void close(IsoPlayer actor) {
            closeCalls++;
            if (npcOpened) {
                opened = false;
                npcOpened = false;
            }
        }

        @Override
        public boolean sameOpening(Passage other) {
            return other == this;
        }
    }

    private static final class TestGrid implements WorldGrid.StepCheck {
        private final Set<Long> blocked = new HashSet<>();
        private final Set<EdgeKey> blockedEdges = new HashSet<>();
        private final Map<EdgeKey, Passage> passages = new HashMap<>();

        void block(int x, int y) {
            blocked.add(tileKey(x, y));
        }

        void blockEdge(int x, int y, int nx, int ny) {
            blockedEdges.add(new EdgeKey(x, y, nx, ny));
            blockedEdges.add(new EdgeKey(nx, ny, x, y));
        }

        void passage(int x, int y, int nx, int ny, Passage passage) {
            passages.put(new EdgeKey(x, y, nx, ny), passage);
            passages.put(new EdgeKey(nx, ny, x, y), passage);
        }

        void removePassage(int x, int y, int nx, int ny) {
            passages.remove(new EdgeKey(x, y, nx, ny));
            passages.remove(new EdgeKey(nx, ny, x, y));
        }

        boolean isBlocked(int x, int y) {
            return blocked.contains(tileKey(x, y));
        }

        @Override
        public boolean canStep(int x, int y, int nx, int ny, int z) {
            if (Math.abs(nx - x) + Math.abs(ny - y) != 1) {
                return false;
            }
            return canWalk(x, y, nx, ny, z);
        }

        @Override
        public boolean canWalk(int x, int y, int nx, int ny, int z) {
            if (isBlocked(x, y) || isBlocked(nx, ny)) {
                return false;
            }
            int dx = nx - x;
            int dy = ny - y;
            if (Math.abs(dx) + Math.abs(dy) == 1) {
                EdgeKey edge = new EdgeKey(x, y, nx, ny);
                return !blockedEdges.contains(edge) && !passages.containsKey(edge);
            }
            if (Math.abs(dx) == 1 && Math.abs(dy) == 1) {
                return canWalk(x, y, nx, y, z)
                        && canWalk(x, y, x, ny, z)
                        && canWalk(nx, y, nx, ny, z)
                        && canWalk(x, ny, nx, ny, z);
            }
            return false;
        }

        @Override
        public Passage passage(int x, int y, int nx, int ny, int z) {
            return passages.get(new EdgeKey(x, y, nx, ny));
        }
    }

    private record EdgeKey(int x, int y, int nx, int ny) {
    }
}
