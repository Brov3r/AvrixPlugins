package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.CitizenActivity;
import io.github.brov3r.citizens.api.RoutineRegistry;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurationNode;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SurvivalGoalsTest {

    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-000000000701");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-000000000702");
    private static final int[][] CARDINAL = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    @Test
    void nightShelterUsesInteriorMarkerRejectsDoorsAndDoesNotCountOutsideArrival() {
        CommentedConfigurationNode root = config(survival -> { });
        FakeGoalWorld world = new FakeGoalWorld().time(23f)
                .walkableExterior(0, 0, 0).walkableExterior(1, 0, 0)
                .walkableExterior(0, 1, 0).walkableExterior(1, 1, 0)
                .door(1, 1, 2, 1, 0);
        addRoom(world, 2, 1, 3, 2, 10L);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice), 0L);
        List<CitizenActivity> started = new ArrayList<>();

        Routines.Target shelter = wanderers.goal(alice, 1_000L, null, index,
                recording(started, true));
        assertNotNull(shelter);
        assertFalse(shelter.approach());
        assertTrue(world.interior(shelter.x(), shelter.y(), 0));
        assertEquals(10L, world.roomKey(shelter.x(), shelter.y(), 0));
        assertFalse(shelter.x() == 2 && shelter.y() == 1);

        int outX = shelter.x();
        int outY = shelter.y() + 1;
        for (int[] direction : CARDINAL) {
            int nx = shelter.x() + direction[0];
            int ny = shelter.y() + direction[1];
            if (!world.interior(nx, ny, 0)) {
                outX = nx;
                outY = ny;
                break;
            }
        }
        world.walkableExterior(outX, outY, 0)
                .block(outX, outY, shelter.x(), shelter.y(), 0);
        Citizen outside = alice.at(outX + 0.5f, outY + 0.5f, 0, 0f);
        index.put(outside);
        Routines.Target stillOutside = wanderers.goal(outside, 1_100L, null, index,
                recording(started, true));
        assertNotNull(stillOutside);
        assertEquals(shelter.x(), stillOutside.x());
        assertEquals(shelter.y(), stillOutside.y());
        assertTrue(started.isEmpty());

        int[] entry = interiorEntry(world, shelter.x(), shelter.y());
        assertNotNull(entry);
        Citizen inside = alice.at(entry[0] + 0.5f, entry[1] + 0.5f, 0, 0f);
        index.put(inside);
        assertNull(wanderers.goal(inside, 1_200L, null, index, recording(started, true)));

        int callsAfterArrival = world.loadedCalls();
        assertNull(wanderers.goal(inside, 1_300L, null, index, recording(started, true)));
        assertEquals(callsAfterArrival, world.loadedCalls());

        world.time(12f).rain(true);
        assertNull(wanderers.goal(inside, 9_001L, null, index, recording(started, true)));
        assertTrue(started.isEmpty());
    }

    @Test
    void badWeatherWithoutShelterKeepsExploringOutsideWithinScanBudget() {
        CommentedConfigurationNode root = config(survival ->
                survival.node("scanBudget").raw(32));
        FakeGoalWorld world = new FakeGoalWorld().time(23f)
                .walkableExterior(3, 0, 0)
                .walkableExterior(4, 0, 0)
                .walkableExterior(3, 1, 0);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice), 0L);
        List<CitizenActivity> started = new ArrayList<>();

        Routines.Target target = wanderers.goal(alice, 1_000L, null, index,
                recording(started, true));
        assertNotNull(target);
        assertFalse(world.interior(target.x(), target.y(), 0));
        assertTrue(Math.max(Math.abs(target.x()), Math.abs(target.y())) > 1);
        assertTrue(world.loadedCalls() > 0);
        assertTrue(world.loadedCalls() <= 32);

        FakeGoalWorld emptyWorld = new FakeGoalWorld().time(23f);
        Wanderers empty = new Wanderers(root, emptyWorld);
        empty.accepted(List.of(alice), 0L);
        List<CitizenActivity> emptyStarted = new ArrayList<>();
        assertNull(empty.goal(alice, 1_000L, null, index, recording(emptyStarted, true)));
        assertTrue(emptyWorld.loadedCalls() > 0);
        assertTrue(emptyWorld.loadedCalls() <= 32);
    }

    @Test
    void dangerAvoidsRoomHonorsCooldownAndExpires() {
        CommentedConfigurationNode root = config(survival -> {
            survival.node("intervalSeconds").raw(1);
            survival.node("memoryTtlSeconds").raw(5);
            survival.node("dangerAvoidDistance").raw(3);
            survival.node("scanBudget").raw(512);
        });
        FakeGoalWorld world = new FakeGoalWorld().time(12f);
        addRoom(world, 2, 0, 2, 2, 20L);
        addRoom(world, 6, 0, 2, 2, 30L);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice), 0L);
        List<CitizenActivity> started = new ArrayList<>();

        Routines.Target first = wanderers.goal(alice, 1_000L, null, index,
                recording(started, true));
        assertNotNull(first);
        assertEquals(20L, world.roomKey(first.x(), first.y(), 0));

        wanderers.danger(ALICE, 2, 0, 1_000L);
        int calls = world.loadedCalls();
        assertNull(wanderers.goal(alice, 1_500L, null, index, recording(started, true)));
        assertEquals(calls, world.loadedCalls());

        Routines.Target far = wanderers.goal(alice, 2_001L, null, index,
                recording(started, true));
        assertNotNull(far);
        assertEquals(30L, world.roomKey(far.x(), far.y(), 0));

        Routines.Target afterTtl = wanderers.goal(alice, 7_001L, null, index,
                recording(started, true));
        assertNotNull(afterTtl);
        assertEquals(20L, world.roomKey(afterTtl.x(), afterTtl.y(), 0));
    }

    @Test
    void containerInspectApproachesContainerAndRequiresCardinalApproachability() {
        CommentedConfigurationNode root = config(survival -> {
            survival.node("intervalSeconds").raw(1);
            survival.node("memoryTtlSeconds").raw(2);
        });
        FakeGoalWorld world = new FakeGoalWorld().time(12f)
                .walkableExterior(3, 0, 0)
                .block(3, 0, 3, 1, 0)
                .container(3, 1, 0, 10L, GoalWorld.SUPPLY_FOOD | GoalWorld.SUPPLY_WATER);
        addRoomWithout(world, 2, 1, 3, 2, 10L, 3, 1);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice), 0L);
        List<CitizenActivity> started = new ArrayList<>();

        Routines.Target target = wanderers.goal(alice, 1_000L, null, index,
                recording(started, true));
        assertNotNull(target);
        assertTrue(target.approach());
        assertEquals(3, target.x());
        assertEquals(1, target.y());

        Citizen outside = alice.at(3.5f, 0.5f, 0, 0f);
        index.put(outside);
        Routines.Target blockedByWall = wanderers.goal(outside, 1_100L, null, index,
                recording(started, true));
        assertNotNull(blockedByWall);
        assertTrue(blockedByWall.approach());
        assertEquals(3, blockedByWall.x());
        assertEquals(1, blockedByWall.y());
        assertTrue(started.isEmpty());

        Citizen atContainer = alice.at(4.5f, 1.5f, 0, 0f);
        index.put(atContainer);
        assertNull(wanderers.goal(atContainer, 1_200L, null, index,
                recording(started, true)));
        assertEquals(List.of(CitizenActivity.LOOT), started);

        assertNull(wanderers.goal(atContainer, 1_300L, null, index,
                recording(started, true)));
        assertEquals(List.of(CitizenActivity.LOOT), started);

        assertNull(wanderers.goal(atContainer, 3_500L, null, index,
                recording(started, true)));
        assertEquals(List.of(CitizenActivity.LOOT, CitizenActivity.LOOT), started);
    }

    @Test
    void regularStrollAvoidsCurrentNeighborsAndPrefersDistantTile() {
        CommentedConfigurationNode root = config(survival -> {
            survival.node("intervalSeconds").raw(1);
            survival.node("scanBudget").raw(512);
        });
        FakeGoalWorld world = new FakeGoalWorld().time(12f);
        for (int x = -4; x <= 4; x++) {
            for (int y = -4; y <= 4; y++) {
                world.walkableExterior(x, y, 0);
            }
        }
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice), 0L);
        List<CitizenActivity> started = new ArrayList<>();

        Routines.Target target = wanderers.goal(alice, 1_000L, null, index,
                recording(started, true));
        assertNotNull(target);
        assertTrue(Math.max(Math.abs(target.x()), Math.abs(target.y())) > 1);
        double distance = Math.hypot(target.x() + 0.5 - alice.x(), target.y() + 0.5 - alice.y());
        assertTrue(distance > 2.5);
    }

    @Test
    void goalScanRespectsConfiguredBudget() {
        CommentedConfigurationNode root = config(survival -> {
            survival.node("intervalSeconds").raw(1);
            survival.node("scanRadius").raw(8);
            survival.node("scanBudget").raw(16);
        });
        FakeGoalWorld world = new FakeGoalWorld().walkableExterior(5, 0, 0);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice), 0L);
        List<CitizenActivity> started = new ArrayList<>();

        wanderers.goal(alice, 1_000L, null, index, recording(started, true));
        assertTrue(world.loadedCalls() > 0);
        assertTrue(world.loadedCalls() <= 16);
    }

    @Test
    void leadingMembersWaitForStragglerAndLaggardKeepsMoving() {
        CommentedConfigurationNode root = config(survival -> {
            survival.node("waitDistance").raw(3);
            survival.node("scanBudget").raw(512);
        });
        FakeGoalWorld world = new FakeGoalWorld().time(12f);
        addRoom(world, 8, 0, 2, 2, 7L);
        Citizen alice = citizen(ALICE, "Alice", 5.5f, 0.5f, 0);
        Citizen bob = citizen(BOB, "Bob", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        index.put(bob);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice, bob), 0L);
        List<CitizenActivity> started = new ArrayList<>();

        assertNull(wanderers.goal(alice, 1_000L, null, index, recording(started, true)));
        Routines.Target laggardTarget = wanderers.goal(bob, 1_000L, null, index,
                recording(started, true));
        assertNotNull(laggardTarget);
        assertEquals(7L, world.roomKey(laggardTarget.x(), laggardTarget.y(), 0));

        Citizen bobCaughtUp = bob.at(4.5f, 0.5f, 0, 0f);
        index.put(bobCaughtUp);
        Routines.Target resumed = wanderers.goal(alice, 1_100L, null, index,
                recording(started, true));
        assertNotNull(resumed);
        assertEquals(laggardTarget.x(), resumed.x());
        assertEquals(laggardTarget.y(), resumed.y());
    }

    @Test
    void restSitsOncePerRestObjective() {
        CommentedConfigurationNode root = config(survival -> {
            survival.node("intervalSeconds").raw(1);
            survival.node("restIntervalSeconds").raw(1);
            survival.node("restDurationSeconds").raw(5);
        });
        FakeGoalWorld world = new FakeGoalWorld().time(12f).walkableExterior(3, 0, 0);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice), 0L);
        List<CitizenActivity> started = new ArrayList<>();

        Routines.Target moving = wanderers.goal(alice, 1_000L, null, index,
                recording(started, true));
        assertNotNull(moving);
        assertEquals(3, moving.x());
        assertTrue(started.isEmpty());

        world.walkableExterior(2, 0, 0);
        Citizen atNeighbor = alice.at(2.5f, 0.5f, 0, 0f);
        index.put(atNeighbor);
        assertNull(wanderers.goal(atNeighbor, 1_100L, null, index, recording(started, true)));

        assertNull(wanderers.goal(atNeighbor, 2_001L, null, index, recording(started, true)));
        assertEquals(List.of(CitizenActivity.SIT), started);

        assertNull(wanderers.goal(atNeighbor, 2_002L, null, index, recording(started, true)));
        assertEquals(List.of(CitizenActivity.SIT), started);
    }

    @Test
    void socialInteractionHonorsProfileChanceCooldownAndFloor() {
        CommentedConfigurationNode root = config(survival ->
                survival.node("intervalSeconds").raw(1));
        FakeGoalWorld world = new FakeGoalWorld().time(12f);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        Citizen bobOtherFloor = citizen(BOB, "Bob", 1.5f, 0.5f, 1);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        index.put(bobOtherFloor);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice), 0L);
        List<CitizenActivity> started = new ArrayList<>();
        Personalities.Profile friendly = profile("citizens:friendly", 4, 1.0, 5_000L);

        assertNull(wanderers.goal(alice, 1_000L, friendly, index, recording(started, true)));
        assertTrue(started.isEmpty());

        Citizen bobSameFloor = citizen(BOB, "Bob", 1.5f, 0.5f, 0);
        index.put(bobSameFloor);
        assertNull(wanderers.goal(alice, 2_001L, friendly, index, recording(started, true)));
        assertEquals(1, started.size());
        assertTrue(isSocialGesture(started.get(0)));

        assertNull(wanderers.goal(alice, 2_002L, friendly, index, recording(started, true)));
        assertNull(wanderers.goal(alice, 7_002L, friendly, index, recording(started, true)));
        assertEquals(2, started.size());

        CommentedConfigurationNode loudRoot = config(survival -> {
            survival.node("intervalSeconds").raw(1);
            survival.node("socialChance").raw(1.0);
            survival.node("socialRadius").raw(4);
        });
        Wanderers loud = new Wanderers(loudRoot, new FakeGoalWorld());
        loud.accepted(List.of(alice), 0L);
        List<CitizenActivity> quietStarted = new ArrayList<>();
        Personalities.Profile quiet = profile("citizens:quiet", 4, 0.0, 5_000L);
        assertNull(loud.goal(alice, 1_000L, quiet, index, recording(quietStarted, true)));
        assertTrue(quietStarted.isEmpty());
    }

    @Test
    void householdNeedsNeverChooseAutomaticBandage() {
        CommentedConfigurationNode root = config(survival -> {
            survival.node("intervalSeconds").raw(1);
            survival.node("needIntervalSeconds").raw(1);
        });
        FakeGoalWorld world = new FakeGoalWorld().time(12f);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0).withHealth(50);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice), 0L);
        List<CitizenActivity> started = new ArrayList<>();

        assertNull(wanderers.goal(alice, 0L, null, index, recording(started, true)));
        assertTrue(started.isEmpty());
        for (int step = 1; step <= 12; step++) {
            assertNull(wanderers.goal(alice, step * 2_000L, null, index,
                    recording(started, true)));
        }
        assertEquals(12, started.size());
        for (CitizenActivity activity : started) {
            assertTrue(activity == CitizenActivity.EAT || activity == CitizenActivity.DRINK
                    || activity == CitizenActivity.WASH);
            assertNotEquals(CitizenActivity.BANDAGE, activity);
        }
    }

    @Test
    void unreachableRoomMemorySkipsAfterFailuresAndExpires() {
        CommentedConfigurationNode root = config(survival -> {
            survival.node("intervalSeconds").raw(1);
            survival.node("memoryTtlSeconds").raw(30);
            survival.node("scanBudget").raw(512);
        });
        FakeGoalWorld world = new FakeGoalWorld().time(12f);
        addRoom(world, 2, 0, 2, 2, 20L);
        addRoom(world, 6, 0, 2, 2, 30L);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice), 0L);
        List<CitizenActivity> started = new ArrayList<>();

        Routines.Target first = wanderers.goal(alice, 1_000L, null, index,
                recording(started, true));
        assertNotNull(first);
        assertEquals(20L, world.roomKey(first.x(), first.y(), 0));

        Routines.Target second = wanderers.goal(alice, 6_000L, null, index,
                recording(started, true));
        assertNotNull(second);
        assertEquals(20L, world.roomKey(second.x(), second.y(), 0));

        Routines.Target third = wanderers.goal(alice, 11_000L, null, index,
                recording(started, true));
        assertNotNull(third);
        assertEquals(30L, world.roomKey(third.x(), third.y(), 0));

        Routines.Target afterExpiry = wanderers.goal(alice, 16_000L, null, index,
                recording(started, true));
        assertNotNull(afterExpiry);
        assertEquals(20L, world.roomKey(afterExpiry.x(), afterExpiry.y(), 0));
    }

    @Test
    void defaultScanFindsAnExitBeyondDangerEvenWhenAllNearbyTilesAreUnsafe() {
        FakeGoalWorld world = new FakeGoalWorld();
        for (int x = -8; x <= 8; x++) {
            for (int y = -8; y <= 8; y++) {
                world.walkableExterior(x, y, 0);
            }
        }
        SurvivalGoals goals = new SurvivalGoals(SurvivalOptions.defaults(), world);
        SurvivalGoals.GroupState state = new SurvivalGoals.GroupState();
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        goals.recordDanger(state, 0, 0, 0L);
        Routines.Target exit = goals.goal(state, List.of(ALICE), alice, 1_000L, null,
                new CitizenIndex(), null);
        assertNotNull(exit);
        assertTrue(Math.hypot(exit.x(), exit.y()) > 6);
        assertTrue(world.loadedCalls() <= 96);
    }

    @Test
    void outdoorExplorationAvoidsReturningToThePreviousStopWhenAnotherExitExists() {
        FakeGoalWorld world = new FakeGoalWorld().walkableExterior(5, 0, 0);
        SurvivalOptions options = SurvivalOptions.parse(config(node -> node.node("scanBudget").raw(289)));
        SurvivalGoals goals = new SurvivalGoals(options, world);
        SurvivalGoals.GroupState state = new SurvivalGoals.GroupState();
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        assertEquals(new Routines.Target(5, 0, false),
                goals.goal(state, List.of(ALICE), alice, 0L, null, index, null));
        world.walkableExterior(4, 0, 0).walkableExterior(0, 0, 0).walkableExterior(8, 0, 0);
        Citizen arrived = alice.at(4.5f, 0.5f, 0, 0f);
        assertNull(goals.goal(state, List.of(ALICE), arrived, 2_000L, null, index, null));
        assertEquals(new Routines.Target(8, 0, false),
                goals.goal(state, List.of(ALICE), arrived, 8_000L, null, index, null));
    }

    @Test
    void outdoorTripKeepsItsBearingAcrossWaypointsAndWaitsForAFreePath() {
        CommentedConfigurationNode root = config(node -> node.node("scanBudget").raw(289));
        FakeGoalWorld world = new FakeGoalWorld().walkableExterior(6, 0, 0);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Autonomy autonomy = new Autonomy(root, new RoutineRegistry(), false, new Wanderers(root, world));
        autonomy.accepted(List.of(alice), 0L);
        Personalities.Profile quiet = profile("citizens:quiet", 4, 0, 0);
        assertEquals(new Routines.Target(6, 0, false), autonomy.goal(alice, 0L, quiet, index, null));

        for (int x = 5; x <= 13; x++) {
            world.walkableExterior(x, 0, 0);
        }
        Citizen first = alice.at(5.5f, 0.5f, 0, 0f);
        index.put(first);
        world.resetLoadedCalls();
        assertNull(autonomy.goal(first, 3_500L, quiet, index, null));
        assertNull(autonomy.goal(first, 4_000L, quiet, index, null, false));
        assertEquals(new Routines.Target(13, 0, false), autonomy.goal(first, 4_500L, quiet, index, null));
        assertTrue(world.loadedCalls() <= 3);

        Citizen second = first.at(12.5f, 0.5f, 0, 0f);
        index.put(second);
        world.walkableExterior(20, 0, 0).walkableExterior(4, 8, 0).walkableExterior(12, -8, 0);
        assertNull(autonomy.goal(second, 9_000L, quiet, index, null));
        assertEquals(new Routines.Target(20, 0, false), autonomy.goal(second, 9_500L, quiet, index, null));
    }

    @Test
    void blockedForwardEdgeAllowsTurningBackAtADeadEnd() {
        CommentedConfigurationNode root = config(node -> node.node("scanBudget").raw(289));
        FakeGoalWorld world = new FakeGoalWorld().walkableExterior(0, 0, 0).walkableExterior(5, 0, 0);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers wanderers = new Wanderers(root, world);
        wanderers.accepted(List.of(alice), 0L);
        assertEquals(new Routines.Target(5, 0, false), wanderers.goal(alice, 0L, null, index, null));
        Citizen arrived = alice.at(4.5f, 0.5f, 0, 0f);
        index.put(arrived);
        world.walkableExterior(4, 0, 0).block(4, 0, 5, 0, 0);
        assertEquals(new Routines.Target(5, 0, false), wanderers.goal(arrived, 2_000L, null, index, null));
        world.door(4, 0, 5, 0, 0);
        assertNull(wanderers.goal(arrived, 2_500L, null, index, null));
        assertNull(wanderers.goal(arrived, 3_000L, null, index, null));
        assertEquals(new Routines.Target(0, 0, false), wanderers.goal(arrived, 8_000L, null, index, null));
    }

    @Test
    void fixedPositionRequiresContinuousObservationsOutsideFenceCrossings() {
        Autonomy autonomy = new Autonomy(config(node -> { }), new RoutineRegistry());
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        autonomy.trackGroupRoute(ALICE, new Routines.Target(7, 0, false));
        for (long now : new long[]{0, 1_000, 2_000, 3_000, 8_000, 9_000, 10_000, 11_000}) {
            assertFalse(autonomy.groupRouteStalled(alice, now, false));
        }
        assertFalse(autonomy.groupRouteStalled(alice, 12_000L, true));
        for (long now = 13_000L; now < 16_000L; now += 1_000L) {
            assertFalse(autonomy.groupRouteStalled(alice, now, false));
        }
        assertTrue(autonomy.groupRouteStalled(alice, 16_000L, false));
        autonomy.clearGroupRoute(ALICE);
        assertFalse(autonomy.groupRouteStalled(alice, 17_000L, false));
    }

    @Test
    void walkingInCirclesEventuallyReleasesTheRoute() {
        Autonomy autonomy = new Autonomy(config(node -> { }), new RoutineRegistry());
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        autonomy.trackGroupRoute(ALICE, new Routines.Target(7, 0, false));
        for (int second = 0; second < 15; second++) {
            Citizen pacing = alice.at(0.5f, 0.5f + second % 2, 0, 0f);
            assertFalse(autonomy.groupRouteStalled(pacing, second * 1_000L, false));
        }
        assertTrue(autonomy.groupRouteStalled(alice, 15_000L, false));
    }

    @Test
    void curiousRoamerInvestigatesSoundButMovesAwayFromNearbyCombat() {
        FakeGoalWorld world = new FakeGoalWorld().walkableExterior(5, 0, 0).walkableExterior(-5, 0, 0);
        SurvivalOptions options = SurvivalOptions.parse(config(node -> node.node("scanBudget").raw(289)));
        SurvivalGoals goals = new SurvivalGoals(options, world);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        goals.noises().observe(7, 0, 0, 10, false, 1_000L);
        assertEquals(new Routines.Target(5, 0, false), goals.goal(new SurvivalGoals.GroupState(),
                List.of(ALICE), alice, 1_200L, null, index, null));
        goals.noises().observe(8, 0, 0, 20, true, 1_300L);
        assertEquals(new Routines.Target(-5, 0, false), goals.goal(new SurvivalGoals.GroupState(),
                List.of(ALICE), alice, 1_400L, null, index, null));
        goals.noises().observe(1, 0, 1, 10, true, 9_000L);
        goals.noises().observe(30, 0, 0, 100, true, 9_000L);
        assertNull(goals.noises().heard(alice, 9_300L));
    }

    @Test
    void injuredExplorerPrioritizesMedicalSuppliesOverCloserFood() {
        FakeGoalWorld world = new FakeGoalWorld().interiorFloor(1, 0, 0, 1L)
                .container(2, 0, 0, 1L, GoalWorld.SUPPLY_FOOD)
                .interiorFloor(3, 0, 0, 2L).container(4, 0, 0, 2L, GoalWorld.SUPPLY_MEDICAL);
        SurvivalOptions options = SurvivalOptions.parse(config(node -> node.node("scanBudget").raw(289)));
        SurvivalGoals goals = new SurvivalGoals(options, world);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        assertEquals(new Routines.Target(2, 0, true), goals.goal(new SurvivalGoals.GroupState(),
                List.of(ALICE), alice, 1_000L, null, index, null));
        assertEquals(new Routines.Target(4, 0, true), goals.goal(new SurvivalGoals.GroupState(),
                List.of(ALICE), alice.withHealth(40), 1_000L, null, index, null));
    }

    @Test
    void scoutChoosesMedicineForAnInjuredCompanionBeforeNearbyFood() {
        FakeGoalWorld world = new FakeGoalWorld().interiorFloor(1, 0, 0, 1)
                .container(2, 0, 0, 1, GoalWorld.SUPPLY_FOOD)
                .interiorFloor(5, 0, 0, 2).container(6, 0, 0, 2, GoalWorld.SUPPLY_MEDICAL);
        Wanderers group = new Wanderers(config(node -> node.node("scanBudget").raw(289)), world);
        Citizen scout = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        Citizen wounded = citizen(BOB, "Bob", 0.5f, 1.5f, 0).withHealth(35);
        CitizenIndex index = new CitizenIndex();
        index.put(scout);
        index.put(wounded);
        group.accepted(List.of(scout, wounded), 0L);
        assertEquals(new Routines.Target(6, 0, true), group.goal(scout, 0L, null, index, null));
    }

    @Test
    void independentGroupsReleaseAbandonedSearchesAndRememberCompletedOnes() {
        CommentedConfigurationNode root = config(node -> {
            node.node("intervalSeconds").raw(1);
            node.node("memoryTtlSeconds").raw(3);
        });
        FakeGoalWorld world = new FakeGoalWorld().interiorFloor(1, 0, 0, 1)
                .container(2, 0, 0, 1, GoalWorld.SUPPLY_FOOD);
        Wanderers groups = new Wanderers(root, world);
        Citizen first = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        Citizen second = citizen(BOB, "Bob", 0.5f, 1.5f, 0);
        CitizenIndex index = new CitizenIndex();
        groups.accepted(List.of(first), 0L);
        groups.accepted(List.of(second), 0L);
        Routines.Target site = new Routines.Target(2, 0, true);
        assertEquals(site, groups.goal(first, 0L, null, index, null));
        assertNull(groups.goal(second, 0L, null, index, null));
        groups.forget(ALICE);
        assertEquals(site, groups.goal(second, 1_000L, null, index, null));
        Citizen arrived = second.at(1.5f, 0.5f, 0, 0f);
        List<CitizenActivity> actions = new ArrayList<>();
        groups.goal(arrived, 1_500L, null, index, recording(actions, true));
        assertEquals(List.of(CitizenActivity.LOOT), actions);
        groups.accepted(List.of(first), 2_000L);
        assertNull(groups.goal(first, 2_000L, null, index, null));
        assertEquals(site, groups.goal(first, 4_500L, null, index, null));
    }

    @Test
    void secondFoodFindGoesToNearbyCompanionWithoutDuplicatingTheFirstPortion() {
        CommentedConfigurationNode root = config(node -> {
            node.node("intervalSeconds").raw(1);
            node.node("needIntervalSeconds").raw(3);
        });
        FakeGoalWorld world = new FakeGoalWorld().interiorFloor(1, 0, 0, 1)
                .container(2, 0, 0, 1, GoalWorld.SUPPLY_FOOD);
        Wanderers group = new Wanderers(root, world);
        Citizen first = citizen(ALICE, "Alice", 1.5f, 0.5f, 0);
        Citizen second = citizen(BOB, "Bob", 0.5f, 1.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(first);
        index.put(second);
        group.accepted(List.of(first, second), 0L);
        List<CitizenActivity> work = new ArrayList<>();
        group.goal(first, 0L, null, index, recording(work, true));
        world.container(1, 1, 0, 1, GoalWorld.SUPPLY_FOOD);
        group.goal(first, 1_100L, null, index, recording(work, true));
        assertEquals(List.of(CitizenActivity.LOOT, CitizenActivity.LOOT), work);
        List<CitizenActivity> companion = new ArrayList<>();
        group.goal(second, 3_000L, null, index, recording(companion, true));
        assertEquals(List.of(CitizenActivity.EAT), companion);
    }

    @Test
    void groupMovesInsideBeforeRestAndHealthyMemberStandsWatch() {
        CommentedConfigurationNode root = config(node -> {
            node.node("intervalSeconds").raw(1);
            node.node("restIntervalSeconds").raw(2);
            node.node("scanBudget").raw(289);
        });
        FakeGoalWorld world = new FakeGoalWorld();
        Wanderers group = new Wanderers(root, world);
        Citizen first = citizen(ALICE, "Alice", 0.5f, 0.5f, 0).withHealth(40);
        Citizen second = citizen(BOB, "Bob", 1.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(first);
        index.put(second);
        group.accepted(List.of(first, second), 0L);
        group.goal(first, 0L, null, index, null);
        addRoom(world, 4, 0, 2, 2, 9);
        List<CitizenActivity> actions = new ArrayList<>();
        Routines.Target refuge = group.goal(first, 2_000L, null, index, recording(actions, true));
        assertNotNull(refuge);
        assertTrue(actions.isEmpty());
        int[] entry = interiorEntry(world, refuge.x(), refuge.y());
        assertNotNull(entry);
        Citizen inside = first.at(entry[0] + 0.5f, entry[1] + 0.5f, 0, 0f);
        index.put(inside);
        group.goal(inside, 2_500L, null, index, recording(actions, true));
        assertEquals(refuge, group.goal(second, 2_600L, null, index, null));
        group.goal(inside, 2_800L, null, index, recording(actions, true));
        assertEquals(List.of(CitizenActivity.SIT), actions);
        group.goal(second.at(5.5f, 1.5f, 0, 0f), 3_000L, null, index, recording(actions, true));
        assertNotNull(group.facing(BOB));
        assertEquals(1, actions.size());
    }

    @Test
    void nearbyFightInterruptsWorkAndRepeatedReportsDoNotRenewTheFreeze() {
        FakeGoalWorld world = new FakeGoalWorld().interiorFloor(1, 0, 0, 8)
                .container(2, 0, 0, 8, GoalWorld.SUPPLY_WATER).walkableExterior(-7, 0, 0);
        SurvivalOptions options = SurvivalOptions.parse(config(node -> {
            node.node("intervalSeconds").raw(1);
            node.node("scanBudget").raw(289);
        }));
        SurvivalGoals goals = new SurvivalGoals(options, world);
        SurvivalGoals.GroupState state = new SurvivalGoals.GroupState();
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        assertEquals(new Routines.Target(2, 0, true),
                goals.goal(state, List.of(ALICE), alice, 0L, null, index, null));
        goals.noises().observe(3, 0, 0, 20, true, 100L);
        assertNotNull(goals.warning(state, alice, 100L));
        goals.noises().observe(3, 0, 0, 20, true, 1_500L);
        assertNull(goals.warning(state, alice, 2_200L));
        assertEquals(new Routines.Target(-7, 0, false),
                goals.goal(state, List.of(ALICE), alice, 2_200L, null, index, null));
    }

    @Test
    void failedFreeRoamRouteCanReplanBeforePersonalityWalkInterval() {
        CommentedConfigurationNode root = config(node -> node.node("intervalSeconds").raw(1));
        FakeGoalWorld world = new FakeGoalWorld().walkableExterior(3, 0, 0);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Autonomy autonomy = new Autonomy(root, new RoutineRegistry(), false, new Wanderers(root, world));
        autonomy.accepted(List.of(alice), 0L);
        Personalities.Profile profile = profile("citizens:quiet", 4, 0.0, 5_000L);
        Routines.Target first = autonomy.goal(alice, 0L, profile, index, null);
        assertNotNull(first);
        autonomy.trackGroupRoute(ALICE, first);
        assertTrue(autonomy.groupRouteFailed(ALICE, 100L));
        world.walkableExterior(-3, 0, 0);
        assertNull(autonomy.goal(alice, 900L, profile, index, null));
        assertEquals(new Routines.Target(-3, 0, false),
                autonomy.goal(alice, 1_000L, profile, index, null));
    }

    @Test
    void oneSearcherWorksBothCabinetsWhileCompanionWatchesTheApproach() {
        CommentedConfigurationNode root = config(node -> {
            node.node("intervalSeconds").raw(1);
            node.node("scanBudget").raw(289);
        });
        FakeGoalWorld world = new FakeGoalWorld()
                .interiorFloor(1, 0, 0, 8L).container(2, 0, 0, 8L, GoalWorld.SUPPLY_FOOD)
                .interiorFloor(4, 0, 0, 8L).container(5, 0, 0, 8L, GoalWorld.SUPPLY_WATER);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        Citizen bob = citizen(BOB, "Bob", 1.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        index.put(bob);
        Wanderers group = new Wanderers(root, world);
        group.accepted(List.of(alice, bob), 0L);
        List<CitizenActivity> actions = new ArrayList<>();
        assertEquals(new Routines.Target(2, 0, true), group.goal(alice, 0L, null, index, null));
        assertNull(group.goal(bob, 100L, null, index, recording(actions, true)));
        assertTrue(actions.isEmpty());
        assertTrue(group.facing(BOB).x() < bob.x());
        Citizen arrived = alice.at(1.5f, 0.5f, 0, 0f);
        index.put(arrived);
        assertNull(group.goal(arrived, 500L, null, index, recording(actions, true)));
        assertEquals(List.of(CitizenActivity.LOOT), actions);
        assertEquals(new SurvivalGoals.Facing(2.5f, 0.5f), group.facing(ALICE));
        assertEquals(new Routines.Target(5, 0, true), group.goal(arrived, 1_100L, null, index, null));
    }

    @Test
    void foundFoodChangesNextNeedAndRejectedAnimationDoesNotConsumeIt() {
        CommentedConfigurationNode root = config(node -> {
            node.node("intervalSeconds").raw(1);
            node.node("needIntervalSeconds").raw(2);
        });
        FakeGoalWorld world = new FakeGoalWorld().interiorFloor(1, 0, 0, 8L)
                .container(2, 0, 0, 8L, GoalWorld.SUPPLY_FOOD);
        Citizen alice = citizen(ALICE, "Alice", 1.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers group = new Wanderers(root, world);
        group.accepted(List.of(alice), 0L);
        List<CitizenActivity> actions = new ArrayList<>();
        group.goal(alice, 0L, null, index, recording(actions, true));
        group.goal(alice, 2_000L, null, index, recording(actions, false));
        group.goal(alice, 3_000L, null, index, recording(actions, true));
        group.goal(alice, 5_000L, null, index, recording(actions, true));
        assertEquals(List.of(CitizenActivity.LOOT, CitizenActivity.EAT,
                CitizenActivity.EAT, CitizenActivity.DRINK), actions);
        assertEquals(GoalWorld.SUPPLY_FOOD, world.containerMask(2, 0, 0));
    }

    @Test
    void groupRestRotatesTheLookoutAndNearbyDangerEndsTheStop() {
        CommentedConfigurationNode root = config(node -> {
            node.node("intervalSeconds").raw(1);
            node.node("restIntervalSeconds").raw(2);
            node.node("restDurationSeconds").raw(1);
        });
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        Citizen bob = citizen(BOB, "Bob", 2.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        index.put(bob);
        Wanderers group = new Wanderers(root, new FakeGoalWorld());
        group.accepted(List.of(alice, bob), 0L);
        List<CitizenActivity> first = new ArrayList<>();
        List<CitizenActivity> second = new ArrayList<>();
        group.goal(alice, 0L, null, index, null);
        group.goal(alice, 2_000L, null, index, recording(first, true));
        group.goal(bob, 2_000L, null, index, recording(second, true));
        assertTrue(first.isEmpty());
        assertEquals(List.of(CitizenActivity.SIT), second);
        assertTrue(group.facing(ALICE).x() < alice.x());
        group.goal(alice, 4_000L, null, index, recording(first, true));
        group.goal(bob, 4_000L, null, index, recording(second, true));
        assertEquals(List.of(CitizenActivity.SIT), first);
        assertEquals(1, second.size());
        assertTrue(group.facing(BOB).x() > bob.x());
        group.danger(BOB, 3, 0, 4_100L);
        assertEquals(new SurvivalGoals.Facing(3.5f, 0.5f), group.warning(alice, 4_200L));
        assertNull(group.warning(alice.at(14.5f, 0.5f, 0, 0f), 4_200L));
        assertNull(group.warning(alice, 6_100L));
        group.goal(bob, 4_300L, null, index, recording(second, true));
        assertNull(group.facing(BOB));
    }

    @Test
    void companionUsesDistinctFlankAndLosingItDoesNotInvalidateTheScoutRoute() {
        CommentedConfigurationNode root = config(node -> node.node("scanBudget").raw(289));
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        Citizen bob = citizen(BOB, "Bob", 0.5f, 1.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        index.put(bob);
        FakeGoalWorld world = new FakeGoalWorld().walkableExterior(6, 0, 0);
        Wanderers group = new Wanderers(root, world);
        group.accepted(List.of(alice, bob), 0L);
        Routines.Target scout = group.goal(alice, 0L, null, index, null);
        assertEquals(new Routines.Target(6, 0, false), scout);
        world.walkableExterior(6, -2, 0).walkableExterior(6, 2, 0);
        Routines.Target flank = group.goal(bob, 100L, null, index, null);
        assertEquals(new Routines.Target(6, -2, false), flank);
        group.routeFailed(BOB, flank, 200L);
        assertEquals(scout, group.goal(alice, 300L, null, index, null));
        assertEquals(new Routines.Target(6, 2, false), group.goal(bob, 300L, null, index, null));
    }

    @Test
    void namedCitizenExploresWithoutSpawningOrJoiningTemporaryPopulation() {
        CommentedConfigurationNode root = config(survival -> survival.node("scanBudget").raw(289));
        root.node("population", "enabled").raw(false);
        root.node("autonomy", "enabled").raw(true);
        root.node("autonomy", "freeRoam").raw(List.of(" aLiCe "));
        FakeGoalWorld world = new FakeGoalWorld().walkableExterior(5, 0, 0);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        Citizen bob = citizen(BOB, "Bob", 0.5f, 1.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        index.put(bob);
        Autonomy autonomy = new Autonomy(root, new RoutineRegistry(), true, new Wanderers(root, world));
        assertTrue(Autonomy.create(root, new RoutineRegistry()).usesSurvival(alice));
        assertFalse(autonomy.populationEnabled());
        assertNull(autonomy.goal(bob, 1_000L, null, index, null));
        Routines.Target target = autonomy.goal(alice, 1_000L, null, index, null);
        assertEquals(new Routines.Target(5, 0, false), target);
        assertFalse(autonomy.temporary(ALICE));
        assertTrue(autonomy.members(ALICE).isEmpty());
        autonomy.trackGroupRoute(ALICE, target);
        autonomy.groupRouteFailed(ALICE, 1_100L);
        assertNull(autonomy.goal(alice, 1_200L, null, index, null));
        autonomy.forget(ALICE);
        assertEquals(target, autonomy.goal(alice, 1_300L, null, index, null));
    }

    @Test
    void freeRoamDoesNotEnableStoredCitizensWhenEitherGateIsDisabled() {
        CommentedConfigurationNode root = config(survival -> { });
        root.node("autonomy", "freeRoam").raw(List.of("Alice"));
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        assertFalse(Autonomy.create(root, new RoutineRegistry()).usesSurvival(alice));
        root.node("autonomy", "enabled").raw(true);
        root.node("population", "survival", "enabled").raw(false);
        assertFalse(Autonomy.create(root, new RoutineRegistry()).usesSurvival(alice));
    }

    @Test
    void failedExteriorRouteExpiresAndLateFailurePreservesReplacementInRain() {
        CommentedConfigurationNode root = config(survival -> {
            survival.node("intervalSeconds").raw(1);
            survival.node("scanBudget").raw(289);
        });
        FakeGoalWorld world = new FakeGoalWorld().walkableExterior(10618, 10259, 0);
        Citizen alice = citizen(ALICE, "Wanderer1", 10620.5f, 10251.5f, 0);
        Citizen bob = citizen(BOB, "Wanderer2", 10621.5f, 10251.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        index.put(bob);
        Autonomy autonomy = new Autonomy(root, new RoutineRegistry(), false, new Wanderers(root, world));
        autonomy.accepted(List.of(alice, bob), 0L);
        Routines.Target first = autonomy.goal(alice, 1_000L, null, index, null);
        assertEquals(new Routines.Target(10618, 10259, false), first);
        autonomy.trackGroupRoute(ALICE, first);
        autonomy.trackGroupRoute(BOB, first);
        autonomy.groupRouteFailed(ALICE, 1_100L);
        world.rain(true).walkableExterior(10623, 10251, 0);
        assertNull(autonomy.goal(alice, 1_500L, null, index, null));
        Routines.Target next = autonomy.goal(alice, 2_000L, null, index, null);
        assertEquals(new Routines.Target(10623, 10251, false), next);
        autonomy.groupRouteFailed(BOB, 2_100L);
        assertEquals(next, autonomy.goal(bob, 2_200L, null, index, null));
        autonomy.trackGroupRoute(ALICE, next);
        autonomy.groupRouteFailed(ALICE, 3_000L);
        assertNull(autonomy.goal(bob, 3_100L, null, index, null));
        assertEquals(first, autonomy.goal(bob, 6_100L, null, index, null));
    }

    @Test
    void rejectedInspectionRetriesDuringWalkCooldownWithNoFreePaths() {
        CommentedConfigurationNode root = config(survival -> survival.node("intervalSeconds").raw(1));
        FakeGoalWorld world = new FakeGoalWorld().interiorFloor(2, 0, 0, 1L)
                .container(3, 0, 0, 1L, GoalWorld.SUPPLY_WATER);
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Autonomy autonomy = new Autonomy(root, new RoutineRegistry(), false, new Wanderers(root, world));
        autonomy.accepted(List.of(alice), 0L);
        Personalities.Profile profile = profile("citizens:quiet", 4, 0.0, 5_000L);
        assertNotNull(autonomy.goal(alice, 1_000L, profile, index, null));
        Citizen arrived = alice.at(2.5f, 0.5f, 0, 0f);
        index.put(arrived);
        List<CitizenActivity> attempts = new ArrayList<>();
        assertNull(autonomy.goal(arrived, 1_200L, profile, index, recording(attempts, false), false));
        assertNull(autonomy.goal(arrived, 1_500L, profile, index, recording(attempts, true), false));
        assertNull(autonomy.goal(arrived, 2_500L, profile, index, recording(attempts, true), true));
        assertEquals(List.of(CitizenActivity.LOOT, CitizenActivity.LOOT), attempts);
    }

    @Test
    void rejectedSitRetriesUntilTheRestAnimationStarts() {
        CommentedConfigurationNode root = config(survival -> {
            survival.node("intervalSeconds").raw(1);
            survival.node("restIntervalSeconds").raw(1);
        });
        Citizen alice = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(alice);
        Wanderers wanderers = new Wanderers(root, new FakeGoalWorld());
        wanderers.accepted(List.of(alice), 0L);
        List<CitizenActivity> attempts = new ArrayList<>();
        wanderers.goal(alice, 0L, null, index, null);
        wanderers.goal(alice, 1_000L, null, index, recording(attempts, false));
        wanderers.goal(alice, 1_500L, null, index, recording(attempts, true));
        wanderers.goal(alice, 2_000L, null, index, recording(attempts, true));
        assertEquals(List.of(CitizenActivity.SIT, CitizenActivity.SIT), attempts);
    }

    @Test
    void inspectsEvidenceOnceAndChecksNearbyRoomsWithoutTakingSupplies() {
        FakeGoalWorld world = new FakeGoalWorld().walkableExterior(1, 0, 0).clueAt(2, 0, 0);
        addRoom(world, 4, 0, 2, 2, 9);
        world.interiorFloor(1, 2, 0, 11).container(2, 2, 0, 11, GoalWorld.SUPPLY_FOOD);
        SurvivalOptions options = SurvivalOptions.parse(config(node -> {
            node.node("intervalSeconds").raw(1);
            node.node("scanBudget").raw(289);
        }));
        SurvivalGoals goals = new SurvivalGoals(options, world);
        SurvivalGoals.GroupState state = new SurvivalGoals.GroupState();
        Citizen first = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        List<CitizenActivity> actions = new ArrayList<>();
        assertEquals(new Routines.Target(2, 0, true), goals.goal(state, List.of(ALICE), first,
                0L, null, index, recording(actions, true)));
        Citizen arrived = first.at(1.5f, 0.5f, 0, 0f);
        assertNull(goals.goal(state, List.of(ALICE), arrived, 500L, null, index, recording(actions, true)));
        assertEquals(new SurvivalGoals.Facing(2.5f, 0.5f), state.facing(ALICE));
        Routines.Target room = goals.goal(state, List.of(ALICE), arrived, 1_000L, null, index, null);
        assertNotNull(room);
        assertEquals(9L, world.roomKey(room.x(), room.y(), 0));
        Citizen inside = first.at(room.x() + 0.5f, room.y() + 0.5f, 0, 0f);
        assertNull(goals.goal(state, List.of(ALICE), inside, 1_500L, null, index, recording(actions, true)));
        assertTrue(actions.isEmpty());
        assertEquals(new Routines.Target(2, 2, true),
                goals.goal(state, List.of(ALICE), inside, 2_000L, null, index, null));
    }

    @Test
    void coldOverridesCuriosityAndTheSecondSurvivorCoversTheEntryForALimitedTime() {
        FakeGoalWorld world = new FakeGoalWorld().cold(true).walkableExterior(1, 0, 0).clueAt(2, 0, 0);
        addRoom(world, 3, 0, 2, 2, 9);
        Wanderers group = new Wanderers(config(node -> node.node("scanBudget").raw(289)), world);
        Citizen first = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        Citizen second = citizen(BOB, "Bob", 1.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(first);
        index.put(second);
        group.accepted(List.of(first, second), 0L);
        Routines.Target entry = group.goal(first, 0L, null, index, null);
        assertNotNull(entry);
        assertEquals(9L, world.roomKey(entry.x(), entry.y(), 0));
        assertNull(group.goal(second, 100L, null, index, null));
        assertNotNull(group.facing(BOB));
        assertEquals(entry, group.goal(second, 4_100L, null, index, null));
    }

    @Test
    void exhaustionDoesNotCancelEscapeInRainAndTheGroupRecoversWhenSafe() {
        FakeGoalWorld world = new FakeGoalWorld().rain(true).walkableExterior(4, 0, 0);
        Wanderers group = new Wanderers(config(node -> {
            node.node("intervalSeconds").raw(1);
            node.node("scanBudget").raw(289);
        }), world);
        Citizen first = citizen(ALICE, "Alice", 0.5f, 0.5f, 0);
        CitizenIndex index = new CitizenIndex();
        index.put(first);
        group.accepted(List.of(first), 0L);
        List<CitizenActivity> actions = new ArrayList<>();
        Routines.Target escape = group.goal(first, 0L, null, index, null);
        assertNotNull(escape);
        group.running(ALICE, 100L, true);
        assertEquals(escape, group.goal(first, 500L, null, index, recording(actions, true)));
        assertEquals(escape, group.goal(first, 1_000L, null, index, recording(actions, true)));
        assertTrue(actions.isEmpty());
        world.rain(false);
        assertNull(group.goal(first, 2_000L, null, index, recording(actions, true)));
        assertEquals(List.of(CitizenActivity.SIT), actions);
    }

    private static CommentedConfigurationNode config(Consumer<ConfigurationNode> customizer) {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("population").node("enabled").raw(true);
        ConfigurationNode survival = root.node("population").node("survival");
        survival.node("restIntervalSeconds").raw(3600);
        survival.node("needIntervalSeconds").raw(3600);
        survival.node("socialChance").raw(0.0);
        customizer.accept(survival);
        return root;
    }

    private static Predicate<CitizenActivity> recording(List<CitizenActivity> started,
                                                        boolean accepted) {
        return activity -> {
            started.add(activity);
            return accepted;
        };
    }

    private static void addRoom(FakeGoalWorld world, int startX, int startY, int width,
                                int height, long room) {
        for (int x = startX; x < startX + width; x++) {
            for (int y = startY; y < startY + height; y++) {
                world.interiorFloor(x, y, 0, room);
            }
        }
    }

    private static void addRoomWithout(FakeGoalWorld world, int startX, int startY, int width,
                                       int height, long room, int skipX, int skipY) {
        for (int x = startX; x < startX + width; x++) {
            for (int y = startY; y < startY + height; y++) {
                if (x == skipX && y == skipY) {
                    continue;
                }
                world.interiorFloor(x, y, 0, room);
            }
        }
    }

    private static int[] interiorEntry(FakeGoalWorld world, int markerX, int markerY) {
        for (int[] direction : CARDINAL) {
            int x = markerX + direction[0];
            int y = markerY + direction[1];
            if (world.interior(x, y, 0) && world.walkable(x, y, 0)
                    && world.routeAccessible(x, y, markerX, markerY, 0)) {
                return new int[]{x, y};
            }
        }
        return null;
    }

    private static Citizen citizen(UUID id, String name, float x, float y, int z) {
        return new Citizen(id, name, false, List.of(), "", x, y, z, 0f, Gait.WALK);
    }

    private static Personalities.Profile profile(String id, int socialRadius, double socialChance,
                                                  long socialCooldownMillis) {
        return new Personalities.Profile(id, 10, null, null, 8_000L, socialRadius, socialChance,
                socialCooldownMillis, Personalities.Reaction.IGNORE, 4, 6, 5_000L, null);
    }

    private static boolean isSocialGesture(CitizenActivity activity) {
        return activity == CitizenActivity.WAVE || activity == CitizenActivity.NOD
                || activity == CitizenActivity.THUMBS_UP || activity == CitizenActivity.THANK
                || activity == CitizenActivity.WAVE_BYE;
    }
}
