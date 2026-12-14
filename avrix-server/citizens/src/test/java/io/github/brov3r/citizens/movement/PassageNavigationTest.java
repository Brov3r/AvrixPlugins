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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PassageNavigationTest {

    private static final float TOLERANCE = 1e-4f;
    private static final float STEP_BUDGET = Navigator.SPEED * 0.1f;

    @Test
    void plansDoorAndWindowWithoutSideEffects() {
        TestGrid doorGrid = new TestGrid();
        isolatePassage(doorGrid);
        FakePassage door = new FakePassage(false);
        doorGrid.passage(0, 0, 1, 0, door);
        Route doorRoute = new Route(0, 0, 0, 2, 0, doorGrid);
        assertEquals(Route.Status.FOUND, runRoute(doorRoute));
        assertEquals(List.of(new Route.Cell(0, 0), new Route.Cell(1, 0)), doorRoute.path());
        assertEquals(1, doorRoute.edges().size());
        Route.Edge doorEdge = doorRoute.edges().get(0);
        assertSame(door, doorEdge.passage());
        assertNull(doorEdge.climb());
        assertEquals(0, door.openCalls);
        assertEquals(0, door.closeCalls);
        assertEquals(0, door.clearCalls);

        TestGrid windowGrid = new TestGrid();
        isolatePassage(windowGrid);
        FakePassage window = new FakePassage(true);
        windowGrid.passage(0, 0, 1, 0, window);
        Route windowRoute = new Route(0, 0, 0, 2, 0, windowGrid);
        assertEquals(Route.Status.FOUND, runRoute(windowRoute));
        assertEquals(1, windowRoute.edges().size());
        Route.Edge windowEdge = windowRoute.edges().get(0);
        assertSame(window, windowEdge.passage());
        assertEquals(new Climb(0, 0, 1, 0, 0, false, true), windowEdge.climb());
        assertEquals(0, window.openCalls);
        assertEquals(0, window.closeCalls);
        assertEquals(0, window.clearCalls);
    }

    @Test
    void facesDepartureBeforeOpeningDoorAndCrossesWithoutClimbAnimation() {
        TestGrid grid = new TestGrid();
        isolatePassage(grid);
        FakePassage door = new FakePassage(false);
        grid.passage(0, 0, 1, 0, door);
        Citizen start = citizen(0.5f, 0.5f, (float) Math.PI);
        Navigator navigator = Navigator.come(start, 2, 0, grid);
        Citizen current = navigator.advance(start, 0.1f, null);

        assertEquals(0.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0, door.openCalls);
        assertNull(navigator.climbing());

        boolean opened = false;
        for (int i = 0; i < 100 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f, null);
            assertNull(navigator.climbing());
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            if (!opened && door.openCalls > 0) {
                opened = true;
                assertEquals(0.5f, before.x(), TOLERANCE);
                assertEquals(0.5f, before.y(), TOLERANCE);
                assertEquals(0f, wrap(before.angle()), TOLERANCE);
            }
            if (door.openCalls > 0 && door.closeCalls == 0) {
                assertTrue(navigator.remaining() > 0f);
                assertEquals(navigator.remaining(), navigator.predictionDistance(), TOLERANCE);
                assertTrue(navigator.predictionDistance() > 0f);
            }
        }

        assertTrue(opened);
        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
        assertEquals(1, door.openCalls);
        assertEquals(1, door.closeCalls);
        assertNull(navigator.climbing());
    }

    @Test
    void climbsThroughWindowPassageInAboutTwoSeconds() {
        TestGrid grid = new TestGrid();
        isolatePassage(grid);
        FakePassage window = new FakePassage(true);
        grid.passage(0, 0, 1, 0, window);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 0, grid);
        Climb expected = new Climb(0, 0, 1, 0, 0, false, true);

        Citizen current = navigator.advance(start, 0.1f, null);
        assertEquals(0.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(expected, navigator.climbing());
        assertEquals(1, window.openCalls);
        assertEquals(0, window.closeCalls);

        int climbingTicks = 1;
        for (int i = 0; i < 100 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f, null);
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= 0.1f + TOLERANCE);
            if (navigator.climbing() != null) {
                climbingTicks++;
                assertEquals(expected, navigator.climbing());
            }
        }

        assertTrue(climbingTicks >= 19 && climbingTicks <= 21);
        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
        assertEquals(1, window.openCalls);
        assertEquals(1, window.closeCalls);
        assertNull(navigator.climbing());
    }

    @Test
    void interruptedDoorClosesAndReplansWithoutTeleport() {
        TestGrid grid = new TestGrid();
        isolatePassage(grid);
        FakePassage door = new FakePassage(false);
        grid.passage(0, 0, 1, 0, door);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 0, grid);
        Citizen current = start;

        for (int i = 0; i < 20 && door.openCalls == 0; i++) {
            current = navigator.advance(current, 0.1f, null);
        }
        assertEquals(1, door.openCalls);
        assertTrue(current.x() > 0.5f && current.x() < 1.5f);
        assertFalse(navigator.done());

        door.setClear(false);
        Citizen stopped = navigator.advance(current, 0.1f, null);
        assertEquals(current.x(), stopped.x(), TOLERANCE);
        assertEquals(current.y(), stopped.y(), TOLERANCE);
        assertEquals(1, door.closeCalls);
        assertEquals(1, door.openCalls);
        assertEquals(0f, navigator.remaining());

        Citizen after = stopped;
        for (int i = 0; i < 100 && !navigator.done(); i++) {
            Citizen before = after;
            after = navigator.advance(after, 0.1f, null);
            float step = distance(before.x(), before.y(), after.x(), after.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
        }
        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
        assertEquals(door.openCalls, door.closeCalls);
        assertTrue(door.closeCalls >= 1);
    }

    @Test
    void interruptedWindowClosesAndReplansWithoutTeleport() {
        TestGrid grid = new TestGrid();
        isolatePassage(grid);
        FakePassage window = new FakePassage(true);
        grid.passage(0, 0, 1, 0, window);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 0, grid);
        Citizen current = navigator.advance(start, 0.1f, null);
        current = navigator.advance(current, 0.1f, null);
        current = navigator.advance(current, 0.1f, null);
        assertNotNull(navigator.climbing());
        assertTrue(current.x() > 0.5f && current.x() < 1.5f);

        window.setClear(false);
        Citizen stopped = navigator.advance(current, 0.1f, null);
        assertEquals(current.x(), stopped.x(), TOLERANCE);
        assertEquals(current.y(), stopped.y(), TOLERANCE);
        assertNull(navigator.climbing());
        assertEquals(1, window.closeCalls);
        assertEquals(1, window.openCalls);
        assertEquals(0f, navigator.remaining());

        Citizen after = stopped;
        for (int i = 0; i < 100 && !navigator.done(); i++) {
            Citizen before = after;
            after = navigator.advance(after, 0.1f, null);
            float step = distance(before.x(), before.y(), after.x(), after.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
        }
        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
        assertEquals(window.openCalls, window.closeCalls);
        assertTrue(window.closeCalls >= 1);
    }

    @Test
    void removedPassageReplansAsWalkingWithoutOpening() {
        TestGrid grid = new TestGrid();
        isolatePassage(grid);
        FakePassage door = new FakePassage(false);
        grid.passage(0, 0, 1, 0, door);
        Citizen start = citizen(0.1f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 0, grid);
        Citizen current = navigator.advance(start, 0.1f, null);
        assertEquals(0, door.openCalls);
        assertTrue(current.x() < 0.5f);

        grid.removePassage(0, 0, 1, 0);
        for (int i = 0; i < 40 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f, null);
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0, door.openCalls);
        assertEquals(0, door.closeCalls);
    }

    @Test
    void unclearPassageAfterOpeningClosesAndReplans() {
        TestGrid grid = new TestGrid();
        isolatePassage(grid);
        FakePassage door = new FakePassage(false);
        door.setClear(false);
        grid.passage(0, 0, 1, 0, door);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 0, grid);
        Citizen current = start;
        for (int i = 0; i < 20 && !navigator.done(); i++) {
            current = navigator.advance(current, 0.1f, null);
        }

        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
        assertEquals(0.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertTrue(door.openCalls > 0);
        assertEquals(door.openCalls, door.closeCalls);
        assertEquals(0f, navigator.remaining());
    }

    @Test
    void failedOpenClosesNothingAndReplans() {
        TestGrid grid = new TestGrid();
        isolatePassage(grid);
        FakePassage door = new FakePassage(false);
        door.setOpenAllowed(false);
        grid.passage(0, 0, 1, 0, door);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 0, grid);
        Citizen current = start;
        for (int i = 0; i < 20 && !navigator.done(); i++) {
            current = navigator.advance(current, 0.1f, null);
        }

        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
        assertEquals(0.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertTrue(door.openCalls > 0);
        assertEquals(0, door.closeCalls);
    }

    @Test
    void cancelPassageClosesOpenedDoorAndAbortsCrossing() {
        TestGrid grid = new TestGrid();
        isolatePassage(grid);
        FakePassage door = new FakePassage(false);
        grid.passage(0, 0, 1, 0, door);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 0, grid);
        Citizen current = navigator.advance(start, 0.1f, null);
        assertTrue(current.x() > 0.5f && current.x() < 1.5f);
        assertEquals(1, door.openCalls);

        navigator.cancelPassage();
        assertEquals(1, door.closeCalls);
        navigator.cancelPassage();
        assertEquals(1, door.closeCalls);

        Citizen stopped = navigator.advance(current, 0.1f, null);
        assertEquals(current.x(), stopped.x(), TOLERANCE);
        assertEquals(current.y(), stopped.y(), TOLERANCE);
        assertEquals(1, door.openCalls);
        assertEquals(1, door.closeCalls);
        assertFalse(navigator.done());
    }

    @Test
    void avoidsBushAndDoesNotSmoothThroughPenalizedCell() {
        TestGrid grid = new TestGrid();
        grid.bush(1, 0, 15);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 3, 0, grid);
        Citizen current = start;
        boolean detoured = false;

        for (int i = 0; i < 200 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f, null);
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            assertFalse(isInTile(current.x(), current.y(), 1, 0));
            if (Math.abs(current.y() - 0.5f) > 0.1f) {
                detoured = true;
            }
        }

        assertTrue(detoured);
        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(2.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
    }

    @Test
    void crossesBushWhenNoAlternativePathExists() {
        TestGrid grid = new TestGrid();
        grid.bush(1, 0, 15);
        grid.block(-1, 0);
        grid.block(0, 1);
        grid.block(0, -1);
        grid.block(1, 1);
        grid.block(1, -1);
        grid.block(2, 1);
        grid.block(2, -1);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 3, 0, grid);
        Citizen current = start;
        boolean visitedBush = false;

        for (int i = 0; i < 200 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f, null);
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            if (isInTile(current.x(), current.y(), 1, 0)) {
                visitedBush = true;
            }
        }

        assertTrue(visitedBush);
        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(2.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
    }

    private static void isolatePassage(TestGrid grid) {
        grid.block(-1, 0);
        grid.block(0, 1);
        grid.block(0, -1);
        grid.block(1, 1);
        grid.block(1, -1);
    }

    private static Route.Status runRoute(Route route) {
        Route.Status status = Route.Status.PLANNING;
        for (int i = 0; i < 100 && status == Route.Status.PLANNING; i++) {
            status = route.step();
        }
        return status;
    }

    private static Citizen citizen(float x, float y, float angle) {
        return new Citizen(UUID.fromString("00000000-0000-0000-0000-000000000003"), "Alice", false,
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
        private final Map<Long, Integer> penalties = new HashMap<>();
        private final Map<EdgeKey, Passage> passages = new HashMap<>();

        void block(int x, int y) {
            blocked.add(tileKey(x, y));
        }

        void bush(int x, int y, int penalty) {
            penalties.put(tileKey(x, y), penalty);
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
                return !passages.containsKey(new EdgeKey(x, y, nx, ny));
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
        public int penalty(int x, int y, int z) {
            return penalties.getOrDefault(tileKey(x, y), 0);
        }

        @Override
        public Passage passage(int x, int y, int nx, int ny, int z) {
            return passages.get(new EdgeKey(x, y, nx, ny));
        }
    }

    private record EdgeKey(int x, int y, int nx, int ny) {
    }
}
