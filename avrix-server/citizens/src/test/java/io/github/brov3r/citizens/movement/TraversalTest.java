package io.github.brov3r.citizens.movement;

import io.github.brov3r.citizens.npc.Citizen;
import org.junit.jupiter.api.Test;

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

class TraversalTest {

    private static final float TOLERANCE = 1e-4f;
    private static final float STEP_BUDGET = Navigator.SPEED * 0.1f;

    @Test
    void walksShorterDiagonalRoute() {
        TestGrid grid = new TestGrid();
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 2, grid);
        Citizen current = start;
        float travelled = 0f;
        boolean diagonalMoved = false;

        for (int i = 0; i < 300 && !navigator.done(); i++) {
            Citizen next = navigator.advance(current, 0.1f);
            float dx = next.x() - current.x();
            float dy = next.y() - current.y();
            float step = distance(dx, dy);
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            if (Math.abs(dx) > TOLERANCE && Math.abs(dy) > TOLERANCE) {
                diagonalMoved = true;
            }
            travelled += step;
            current = next;
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertTrue(diagonalMoved);
        assertTrue(travelled > 2.0f && travelled < 2.5f);
        assertEquals(1, Math.abs(tileOf(current.x()) - 2) + Math.abs(tileOf(current.y()) - 2));
    }

    @Test
    void doesNotSmoothBlockedDiagonalWhenCardinalEdgesAreFree() {
        TestGrid grid = new TestGrid();
        grid.blockDiagonal(0, 0, 1, 1);
        grid.block(3, 1);
        grid.block(2, 0);
        grid.block(2, 2);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 1, grid);
        Citizen current = start;
        float travelled = 0f;

        for (int i = 0; i < 300 && !navigator.done(); i++) {
            Citizen next = navigator.advance(current, 0.1f);
            float step = distance(next.x() - current.x(), next.y() - current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            assertFalse(isInTile(next.x(), next.y(), 2, 1));
            travelled += step;
            current = next;
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(1.5f, current.y(), TOLERANCE);
        assertTrue(travelled >= 1.9f);
    }

    @Test
    void doesNotClipAroundClosedCorner() {
        TestGrid grid = new TestGrid();
        grid.block(1, 0);
        grid.block(3, 1);
        grid.block(2, 0);
        grid.block(2, 2);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 1, grid);
        Citizen current = start;
        float travelled = 0f;

        for (int i = 0; i < 300 && !navigator.done(); i++) {
            Citizen next = navigator.advance(current, 0.1f);
            float step = distance(next.x() - current.x(), next.y() - current.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            assertFalse(isInTile(next.x(), next.y(), 1, 0));
            assertFalse(isInTile(next.x(), next.y(), 3, 1));
            assertFalse(isInTile(next.x(), next.y(), 2, 0));
            assertFalse(isInTile(next.x(), next.y(), 2, 2));
            assertFalse(isInTile(next.x(), next.y(), 2, 1));
            travelled += step;
            current = next;
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(1.5f, current.y(), TOLERANCE);
        assertTrue(travelled >= 1.9f);
    }

    @Test
    void blockedLandingStopsAndReplansWithoutTeleport() {
        TestGrid grid = forcedClimbGrid(false);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 0, grid);
        Citizen startTick = navigator.advance(start, 0.1f);
        assertEquals(0.5f, startTick.x(), TOLERANCE);
        assertEquals(0.5f, startTick.y(), TOLERANCE);
        assertEquals(new Climb(0, 0, 1, 0, 0, false), navigator.climbing());
        assertEquals(0f, navigator.remaining());

        Citizen moving = navigator.advance(startTick, 0.1f);
        assertNotNull(navigator.climbing());
        assertEquals(0f, navigator.remaining());
        assertTrue(moving.x() > 0.5f);

        grid.block(1, 0);
        float blockedX = moving.x();
        float blockedY = moving.y();
        Citizen stopped = navigator.advance(moving, 0.1f);

        assertEquals(blockedX, stopped.x());
        assertEquals(blockedY, stopped.y());
        assertNull(navigator.climbing());
        assertEquals(0f, navigator.remaining());
        assertFalse(navigator.done());
        assertFalse(navigator.blocked());

        Citizen current = stopped;
        for (int i = 0; i < 50 && !navigator.done(); i++) {
            current = navigator.advance(current, 0.1f);
        }

        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
        assertEquals(blockedX, current.x());
        assertEquals(blockedY, current.y());
        assertEquals(0f, navigator.remaining());
        assertNull(navigator.climbing());
    }

    @Test
    void climbsLowAndHighFencesWithBoundedInterpolation() {
        int lowTicks = assertClimbTraversal(false);
        int highTicks = assertClimbTraversal(true);
        assertTrue(lowTicks >= 13 && lowTicks <= 15);
        assertTrue(highTicks >= 28 && highTicks <= 30);
        assertTrue(highTicks >= lowTicks * 2);
    }

    @Test
    void prefersCheapWalkingDetourOverHighClimb() {
        TestGrid grid = new TestGrid();
        grid.fence(0, 0, 1, 0, true);
        grid.block(3, 0);
        grid.block(2, 1);
        grid.block(2, -1);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 0, grid);
        Citizen current = start;
        boolean detoured = false;

        for (int i = 0; i < 300 && !navigator.done(); i++) {
            Citizen next = navigator.advance(current, 0.1f);
            assertNull(navigator.climbing());
            if (Math.abs(next.y() - 0.5f) > 0.1f) {
                detoured = true;
            }
            current = next;
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertTrue(detoured);
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
    }

    @Test
    void doesNotClimbAcrossFenceToStopOnPlayerTile() {
        TestGrid grid = new TestGrid();
        grid.fence(0, 0, 1, 0, false);
        grid.block(-1, 0);
        grid.block(0, 1);
        grid.block(0, -1);
        grid.block(2, 0);
        grid.block(1, 1);
        grid.block(1, -1);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 1, 0, grid);

        Citizen result = navigator.advance(start, 0.1f);

        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
        assertNull(navigator.climbing());
        assertEquals(0f, navigator.remaining());
        assertEquals(0.5f, result.x(), TOLERANCE);
        assertEquals(0.5f, result.y(), TOLERANCE);
    }

    @Test
    void keepsImmediateRemainingWhilePredictionExtendsCollinearNodes() {
        TestGrid grid = new TestGrid();
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 4, 0, grid);

        Citizen first = navigator.advance(start, 0.1f);

        assertEquals(0.5f + STEP_BUDGET, first.x(), TOLERANCE);
        assertEquals(1.5f - first.x(), navigator.remaining(), TOLERANCE);
        assertEquals(3.5f - first.x(), navigator.predictionDistance(), TOLERANCE);
        assertEquals(0f, wrap(navigator.movementAngle()), TOLERANCE);
    }

    @Test
    void movesThroughObliqueFieldWithoutPausesOrBlockedTiles() {
        TestGrid grid = new TestGrid();
        grid.block(4, 2);
        Citizen start = citizen(0.5f, 0.5f, 0.5f);
        Navigator navigator = Navigator.come(start, 8, 4, grid);
        Citizen current = start;
        boolean started = false;
        boolean movedBothAxes = false;

        for (int i = 0; i < 500 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f);
            float step = distance(current.x() - before.x(), current.y() - before.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            assertFalse(isInTile(current.x(), current.y(), 4, 2));
            assertFalse(isInTile(current.x(), current.y(), 8, 4));
            assertFalse(isInTile((current.x() + before.x()) / 2f, (current.y() + before.y()) / 2f, 4, 2));
            assertTrue(Float.isFinite(navigator.movementAngle()));
            if (!started && step > TOLERANCE) {
                started = true;
            }
            if (Math.abs(current.x() - before.x()) > TOLERANCE
                    && Math.abs(current.y() - before.y()) > TOLERANCE) {
                movedBothAxes = true;
            }
            if (started && !navigator.done()) {
                boolean atGoalTile = Math.abs(tileOf(current.x()) - 8)
                        + Math.abs(tileOf(current.y()) - 4) == 1 && navigator.remaining() == 0f;
                if (!atGoalTile) {
                    assertTrue(step > TOLERANCE, "movement paused at tick " + i);
                }
            }
        }

        assertTrue(started);
        assertTrue(movedBothAxes);
        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(1, Math.abs(tileOf(current.x()) - 8) + Math.abs(tileOf(current.y()) - 4));
        assertEquals(0f, navigator.remaining());
    }

    @Test
    void autoGaitRunsFarThenWalksCloserPreservingOffsets() {
        TestGrid grid = new TestGrid();
        Citizen start = citizen(0.5f, 0.5f, 0f).withGait(Gait.AUTO);
        Navigator navigator = Navigator.come(start, 12, 0, grid);
        assertEquals(Gait.RUN, navigator.gait(start));
        Citizen current = start;
        boolean sawRun = false;
        boolean sawWalk = false;

        for (int i = 0; i < 300 && !navigator.done(); i++) {
            Gait beforeGait = navigator.gait(current);
            if (beforeGait == Gait.RUN) {
                sawRun = true;
            }
            if (beforeGait == Gait.WALK) {
                sawWalk = true;
            }
            Citizen before = current;
            current = navigator.advance(current, 0.1f);
            float step = distance(current.x() - before.x(), current.y() - before.y());
            assertTrue(step <= beforeGait.speed() * 0.1f + TOLERANCE);
            assertEquals(0.5f, current.y(), TOLERANCE);
            if (!navigator.done()) {
                assertEquals(beforeGait.speed() * 0.1f, step, TOLERANCE);
            }
            assertEquals(Gait.AUTO, current.gait());
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertTrue(sawRun);
        assertTrue(sawWalk);
        assertEquals(11.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(Gait.WALK, navigator.gait(current));
    }

    private static int assertClimbTraversal(boolean high) {
        TestGrid grid = forcedClimbGrid(high);
        Citizen start = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(start, 2, 0, grid);
        Climb expected = new Climb(0, 0, 1, 0, 0, high);
        Citizen current = navigator.advance(start, 0.1f);

        assertEquals(0.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
        assertEquals(expected, navigator.climbing());
        assertEquals(0f, navigator.remaining());
        assertFalse(navigator.done());
        assertFalse(navigator.blocked());

        int activeTicks = 0;
        boolean landedIdle = false;
        for (int i = 0; i < 100 && !navigator.done(); i++) {
            Citizen before = current;
            current = navigator.advance(current, 0.1f);
            if (navigator.climbing() != null) {
                activeTicks++;
                assertEquals(expected, navigator.climbing());
                assertEquals(0f, navigator.remaining());
                assertFalse(navigator.done());
                assertEquals(0.5f, current.y(), TOLERANCE);
                assertEquals(0f, wrap(current.angle()), TOLERANCE);
                assertTrue(current.x() >= before.x() - TOLERANCE);
                float step = distance(current.x() - before.x(), current.y() - before.y());
                assertTrue(step > 0f && step <= 0.1f + TOLERANCE);
            } else if (!landedIdle && !navigator.done()) {
                assertEquals(1.5f, current.x(), TOLERANCE);
                assertEquals(0.5f, current.y(), TOLERANCE);
                assertEquals(0f, navigator.remaining());
                assertFalse(navigator.done());
                landedIdle = true;
            }
        }

        assertTrue(landedIdle);
        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
        assertEquals(0f, navigator.remaining());
        assertNull(navigator.climbing());
        return activeTicks;
    }

    private static TestGrid forcedClimbGrid(boolean high) {
        TestGrid grid = new TestGrid();
        grid.fence(0, 0, 1, 0, high);
        grid.block(0, 1);
        grid.block(0, -1);
        grid.block(-1, 0);
        grid.block(1, 1);
        grid.block(1, -1);
        grid.block(3, 0);
        grid.block(2, 1);
        grid.block(2, -1);
        return grid;
    }

    private static Citizen citizen(float x, float y, float angle) {
        return new Citizen(UUID.fromString("00000000-0000-0000-0000-000000000002"), "Alice", false,
                List.of(), "", x, y, 0, angle);
    }

    private static boolean isInTile(float x, float y, int tileX, int tileY) {
        return tileOf(x) == tileX && tileOf(y) == tileY;
    }

    private static int tileOf(float coordinate) {
        return (int) Math.floor(coordinate);
    }

    private static float distance(float dx, float dy) {
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static float wrap(float angle) {
        return (float) Math.atan2(Math.sin(angle), Math.cos(angle));
    }

    private static long tileKey(int x, int y) {
        return ((long) x << 32) | (y & 0xFFFFFFFFL);
    }

    private static final class TestGrid implements WorldGrid.StepCheck {
        private final Set<Long> blocked = new HashSet<>();
        private final Map<EdgeKey, Boolean> fences = new HashMap<>();
        private final Set<EdgeKey> blockedDiagonals = new HashSet<>();

        void block(int x, int y) {
            blocked.add(tileKey(x, y));
        }

        void blockDiagonal(int x, int y, int nx, int ny) {
            blockedDiagonals.add(new EdgeKey(x, y, nx, ny));
            blockedDiagonals.add(new EdgeKey(nx, ny, x, y));
        }

        void fence(int x, int y, int nx, int ny, boolean high) {
            fences.put(new EdgeKey(x, y, nx, ny), high);
            fences.put(new EdgeKey(nx, ny, x, y), high);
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
                return !fences.containsKey(new EdgeKey(x, y, nx, ny));
            }
            if (Math.abs(dx) == 1 && Math.abs(dy) == 1) {
                if (blockedDiagonals.contains(new EdgeKey(x, y, nx, ny))) {
                    return false;
                }
                return canWalk(x, y, nx, y, z)
                        && canWalk(x, y, x, ny, z)
                        && canWalk(nx, y, nx, ny, z)
                        && canWalk(x, ny, nx, ny, z);
            }
            return false;
        }

        @Override
        public Climb climb(int x, int y, int nx, int ny, int z) {
            if (Math.abs(nx - x) + Math.abs(ny - y) != 1) {
                return null;
            }
            if (isBlocked(x, y) || isBlocked(nx, ny)) {
                return null;
            }
            Boolean high = fences.get(new EdgeKey(x, y, nx, ny));
            return high == null ? null : new Climb(x, y, nx, ny, z, high);
        }
    }

    private record EdgeKey(int x, int y, int nx, int ny) {
    }
}
