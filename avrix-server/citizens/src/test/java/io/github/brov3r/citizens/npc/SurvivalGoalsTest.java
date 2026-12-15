package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.CitizenActivity;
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
