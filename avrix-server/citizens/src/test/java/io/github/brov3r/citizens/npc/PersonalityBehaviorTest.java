package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersonalityBehaviorTest {

    @Test
    void disabledFeaturesPerformNoScanRandomOrStateWork() {
        PersonalityBehavior behavior = new PersonalityBehavior();
        UUID id = uuid(1);
        Citizen citizen = citizen(id, 2.5f, 2.5f, 0);
        Personalities.Profile disabled = profile(Personalities.Reaction.IGNORE,
                4, 3, 2000L, 4, 0.0, 5000L, 1000L);
        AtomicInteger observations = new AtomicInteger();
        AtomicInteger rolls = new AtomicInteger();
        AtomicInteger plans = new AtomicInteger();
        PersonalityBehavior.Observer<String> observer = (npc, prof, threats, social) -> {
            observations.incrementAndGet();
            return new LocalPerception.Sighting<>(
                    new LocalPerception.Threat(0.5f, 2.5f), "bob", 2.5f, 2.5f, 0f, false);
        };
        PersonalityBehavior.Visibility visibility = (fx, fy, fz, tx, ty, tz) -> true;
        PersonalityBehavior.RandomSource random = () -> {
            rolls.incrementAndGet();
            return 0.0;
        };
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) -> {
            plans.incrementAndGet();
            return new Routines.Target(5, 2);
        };

        PersonalityBehavior.Outcome<String> idle = behavior.evaluate(citizen, disabled,
                1000L, false, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> moving = behavior.evaluate(citizen, disabled,
                2000L, true, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> fleeing = behavior.evaluate(citizen, disabled,
                3000L, false, true, observer, visibility, random, planner);

        assertNoop(idle);
        assertNoop(moving);
        assertNoop(fleeing);
        assertEquals(0, observations.get());
        assertEquals(0, rolls.get());
        assertEquals(0, plans.get());
        assertSame(PersonalityBehavior.Decision.NONE,
                behavior.decide(citizen, disabled, 4000L, false, false));
        assertEquals(0, observations.get());
        assertEquals(0, rolls.get());
    }

    @Test
    void movingAndFleeingStatesSuppressDisabledOrRestartingBehavior() {
        PersonalityBehavior behavior = new PersonalityBehavior();
        UUID id = uuid(2);
        Citizen citizen = citizen(id, 2.5f, 2.5f, 0);
        Personalities.Profile socialOnly = profile(Personalities.Reaction.IGNORE,
                0, 3, 2000L, 4, 1.0, 5000L, 1000L);
        Personalities.Profile danger = profile(Personalities.Reaction.FLEE,
                4, 3, 2000L, 0, 0.0, 5000L, 1000L);
        AtomicInteger observations = new AtomicInteger();
        PersonalityBehavior.Observer<String> observer = (npc, prof, threats, social) -> {
            observations.incrementAndGet();
            return new LocalPerception.Sighting<>(
                    new LocalPerception.Threat(0.5f, 2.5f), "bob", 2.5f, 2.5f, 0f, false);
        };
        PersonalityBehavior.Visibility visibility = (fx, fy, fz, tx, ty, tz) -> true;
        PersonalityBehavior.RandomSource random = () -> 0.0;
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) ->
                new Routines.Target(5, 2);

        PersonalityBehavior.Outcome<String> movingSocial = behavior.evaluate(citizen,
                socialOnly, 1000L, true, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> fleeing = behavior.evaluate(citizen,
                danger, 2000L, false, true, observer, visibility, random, planner);

        assertNoop(movingSocial);
        assertNoop(fleeing);
        assertEquals(0, observations.get());
    }

    @Test
    void localScansUseFixedOneSecondIntervalIndependentOfWander() {
        PersonalityBehavior behavior = new PersonalityBehavior();
        UUID id = uuid(3);
        Citizen citizen = citizen(id, 2.5f, 2.5f, 0);
        Personalities.Profile slowDanger = profile(Personalities.Reaction.FLEE,
                4, 3, 2000L, 4, 0.0, 5000L, 30_000L);
        AtomicInteger observations = new AtomicInteger();
        PersonalityBehavior.Observer<String> observer = (npc, prof, threats, social) -> {
            observations.incrementAndGet();
            return LocalPerception.Sighting.empty();
        };
        PersonalityBehavior.Visibility visibility = (fx, fy, fz, tx, ty, tz) -> true;
        PersonalityBehavior.RandomSource random = () -> 0.0;
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) -> null;

        behavior.evaluate(citizen, slowDanger, 0L, false, false,
                observer, visibility, random, planner);
        behavior.evaluate(citizen, slowDanger, 999L, false, false,
                observer, visibility, random, planner);
        assertEquals(1, observations.get());
        behavior.evaluate(citizen, slowDanger, 1000L, false, false,
                observer, visibility, random, planner);
        assertEquals(2, observations.get());
        behavior.evaluate(citizen, slowDanger, 1999L, false, false,
                observer, visibility, random, planner);
        assertEquals(2, observations.get());
        behavior.evaluate(citizen, slowDanger, 2000L, false, false,
                observer, visibility, random, planner);
        assertEquals(3, observations.get());

        behavior.forget(id);
        Personalities.Profile shortWander = profile(Personalities.Reaction.IGNORE,
                0, 3, 2000L, 4, 1.0, 5000L, 250L);
        behavior.evaluate(citizen, shortWander, 0L, false, false,
                observer, visibility, random, planner);
        behavior.evaluate(citizen, shortWander, 999L, false, false,
                observer, visibility, random, planner);
        assertEquals(4, observations.get());
        behavior.evaluate(citizen, shortWander, 1000L, false, false,
                observer, visibility, random, planner);
        assertEquals(5, observations.get());
    }

    @Test
    void socialChanceCooldownAndPriorityAreDeterministic() {
        PersonalityBehavior behavior = new PersonalityBehavior();
        UUID id = uuid(4);
        Citizen citizen = citizen(id, 2.5f, 2.5f, 0);
        Personalities.Profile profile = profile(Personalities.Reaction.IGNORE,
                0, 3, 2000L, 4, 0.5, 5000L, 1000L);
        AtomicInteger observations = new AtomicInteger();
        PersonalityBehavior.Observer<String> observer = (npc, prof, threats, social) -> {
            observations.incrementAndGet();
            return socialSighting("bob");
        };
        AtomicInteger calls = new AtomicInteger();
        PersonalityBehavior.RandomSource random = () -> calls.getAndIncrement() == 0
                ? 0.5 : 0.49;
        PersonalityBehavior.Visibility visibility = (fx, fy, fz, tx, ty, tz) -> true;
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) -> null;

        PersonalityBehavior.Outcome<String> first = behavior.evaluate(citizen, profile,
                0L, false, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> throttled = behavior.evaluate(citizen, profile,
                500L, false, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> second = behavior.evaluate(citizen, profile,
                1000L, false, false, observer, visibility, random, planner);

        assertNoop(first);
        assertNoop(throttled);
        assertEquals("bob", second.greet());
        assertEquals(2, observations.get());
        assertEquals(2, calls.get());

        behavior.greeted(id, 1000L, profile);
        PersonalityBehavior.Outcome<String> coolingDown = behavior.evaluate(citizen, profile,
                2000L, false, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> stillCooling = behavior.evaluate(citizen, profile,
                5000L, false, false, observer, visibility, random, planner);
        assertNoop(coolingDown);
        assertNoop(stillCooling);
        assertEquals(2, observations.get());
        assertEquals(2, calls.get());

        PersonalityBehavior.Outcome<String> ready = behavior.evaluate(citizen, profile,
                6000L, false, false, observer, visibility, random, planner);
        assertEquals("bob", ready.greet());
        assertEquals(3, observations.get());
        assertEquals(3, calls.get());
    }

    @Test
    void socialCooldownSkipsPlayerScanAndDoesNotDelayNextEligibleAttempt() {
        PersonalityBehavior behavior = new PersonalityBehavior();
        UUID id = uuid(10);
        Citizen citizen = citizen(id, 2.5f, 2.5f, 0);
        Personalities.Profile profile = profile(Personalities.Reaction.IGNORE,
                0, 3, 2000L, 4, 1.0, 5000L, 30_000L);
        AtomicInteger observations = new AtomicInteger();
        AtomicInteger playerScans = new AtomicInteger();
        PersonalityBehavior.Observer<String> observer = (npc, prof, threats, social) -> {
            observations.incrementAndGet();
            if (social) {
                playerScans.incrementAndGet();
            }
            return socialSighting("bob");
        };
        PersonalityBehavior.Visibility visibility = (fx, fy, fz, tx, ty, tz) -> true;
        PersonalityBehavior.RandomSource random = () -> 0.0;
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) -> null;

        PersonalityBehavior.Outcome<String> first = behavior.evaluate(citizen, profile,
                0L, false, false, observer, visibility, random, planner);
        assertEquals("bob", first.greet());
        assertEquals(1, observations.get());
        assertEquals(1, playerScans.get());
        behavior.greeted(id, 0L, profile);

        PersonalityBehavior.Outcome<String> cooling = behavior.evaluate(citizen, profile,
                4999L, false, false, observer, visibility, random, planner);
        assertNoop(cooling);
        assertEquals(1, observations.get());
        assertEquals(1, playerScans.get());

        PersonalityBehavior.Outcome<String> next = behavior.evaluate(citizen, profile,
                5000L, false, false, observer, visibility, random, planner);
        assertEquals("bob", next.greet());
        assertEquals(2, observations.get());
        assertEquals(2, playerScans.get());

        UUID dangerId = uuid(11);
        Citizen dangerCitizen = citizen(dangerId, 2.5f, 2.5f, 0);
        Personalities.Profile dangerProfile = profile(Personalities.Reaction.PAUSE,
                4, 3, 2000L, 4, 1.0, 5000L, 30_000L);
        boolean[] flags = new boolean[2];
        AtomicInteger dangerObservations = new AtomicInteger();
        PersonalityBehavior.Observer<String> dangerObserver = (npc, prof, threats, social) -> {
            dangerObservations.incrementAndGet();
            flags[0] = threats;
            flags[1] = social;
            return LocalPerception.Sighting.empty();
        };
        behavior.greeted(dangerId, 0L, dangerProfile);

        PersonalityBehavior.Outcome<String> dangerOnly = behavior.evaluate(dangerCitizen,
                dangerProfile, 0L, false, false, dangerObserver, visibility, random, planner);
        assertNoop(dangerOnly);
        assertEquals(1, dangerObservations.get());
        assertTrue(flags[0]);
        assertFalse(flags[1]);

        PersonalityBehavior.Outcome<String> eligible = behavior.evaluate(dangerCitizen,
                dangerProfile, 5000L, false, false, dangerObserver, visibility, random, planner);
        assertNoop(eligible);
        assertEquals(2, dangerObservations.get());
        assertTrue(flags[0]);
        assertTrue(flags[1]);
    }

    @Test
    void greetingRequiresVisibilityAndRejectsOverflowWithoutRolling() {
        PersonalityBehavior behavior = new PersonalityBehavior();
        UUID id = uuid(5);
        Citizen citizen = citizen(id, 2.5f, 2.5f, 0);
        Personalities.Profile profile = profile(Personalities.Reaction.IGNORE,
                0, 3, 2000L, 4, 0.5, 5000L, 1000L);
        AtomicInteger observations = new AtomicInteger();
        PersonalityBehavior.Observer<String> observer = (npc, prof, threats, social) -> {
            int call = observations.getAndIncrement();
            if (call == 1) {
                return new LocalPerception.Sighting<>(null, "bob",
                        2.5f, 2.5f, 0f, true);
            }
            return socialSighting("bob");
        };
        AtomicInteger calls = new AtomicInteger();
        PersonalityBehavior.RandomSource random = () -> {
            calls.incrementAndGet();
            return 0.0;
        };
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) -> null;

        PersonalityBehavior.Outcome<String> blocked = behavior.evaluate(citizen, profile,
                0L, false, false, observer,
                (fx, fy, fz, tx, ty, tz) -> false, random, planner);
        PersonalityBehavior.Outcome<String> overflow = behavior.evaluate(citizen, profile,
                1000L, false, false, observer,
                (fx, fy, fz, tx, ty, tz) -> true, random, planner);
        PersonalityBehavior.Outcome<String> greeting = behavior.evaluate(citizen, profile,
                2000L, false, false, observer,
                (fx, fy, fz, tx, ty, tz) -> true, random, planner);

        assertNoop(blocked);
        assertNoop(overflow);
        assertEquals("bob", greeting.greet());
        assertEquals(1, calls.get());
        assertEquals(3, observations.get());
    }

    @Test
    void threatBeatsGreetingAndDangerReactionControlsOutcome() {
        PersonalityBehavior behavior = new PersonalityBehavior();
        UUID id = uuid(6);
        Citizen citizen = citizen(id, 2.5f, 2.5f, 0);
        PersonalityBehavior.Observer<String> observer = (npc, prof, threats, social) ->
                new LocalPerception.Sighting<>(
                        new LocalPerception.Threat(0.5f, 2.5f), "bob",
                        2.5f, 2.5f, 0f, false);
        PersonalityBehavior.Visibility visibility = (fx, fy, fz, tx, ty, tz) -> true;
        PersonalityBehavior.RandomSource random = () -> 0.0;

        Personalities.Profile flee = profile(Personalities.Reaction.FLEE,
                4, 3, 2000L, 4, 1.0, 5000L, 1000L);
        PersonalityBehavior.EscapePlanner escapePlanner = (npc, threat, distance) ->
                distance == 3 ? new Routines.Target(5, 2) : null;
        PersonalityBehavior.Outcome<String> escape = behavior.evaluate(citizen, flee,
                0L, true, false, observer, visibility, random, escapePlanner);
        assertNotNull(escape.escape());
        assertEquals(5, escape.escape().x());
        assertEquals(2, escape.escape().y());
        assertNull(escape.greet());
        assertFalse(escape.pause());

        behavior.forget(id);
        Personalities.Profile pause = profile(Personalities.Reaction.PAUSE,
                4, 3, 2000L, 4, 1.0, 5000L, 1000L);
        AtomicInteger plans = new AtomicInteger();
        PersonalityBehavior.EscapePlanner forbiddenPlanner = (npc, threat, distance) -> {
            plans.incrementAndGet();
            return new Routines.Target(5, 2);
        };
        PersonalityBehavior.Outcome<String> paused = behavior.evaluate(citizen, pause,
                0L, false, false, observer, visibility, random, forbiddenPlanner);
        assertTrue(paused.pause());
        assertNull(paused.escape());
        assertNull(paused.greet());
        assertEquals(0, plans.get());

        behavior.forget(id);
        PersonalityBehavior.Outcome<String> fallbackPause = behavior.evaluate(citizen, flee,
                0L, false, false, observer, visibility, random,
                (npc, threat, distance) -> null);
        assertTrue(fallbackPause.pause());
        assertNull(fallbackPause.greet());
    }

    @Test
    void escapeAttemptStartsDangerCooldownWithoutInterruptingFleeing() {
        PersonalityBehavior behavior = new PersonalityBehavior();
        UUID id = uuid(12);
        Citizen citizen = citizen(id, 2.5f, 2.5f, 0);
        Personalities.Profile flee = profile(Personalities.Reaction.FLEE,
                4, 3, 2000L, 0, 0.0, 5000L, 30_000L);
        AtomicInteger observations = new AtomicInteger();
        PersonalityBehavior.Observer<String> observer = (npc, prof, threats, social) -> {
            observations.incrementAndGet();
            return new LocalPerception.Sighting<>(
                    new LocalPerception.Threat(0.5f, 2.5f), null,
                    0f, 0f, 0f, false);
        };
        PersonalityBehavior.Visibility visibility = (fx, fy, fz, tx, ty, tz) -> true;
        PersonalityBehavior.RandomSource random = () -> 0.0;
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) ->
                new Routines.Target(5, 2);

        PersonalityBehavior.Outcome<String> escape = behavior.evaluate(citizen, flee,
                1000L, false, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> alreadyFleeing = behavior.evaluate(citizen, flee,
                1500L, false, true, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> cooling = behavior.evaluate(citizen, flee,
                1500L, false, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> stillCooling = behavior.evaluate(citizen, flee,
                2999L, false, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> reevaluated = behavior.evaluate(citizen, flee,
                3000L, false, false, observer, visibility, random, planner);

        assertNotNull(escape.escape());
        assertFalse(escape.pause());
        assertNoop(alreadyFleeing);
        assertTrue(cooling.pause());
        assertNull(cooling.escape());
        assertTrue(stillCooling.pause());
        assertNotNull(reevaluated.escape());
        assertFalse(reevaluated.pause());
        assertEquals(2, observations.get());
    }

    @Test
    void dangerPauseBlocksOrdinaryDecisionsAndReevaluatesAfterExpiry() {
        PersonalityBehavior behavior = new PersonalityBehavior();
        UUID id = uuid(7);
        Citizen citizen = citizen(id, 2.5f, 2.5f, 0);
        Personalities.Profile profile = profile(Personalities.Reaction.PAUSE,
                4, 3, 200L, 4, 1.0, 5000L, 1000L);
        AtomicInteger observations = new AtomicInteger();
        PersonalityBehavior.Observer<String> observer = (npc, prof, threats, social) -> {
            int call = observations.getAndIncrement();
            if (call == 0) {
                return new LocalPerception.Sighting<>(
                        new LocalPerception.Threat(0.5f, 2.5f), "bob",
                        2.5f, 2.5f, 0f, false);
            }
            return LocalPerception.Sighting.empty();
        };
        PersonalityBehavior.Visibility visibility = (fx, fy, fz, tx, ty, tz) -> true;
        PersonalityBehavior.RandomSource random = () -> 0.0;
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) -> null;

        PersonalityBehavior.Outcome<String> paused = behavior.evaluate(citizen, profile,
                1000L, false, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> during = behavior.evaluate(citizen, profile,
                1199L, false, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> expired = behavior.evaluate(citizen, profile,
                1200L, false, false, observer, visibility, random, planner);

        assertTrue(paused.pause());
        assertTrue(during.pause());
        assertNoop(expired);
        assertEquals(2, observations.get());
    }

    @Test
    void forgetClearsSearchAndPauseDeadlines() {
        PersonalityBehavior behavior = new PersonalityBehavior();
        UUID id = uuid(8);
        Citizen citizen = citizen(id, 2.5f, 2.5f, 0);
        Personalities.Profile flee = profile(Personalities.Reaction.FLEE,
                4, 3, 2000L, 0, 0.0, 5000L, 1000L);
        AtomicInteger observations = new AtomicInteger();
        PersonalityBehavior.Observer<String> observer = (npc, prof, threats, social) -> {
            observations.incrementAndGet();
            return new LocalPerception.Sighting<>(
                    new LocalPerception.Threat(0.5f, 2.5f), null,
                    0f, 0f, 0f, false);
        };
        PersonalityBehavior.Visibility visibility = (fx, fy, fz, tx, ty, tz) -> true;
        PersonalityBehavior.RandomSource random = () -> 0.0;
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) ->
                new Routines.Target(5, 2);

        PersonalityBehavior.Outcome<String> first = behavior.evaluate(citizen, flee,
                1000L, false, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> fleeing = behavior.evaluate(citizen, flee,
                1500L, false, true, observer, visibility, random, planner);
        assertNotNull(first.escape());
        assertNoop(fleeing);
        assertEquals(1, observations.get());
        behavior.forget(id);
        PersonalityBehavior.Outcome<String> afterForget = behavior.evaluate(citizen, flee,
                1500L, false, false, observer, visibility, random, planner);
        assertNotNull(afterForget.escape());
        assertEquals(2, observations.get());

        behavior.forget(id);
        Personalities.Profile pause = profile(Personalities.Reaction.PAUSE,
                4, 3, 2000L, 0, 0.0, 5000L, 1000L);
        PersonalityBehavior.Outcome<String> paused = behavior.evaluate(citizen, pause,
                1000L, false, false, observer, visibility, random, planner);
        PersonalityBehavior.Outcome<String> stillPaused = behavior.evaluate(citizen, pause,
                1500L, false, false, observer, visibility, random, planner);
        behavior.forget(id);
        PersonalityBehavior.Outcome<String> reevaluated = behavior.evaluate(citizen, pause,
                1500L, false, false, observer, visibility, random, planner);

        assertTrue(paused.pause());
        assertTrue(stillPaused.pause());
        assertTrue(reevaluated.pause());
        assertEquals(4, observations.get());
        behavior.forget(null);
        behavior.forget(id);
        behavior.forget(id);
    }

    @Test
    void headlessPerceptionAndEscapeGatingReturnEmptyWithoutWorld() {
        Citizen citizen = citizen(uuid(9), 2.5f, 2.5f, 0);
        Personalities.Profile profile = profile(Personalities.Reaction.FLEE,
                4, 3, 2000L, 4, 0.5, 5000L, 1000L);

        LocalPerception.Sighting<?> sighting = LocalPerception.sense(
                citizen, profile, true, true);

        assertNull(sighting.threat());
        assertNull(sighting.social());
        assertFalse(sighting.overflow());
        assertNull(LocalPerception.escape(citizen,
                new LocalPerception.Threat(0.5f, 2.5f), 3));
        assertNull(LocalPerception.escapeTarget(Float.NaN, 2.5f, 0,
                0.5f, 2.5f, 3, (x, y, z) -> true));
    }

    @Test
    void escapeGeometryRejectsBlockedOrAdjacentEndpointTargets() {
        LocalPerception.Threat threat = new LocalPerception.Threat(0.5f, 2.5f);
        AtomicInteger floorChecks = new AtomicInteger();
        LocalPerception.TileWalkability open = (x, y, z) -> {
            assertEquals(2, z);
            floorChecks.incrementAndGet();
            return true;
        };

        Routines.Target primary = LocalPerception.escapeTarget(2.5f, 2.5f, 2,
                0.5f, 2.5f, 3, open);
        assertNotNull(primary);
        assertEquals(5, primary.x());
        assertEquals(2, primary.y());
        assertTrue(floorChecks.get() > 0);

        Routines.Target alternate = LocalPerception.escapeTarget(2.5f, 2.5f, 2,
                0.5f, 2.5f, 3, (x, y, z) -> !(x == 5 && y == 2));
        assertNotNull(alternate);
        assertEquals(4, alternate.x());
        assertEquals(4, alternate.y());

        Routines.Target adjacentOnly = LocalPerception.escapeTarget(2.5f, 2.5f, 2,
                0.5f, 2.5f, 1, (x, y, z) -> x == 3 && y == 2);
        assertNull(adjacentOnly);
        assertNull(LocalPerception.escapeTarget(2.5f, 2.5f, 2,
                0.5f, 2.5f, 3, (x, y, z) -> false));
        assertNull(LocalPerception.escapeTarget(2.5f, 2.5f, 2,
                threat.x(), threat.y(), 3, null));
    }

    private static void assertNoop(PersonalityBehavior.Outcome<?> outcome) {
        assertNull(outcome.escape());
        assertNull(outcome.greet());
        assertFalse(outcome.pause());
    }

    private static LocalPerception.Sighting<String> socialSighting(String token) {
        return new LocalPerception.Sighting<>(null, token, 2.5f, 2.5f, 0f, false);
    }

    private static Personalities.Profile profile(Personalities.Reaction reaction,
            int dangerRadius, int fleeDistance, long dangerCooldownMillis,
            int socialRadius, double socialChance, long socialCooldownMillis,
            long wanderIntervalMillis) {
        return new Personalities.Profile("worker", 1, "Hello", Gait.WALK,
                wanderIntervalMillis, socialRadius, socialChance, socialCooldownMillis,
                reaction, dangerRadius, fleeDistance, dangerCooldownMillis, null);
    }

    private static Citizen citizen(UUID id, float x, float y, int z) {
        return new Citizen(id, "Alice", false, List.of(), "", x, y, z, 0f,
                Gait.WALK, false, false, Citizen.MAX_HEALTH, List.of());
    }

    private static UUID uuid(int suffix) {
        return UUID.fromString("00000000-0000-0000-0000-" + String.format("%012d", suffix));
    }
}
