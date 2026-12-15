package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoPlayer;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersonalitySurvivalBehaviorTest {

    @Test
    void closeZombieEscapesForIgnoreProfileWithScanCacheAndDangerMemory() {
        Citizen citizen = citizen(uuid(1));
        Personalities.Profile ignore = profile(Personalities.Reaction.IGNORE, 1000L);
        AtomicInteger scans = new AtomicInteger();
        AtomicReference<LocalPerception.Threat> planned = new AtomicReference<>();
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) -> {
            planned.set(threat);
            return new Routines.Target(5, 2);
        };
        PersonalityBehavior.ZombieObserver zombieObserver = (npc, radius) -> {
            if (scans.getAndIncrement() == 0) {
                return new LocalPerception.ThreatScan(
                        new LocalPerception.Threat(1f, 0f), 1, true);
            }
            return LocalPerception.ThreatScan.none();
        };
        PersonalityBehavior behavior = behavior(zombieObserver, planner);

        PersonalityBehavior.Decision escape = behavior.decide(citizen, ignore, 0L,
                false, false, null);
        assertNotNull(escape.escape());
        assertEquals(5, escape.escape().x());
        assertEquals(2, escape.escape().y());
        assertNotNull(planned.get());
        assertEquals(1f, planned.get().x(), 0.0f);
        assertEquals(1, scans.get());

        PersonalityBehavior.Decision cooling = behavior.decide(citizen, ignore, 100L,
                false, false, null);
        assertTrue(cooling.pause());
        assertNull(cooling.escape());
        assertEquals(1, scans.get());

        PersonalityBehavior.Decision remembered = behavior.decide(citizen, ignore, 1_000L,
                false, false, null);
        assertTrue(remembered.pause());
        assertEquals(2, scans.get());

        PersonalityBehavior.Decision stillRemembered = behavior.decide(citizen, ignore, 2_000L,
                false, false, null);
        assertTrue(stillRemembered.pause());
        assertEquals(3, scans.get());
        assertNotNull(behavior.recentThreat(citizen.id(), 2_000L));

        PersonalityBehavior.Decision forgotten = behavior.decide(citizen, ignore, 3_001L,
                false, false, null);
        assertSame(PersonalityBehavior.Decision.NONE, forgotten);
        assertEquals(4, scans.get());
        assertNull(behavior.recentThreat(citizen.id(), 3_001L));
    }

    @Test
    void zombieClusterTriggersEscapeForIgnoreProfileOutsideCloseRadius() {
        Citizen citizen = citizen(uuid(2));
        Personalities.Profile ignore = profile(Personalities.Reaction.IGNORE, 1000L);
        AtomicReference<LocalPerception.Threat> planned = new AtomicReference<>();
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) -> {
            planned.set(threat);
            return new Routines.Target(6, 1);
        };
        PersonalityBehavior.ZombieObserver zombieObserver = (npc, radius) ->
                new LocalPerception.ThreatScan(new LocalPerception.Threat(3f, 0f), 3, true);
        PersonalityBehavior behavior = behavior(zombieObserver, planner);

        PersonalityBehavior.Decision decision = behavior.decide(citizen, ignore, 0L,
                false, false, null);

        assertNotNull(decision.escape());
        assertEquals(6, decision.escape().x());
        assertEquals(1, decision.escape().y());
        assertNotNull(planned.get());
        assertEquals(3f, planned.get().x(), 0.0f);
    }

    @Test
    void isolatedDistantZombieIsIgnoredByIgnoreProfileAndPausedByPauseProfile() {
        Citizen ignoreCitizen = citizen(uuid(3));
        Personalities.Profile ignore = profile(Personalities.Reaction.IGNORE, 1000L);
        AtomicInteger ignorePlans = new AtomicInteger();
        PersonalityBehavior.EscapePlanner ignorePlanner = (npc, threat, distance) -> {
            ignorePlans.incrementAndGet();
            return new Routines.Target(5, 2);
        };
        PersonalityBehavior.ZombieObserver single = (npc, radius) ->
                new LocalPerception.ThreatScan(new LocalPerception.Threat(3f, 0f), 1, true);
        PersonalityBehavior ignoreBehavior = behavior(single, ignorePlanner);
        assertSame(PersonalityBehavior.Decision.NONE,
                ignoreBehavior.decide(ignoreCitizen, ignore, 0L, false, false, null));
        assertEquals(0, ignorePlans.get());

        Citizen pauseCitizen = citizen(uuid(4));
        Personalities.Profile pause = profile(Personalities.Reaction.PAUSE, 1000L);
        AtomicInteger pausePlans = new AtomicInteger();
        PersonalityBehavior.EscapePlanner pausePlanner = (npc, threat, distance) -> {
            pausePlans.incrementAndGet();
            return new Routines.Target(5, 2);
        };
        PersonalityBehavior.Observer<IsoPlayer> oldObserver = (npc, prof, threats, social) ->
                new LocalPerception.Sighting<>(
                        new LocalPerception.Threat(3.5f, 0f), null, 0f, 0f, 0f, false);
        PersonalityBehavior pauseBehavior = new PersonalityBehavior(oldObserver,
                (fx, fy, fz, tx, ty, tz) -> true, () -> 0.0, pausePlanner, single);

        PersonalityBehavior.Decision paused = pauseBehavior.decide(pauseCitizen, pause, 0L,
                false, false, null);

        assertTrue(paused.pause());
        assertNull(paused.escape());
        assertEquals(0, pausePlans.get());
    }

    @Test
    void freshCombatMemoryForcesEscapeEvenWithoutLocalZombieScan() {
        Citizen citizen = citizen(uuid(5));
        Personalities.Profile ignore = profile(Personalities.Reaction.IGNORE, 1000L);
        CombatMemory memory = new CombatMemory();
        memory.remember(CombatMemory.Source.ZOMBIE, (short) 4, 0.5f, 0f, 0, 100L, false);
        AtomicInteger plans = new AtomicInteger();
        AtomicReference<LocalPerception.Threat> planned = new AtomicReference<>();
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) -> {
            plans.incrementAndGet();
            planned.set(threat);
            return new Routines.Target(4, 3);
        };
        PersonalityBehavior behavior = behavior((npc, radius) ->
                LocalPerception.ThreatScan.none(), planner);

        PersonalityBehavior.Decision decision = behavior.decide(citizen, ignore, 200L,
                false, false, memory);

        assertNotNull(decision.escape());
        assertEquals(4, decision.escape().x());
        assertEquals(3, decision.escape().y());
        assertEquals(1, plans.get());
        assertEquals(0.5f, planned.get().x(), 0.0f);
        assertFalse(decision.pause());
    }

    @Test
    void closeZombieThreatOverridesPauseAndWinsBeforeSocialBranch() {
        Citizen citizen = citizen(uuid(6));
        Personalities.Profile social = new Personalities.Profile("test:social", 0, null,
                Gait.WALK, 0L, 4, 1.0, 1000L, Personalities.Reaction.PAUSE, 4, 3,
                1000L, null);
        assertNull(social.dialogue());
        AtomicInteger plans = new AtomicInteger();
        AtomicInteger socialChecks = new AtomicInteger();
        PersonalityBehavior.EscapePlanner planner = (npc, threat, distance) -> {
            plans.incrementAndGet();
            return new Routines.Target(4, 3);
        };
        PersonalityBehavior.ZombieObserver zombieObserver = (npc, radius) ->
                new LocalPerception.ThreatScan(new LocalPerception.Threat(1f, 0f), 1, true);
        PersonalityBehavior.Observer<IsoPlayer> observer = (npc, prof, threats, askedSocial) -> {
            if (askedSocial) {
                socialChecks.incrementAndGet();
            }
            return LocalPerception.Sighting.empty();
        };
        PersonalityBehavior behavior = new PersonalityBehavior(observer,
                (fx, fy, fz, tx, ty, tz) -> true, () -> 0.0, planner, zombieObserver);

        PersonalityBehavior.Decision decision = behavior.decide(citizen, social, 0L,
                false, false, null);

        assertEquals(1, socialChecks.get());
        assertNotNull(decision.escape());
        assertNull(decision.greet());
        assertFalse(decision.pause());
        assertEquals(1, plans.get());
    }

    private static PersonalityBehavior behavior(PersonalityBehavior.ZombieObserver zombieObserver,
                                                PersonalityBehavior.EscapePlanner planner) {
        PersonalityBehavior.Observer<IsoPlayer> observer = (npc, prof, threats, social) ->
                LocalPerception.Sighting.empty();
        return new PersonalityBehavior(observer, (fx, fy, fz, tx, ty, tz) -> true,
                () -> 0.0, planner, zombieObserver);
    }

    private static Personalities.Profile profile(Personalities.Reaction reaction,
                                                 long dangerCooldownMillis) {
        return new Personalities.Profile("test:profile", 0, null, Gait.WALK, 0L,
                4, 0.0, 1000L, reaction, 4, 3, dangerCooldownMillis, null);
    }

    private static Citizen citizen(UUID id) {
        return new Citizen(id, "Alice", false, List.of(), "", 0.5f, 0.5f, 0, 0f,
                Gait.WALK, false, true, Citizen.MAX_HEALTH, List.of());
    }

    private static UUID uuid(int suffix) {
        return UUID.fromString("00000000-0000-0000-0000-" + String.format("%012d", suffix));
    }
}
