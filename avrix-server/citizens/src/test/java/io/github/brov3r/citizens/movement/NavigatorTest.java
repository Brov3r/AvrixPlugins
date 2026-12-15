package io.github.brov3r.citizens.movement;

import io.github.brov3r.citizens.npc.Citizen;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NavigatorTest {

    private static final float TOLERANCE = 1e-4f;
    private static final float STEP_BUDGET = Navigator.SPEED * 0.1f;

    @Test
    void routesAroundWallToCardinalNeighbor() {
        Set<Long> blocked = new HashSet<>();
        blocked.add(tileKey(1, 0));
        blocked.add(tileKey(3, 1));
        blocked.add(tileKey(3, -1));
        blocked.add(tileKey(4, 0));
        WorldGrid.StepCheck check = openExcept(blocked);
        Citizen citizen = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(citizen, 3, 0, check);
        Citizen current = citizen;
        float travelled = 0f;

        for (int i = 0; i < 500 && !navigator.done(); i++) {
            Citizen next = navigator.advance(current, 0.1f);
            float step = distance(current.x(), current.y(), next.x(), next.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            travelled += step;
            assertFalse(isInTile(next.x(), next.y(), 1, 0));
            assertFalse(isInTile(next.x(), next.y(), 3, 0));
            current = next;
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(2.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
        assertTrue(travelled >= 3.9f);
        assertEquals(0f, navigator.remaining());
    }

    @Test
    void marksBlockedWhenNoRouteExists() {
        Citizen citizen = citizen(0.5f, 0.5f, 0.25f);
        Navigator navigator = Navigator.come(citizen, 3, 0, (x, y, nx, ny, z) -> false);

        Citizen result = navigator.advance(citizen, 0.1f);

        assertSame(citizen, result);
        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
        assertEquals(0f, navigator.remaining());
        assertEquals(0.25f, result.angle());
    }

    @Test
    void stopsAndReplansWhenTraversedEdgeBecomesBlocked() {
        Set<Long> blocked = new HashSet<>();
        blocked.add(tileKey(3, 1));
        blocked.add(tileKey(3, -1));
        blocked.add(tileKey(4, 0));
        WorldGrid.StepCheck check = openExcept(blocked);
        Citizen citizen = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(citizen, 3, 0, check);
        Citizen moving = navigator.advance(citizen, 0.1f);
        assertEquals(0.5f + STEP_BUDGET, moving.x(), TOLERANCE);
        assertEquals(1.0f - STEP_BUDGET, navigator.remaining(), TOLERANCE);

        blocked.add(tileKey(1, 0));
        Citizen stopped = navigator.advance(moving, 0.1f);

        assertEquals(moving.x(), stopped.x());
        assertEquals(moving.y(), stopped.y());
        assertEquals(0f, navigator.remaining());
        assertFalse(navigator.done());
        assertFalse(navigator.blocked());

        Citizen current = stopped;
        for (int i = 0; i < 500 && !navigator.done(); i++) {
            Citizen next = navigator.advance(current, 0.1f);
            float step = distance(current.x(), current.y(), next.x(), next.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            assertFalse(isInTile(next.x(), next.y(), 1, 0));
            assertFalse(isInTile(next.x(), next.y(), 3, 0));
            current = next;
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(2.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
        assertEquals(0f, navigator.remaining());
    }

    @Test
    void movesAtExactSpeedAndStaysIdleAfterCompletion() {
        Citizen citizen = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(citizen, 2, 0, (x, y, nx, ny, z) -> true);

        Citizen first = navigator.advance(citizen, 0.1f);
        assertEquals(0.5f + STEP_BUDGET, first.x(), TOLERANCE);
        assertEquals(0.5f, first.y(), TOLERANCE);
        assertEquals(1.0f - STEP_BUDGET, navigator.remaining(), TOLERANCE);

        Citizen capped = navigator.advance(first, 5.0f);
        assertEquals(first.x() + STEP_BUDGET, capped.x(), TOLERANCE);
        assertEquals(1.0f - 2f * STEP_BUDGET, navigator.remaining(), TOLERANCE);

        Citizen current = capped;
        for (int i = 0; i < 200 && !navigator.done(); i++) {
            Citizen next = navigator.advance(current, 0.1f);
            float step = distance(current.x(), current.y(), next.x(), next.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            current = next;
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(1.5f, current.x());
        assertEquals(0.5f, current.y());
        assertEquals(0f, current.angle());
        assertEquals(0f, navigator.remaining());

        Citizen idle = navigator.advance(current, 0.1f);
        assertSame(current, idle);
        assertEquals(0f, navigator.remaining());
    }

    @Test
    void faceTurnsAlongShortestArcWithoutTranslating() {
        Citizen citizen = citizen(2.5f, -3.5f, 3.0f);
        Navigator navigator = Navigator.face(-3.0f);

        Citizen first = navigator.advance(citizen, 0.05f);
        assertEquals(4.0f * 0.05f, wrap(first.angle() - citizen.angle()), TOLERANCE);
        assertEquals(citizen.x(), first.x());
        assertEquals(citizen.y(), first.y());
        assertEquals(0f, navigator.remaining());
        assertFalse(navigator.done());

        Citizen last = navigator.advance(first, 0.05f);
        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(0f, wrap(last.angle() - (-3.0f)), TOLERANCE);
        assertEquals(first.x(), last.x());
        assertEquals(first.y(), last.y());
        assertEquals(0f, navigator.remaining());
    }

    @Test
    void centersOnAdjacentTileAndFacesTarget() {
        Citizen citizen = citizen(0.8f, 0.5f, 0f);
        Navigator navigator = Navigator.come(citizen, 1, 0, (x, y, nx, ny, z) -> true);
        Citizen current = citizen;

        for (int i = 0; i < 100 && !navigator.done(); i++) {
            Citizen next = navigator.advance(current, 0.1f);
            float step = distance(current.x(), current.y(), next.x(), next.y());
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            assertFalse(isInTile(next.x(), next.y(), 1, 0));
            current = next;
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(0.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
        assertEquals(0f, navigator.remaining());
    }

    @Test
    void movesContinuouslyThroughIntermediateCenterWithoutZeroRemaining() {
        Citizen citizen = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(citizen, 4, 0, (x, y, nx, ny, z) -> true);
        Citizen current = citizen;
        boolean passedIntermediateCenter = false;

        for (int i = 0; i < 200 && !navigator.done(); i++) {
            Citizen next = navigator.advance(current, 0.1f);
            float step = next.x() - current.x();
            assertEquals(0f, next.y() - current.y(), TOLERANCE);
            assertTrue(step > 0f);
            assertTrue(step <= STEP_BUDGET + TOLERANCE);
            if (!navigator.done()) {
                assertEquals(STEP_BUDGET, step, TOLERANCE);
                assertTrue(navigator.remaining() > 0f);
            }
            if (current.x() <= 1.5f && next.x() > 1.5f) {
                passedIntermediateCenter = true;
                assertFalse(navigator.done());
                assertTrue(navigator.remaining() > 0f);
            }
            current = next;
        }

        assertTrue(passedIntermediateCenter);
        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(3.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle()), TOLERANCE);
        assertEquals(0f, navigator.remaining());
    }

    @Test
    void turnsInPlaceAtExactCornerWithZeroBudgetBeforeMoving() {
        Set<Long> blocked = new HashSet<>();
        blocked.add(tileKey(1, -3));
        blocked.add(tileKey(-1, -3));
        blocked.add(tileKey(0, -4));
        WorldGrid.StepCheck check = openExcept(blocked);
        Citizen start = citizen(0.625f, 0.5f, (float) Math.PI);
        Navigator navigator = Navigator.come(start, 0, -3, check);
        float arriveDt = 0.125f / Navigator.SPEED;
        Citizen corner = navigator.advance(start, arriveDt);

        assertEquals(0.5f, corner.x(), TOLERANCE);
        assertEquals(0.5f, corner.y(), TOLERANCE);
        assertEquals(0f, wrap(corner.angle() - (float) Math.PI), TOLERANCE);
        assertEquals(0f, navigator.remaining());
        assertFalse(navigator.done());
        assertFalse(navigator.blocked());

        Citizen current = corner;
        boolean pivotedIdle = false;
        boolean movedAlongNorth = false;
        for (int i = 0; i < 100 && !navigator.done(); i++) {
            float beforeX = current.x();
            float beforeY = current.y();
            float beforeAngle = current.angle();
            Citizen next = navigator.advance(current, 0.05f);
            float headingChange = Math.abs(wrap(next.angle() - beforeAngle));
            assertTrue(headingChange <= 4.0f * 0.05f + TOLERANCE);
            float moved = distance(beforeX, beforeY, next.x(), next.y());
            if (moved > TOLERANCE) {
                assertTrue(next.y() < beforeY);
                assertEquals(0.5f, next.x(), TOLERANCE);
                assertEquals(0f, wrap(next.angle() + (float) Math.PI / 2f), TOLERANCE);
                if (navigator.done()) {
                    assertEquals(0f, navigator.remaining());
                } else {
                    assertTrue(navigator.remaining() > 0f);
                }
                movedAlongNorth = true;
            } else {
                assertEquals(beforeX, next.x());
                assertEquals(beforeY, next.y());
                assertEquals(0f, navigator.remaining());
                assertFalse(navigator.done());
                if (headingChange > TOLERANCE) {
                    pivotedIdle = true;
                }
            }
            assertTrue(next.x() <= 0.625f + TOLERANCE);
            assertTrue(next.y() <= 0.5f + TOLERANCE);
            assertTrue(next.y() >= -1.5f - TOLERANCE);
            current = next;
        }

        assertTrue(pivotedIdle);
        assertTrue(movedAlongNorth);
        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(0.5f, current.x(), TOLERANCE);
        assertEquals(-1.5f, current.y(), TOLERANCE);
        assertEquals(0f, wrap(current.angle() + (float) Math.PI / 2f), TOLERANCE);
        assertEquals(0f, navigator.remaining());
    }

    @Test
    void blocksUnreachableSearchWithinExpansionBounds() {
        Set<Long> blocked = new HashSet<>();
        blocked.add(tileKey(9, 10));
        blocked.add(tileKey(11, 10));
        blocked.add(tileKey(10, 9));
        blocked.add(tileKey(10, 11));
        WorldGrid.StepCheck check = (x, y, nx, ny, z) -> {
            if (nx < 0 || ny < 0 || nx >= 48 || ny >= 48) {
                return false;
            }
            return !blocked.contains(tileKey(x, y)) && !blocked.contains(tileKey(nx, ny));
        };
        Citizen citizen = citizen(0.5f, 0.5f, 0f);
        Navigator navigator = Navigator.come(citizen, 10, 10, check);

        for (int i = 0; i < 31; i++) {
            assertSame(citizen, navigator.advance(citizen, 0.1f));
            assertFalse(navigator.done());
            assertEquals(0f, navigator.remaining());
        }
        assertFalse(navigator.blocked());

        assertSame(citizen, navigator.advance(citizen, 0.1f));
        assertTrue(navigator.done());
        assertTrue(navigator.blocked());
        assertEquals(0f, navigator.remaining());
    }

    @Test
    void spawnChoosesNextAvailableAdjacentCenter() {
        Citizen origin = citizen(0.2f, 0.3f, 2, 0.4f);
        WorldGrid.StepCheck open = (x, y, nx, ny, z) -> true;
        Predicate<Citizen> available = candidate ->
                !(Math.floor(candidate.x()) == 1.0 && Math.floor(candidate.y()) == 0.0);

        Citizen spawned = Navigator.spawn(origin, available, open);

        assertNotNull(spawned);
        assertEquals(-0.5f, spawned.x(), TOLERANCE);
        assertEquals(0.5f, spawned.y(), TOLERANCE);
        assertEquals(origin.id(), spawned.id());
        assertEquals(origin.name(), spawned.name());
        assertEquals(origin.z(), spawned.z());
        float expectedAngle = (float) Math.atan2(origin.y() - 0.5f, origin.x() + 0.5f);
        assertEquals(0f, wrap(spawned.angle() - expectedAngle), TOLERANCE);

        assertNull(Navigator.spawn(origin, candidate -> false, open));
        assertNull(Navigator.spawn(origin, candidate -> true, (x, y, nx, ny, z) -> false));
    }

    @Test
    void autonomousRouteUsesOverrideGaitForSpeedAndWireWithoutChangingCitizenGait() {
        WorldGrid.StepCheck open = (x, y, nx, ny, z) -> true;
        Citizen start = citizen(0.5f, 0.5f, 0f).withGait(Gait.WALK);
        Navigator navigator = Navigator.autonomous(start, 2, 0, Gait.RUN, open);
        Navigator manual = Navigator.come(start, 2, 0, open);

        assertEquals(Gait.RUN, navigator.gait(start));
        assertEquals(Gait.WALK, manual.gait(start));
        Citizen moved = navigator.advance(start, 0.1f);
        Citizen manualMoved = manual.advance(start, 0.1f);
        assertEquals(Gait.RUN.speed() * 0.1f, moved.x() - start.x(), TOLERANCE);
        assertEquals(Gait.WALK.speed() * 0.1f, manualMoved.x() - start.x(), TOLERANCE);
        assertTrue(moved.x() > manualMoved.x());
        assertEquals(Gait.WALK, moved.gait());
        assertEquals(Gait.WALK, manualMoved.gait());
        assertEquals(Gait.RUN, navigator.gait(moved));
        assertEquals(Gait.WALK, manual.gait(manualMoved));

        Citizen current = moved;
        for (int i = 0; i < 200 && !navigator.done(); i++) {
            Gait beforeGait = navigator.gait(current);
            assertEquals(Gait.RUN, beforeGait);
            Citizen before = current;
            current = navigator.advance(current, 0.1f);
            float step = distance(before.x(), before.y(), current.x(), current.y());
            assertTrue(step <= beforeGait.speed() * 0.1f + TOLERANCE);
            assertEquals(Gait.WALK, current.gait());
        }

        assertTrue(navigator.done());
        assertFalse(navigator.blocked());
        assertEquals(Gait.WALK, navigator.gait(current));
        assertEquals(1.5f, current.x(), TOLERANCE);
        assertEquals(0.5f, current.y(), TOLERANCE);
    }

    @Test
    void manualRouteRetainsCitizenGait() {
        Citizen start = citizen(0.5f, 0.5f, 0f).withGait(Gait.SNEAK);
        Navigator navigator = Navigator.come(start, 2, 0, (x, y, nx, ny, z) -> true);

        assertEquals(Gait.SNEAK, navigator.gait(start));
        Citizen moved = navigator.advance(start, 0.1f);
        assertEquals(Gait.SNEAK.speed() * 0.1f, moved.x() - start.x(), TOLERANCE);
        assertEquals(Gait.SNEAK, moved.gait());
        assertEquals(Gait.SNEAK, navigator.gait(moved));
    }

    private static Citizen citizen(float x, float y, float angle) {
        return citizen(x, y, 0, angle);
    }

    private static Citizen citizen(float x, float y, int z, float angle) {
        return new Citizen(UUID.fromString("00000000-0000-0000-0000-000000000001"), "Alice", false,
                List.of(), "", x, y, z, angle);
    }

    private static WorldGrid.StepCheck openExcept(Set<Long> blocked) {
        return (x, y, nx, ny, z) -> !blocked.contains(tileKey(x, y))
                && !blocked.contains(tileKey(nx, ny));
    }

    private static long tileKey(int x, int y) {
        return ((long) x << 32) | (y & 0xFFFFFFFFL);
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
}
