package io.github.brov3r.citizens.npc;

import org.junit.jupiter.api.Test;
import zombie.characters.IsoZombie;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CombatEffectsTest {

    @Test
    void zombieDamageUsesDeterministicLedgerAndDiesOnceAtZero() {
        CombatEffects effects = new CombatEffects();
        FakeZombie zombie = new FakeZombie((short) 7, 100, 1);

        assertTrue(effects.zombie(zombie, 25, 1_000L));
        assertTrue(effects.zombie(zombie, 25, 2_000L));
        assertEquals(0.5f, zombie.health, 0.0001f);
        assertEquals(1, effects.trackedCount());
        assertEquals(List.of(0.75f, 0.5f), zombie.writes);

        assertTrue(effects.zombie(zombie, 50, 3_000L));
        assertEquals(0f, zombie.health, 0.0001f);
        assertEquals(List.of(0.75f, 0.5f, 0f), zombie.writes);
        assertEquals(1, zombie.dieCalls);
        assertEquals(0, effects.trackedCount());

        assertFalse(effects.zombie(zombie, 10, 4_000L));
        assertEquals(1, zombie.dieCalls);
        assertEquals(0, effects.trackedCount());
    }

    @Test
    void zombieThresholdsUseActualVanillaHealthConservatively() {
        CombatEffects effects = new CombatEffects();

        FakeZombie exact = new FakeZombie((short) 1, 10, 1);
        assertTrue(effects.zombie(exact, 100, 1_000L));
        assertEquals(0f, exact.health, 0.0001f);
        assertEquals(1, exact.dieCalls);

        FakeZombie near = new FakeZombie((short) 2, 11, 2);
        assertTrue(effects.zombie(near, 99, 1_000L));
        assertEquals(0.01f, near.health, 0.0001f);
        assertEquals(0, near.dieCalls);
        assertTrue(effects.zombie(near, 1, 2_000L));
        assertEquals(0f, near.health, 0.0001f);
        assertEquals(1, near.dieCalls);

        FakeZombie tough = new FakeZombie((short) 3, 12, 3);
        tough.health = 1.8f;
        assertTrue(effects.zombie(tough, 60, 1_000L));
        assertEquals(1.2f, tough.health, 0.0001f);
        assertEquals(0, tough.dieCalls);

        FakeZombie lowered = new FakeZombie((short) 4, 13, 4);
        lowered.health = 0.4f;
        assertTrue(effects.zombie(lowered, 30, 1_000L));
        assertEquals(0.1f, lowered.health, 0.0001f);
        assertTrue(effects.zombie(lowered, 10, 2_000L));
        assertEquals(0f, lowered.health, 0.0001f);
        assertEquals(1, lowered.dieCalls);
    }

    @Test
    void zombiePrecisionTolerancePreventsExtraHitAtZero() {
        CombatEffects effects = new CombatEffects();
        FakeZombie zombie = new FakeZombie((short) 7, 100, 1);
        for (int index = 0; index < 99; index++) {
            assertTrue(effects.zombie(zombie, 1, 1_000L + index));
        }
        assertEquals(0, zombie.dieCalls);
        assertTrue(zombie.health > 0f);

        assertTrue(effects.zombie(zombie, 1, 2_000L));
        assertEquals(1, zombie.dieCalls);
        assertEquals(0f, zombie.health, 0.00001f);
        assertEquals(0, effects.trackedCount());
    }

    @Test
    void ownerHealthResetDoesNotDoubleSubtractOrHeal() {
        CombatEffects effects = new CombatEffects();
        FakeZombie zombie = new FakeZombie((short) 7, 100, 1);

        assertTrue(effects.zombie(zombie, 30, 1_000L));
        assertEquals(0.7f, zombie.health, 0.0001f);

        zombie.health = 1.0f;
        assertTrue(effects.zombie(zombie, 30, 2_000L));
        assertEquals(0.4f, zombie.health, 0.0001f);
        assertEquals(0.4f, zombie.writes.get(zombie.writes.size() - 1), 0.0001f);

        zombie.health = 0.2f;
        assertTrue(effects.zombie(zombie, 10, 3_000L));
        assertEquals(0.1f, zombie.health, 0.0001f);
        assertTrue(effects.zombie(zombie, 10, 4_000L));
        assertEquals(0f, zombie.health, 0.0001f);
        assertEquals(1, zombie.dieCalls);
    }

    @Test
    void expiredLedgerEntryIsEvictedOnAccess() {
        CombatEffects effects = new CombatEffects();
        FakeZombie zombie = new FakeZombie((short) 7, 100, 1);
        assertTrue(effects.zombie(zombie, 50, 1_000L));
        assertEquals(0.5f, zombie.health, 0.0001f);
        long ttl = CombatEffects.ENTRY_TTL_MILLIS;

        zombie.health = 1.0f;
        assertTrue(effects.zombie(zombie, 10, 1_000L + ttl - 1L));
        assertEquals(0.4f, zombie.health, 0.0001f);

        CombatEffects stale = new CombatEffects();
        FakeZombie old = new FakeZombie((short) 8, 101, 2);
        assertTrue(stale.zombie(old, 50, 1_000L));
        old.health = 1.0f;
        assertTrue(stale.zombie(old, 10, 1_000L + ttl));
        assertEquals(0.9f, old.health, 0.0001f);

        CombatEffects evict = new CombatEffects();
        FakeZombie expired = new FakeZombie((short) 9, 102, 3);
        FakeZombie fresh = new FakeZombie((short) 10, 103, 4);
        assertTrue(evict.zombie(expired, 50, 1_000L));
        assertTrue(evict.zombie(fresh, 10, 1_000L + ttl));
        assertEquals(1, evict.trackedCount());

        CombatEffects rollback = new CombatEffects();
        FakeZombie clock = new FakeZombie((short) 11, 104, 5);
        assertTrue(rollback.zombie(clock, 50, 2_000L));
        clock.health = 1.0f;
        assertTrue(rollback.zombie(clock, 10, 2_000L + ttl));
        clock.health = 1.0f;
        assertTrue(rollback.zombie(clock, 10, 1_000L));
        assertEquals(0.9f, clock.health, 0.0001f);
    }

    @Test
    void invalidOrUnloadedZombieEvictsLedgerEntry() {
        CombatEffects effects = new CombatEffects();
        FakeZombie zombie = new FakeZombie((short) 7, 100, 1);
        zombie.active = false;

        assertFalse(effects.zombie(zombie, 50, 1_000L));
        assertEquals(0, effects.trackedCount());
        assertTrue(zombie.writes.isEmpty());
        assertEquals(0, zombie.dieCalls);

        zombie.active = true;
        assertTrue(effects.zombie(zombie, 50, 2_000L));
        assertEquals(0.5f, zombie.health, 0.0001f);
        assertEquals(1, effects.trackedCount());

        zombie.active = false;
        assertFalse(effects.zombie(zombie, 10, 3_000L));
        assertEquals(0, effects.trackedCount());
        assertEquals(List.of(0.5f), zombie.writes);

        zombie.active = true;
        zombie.health = 1.0f;
        assertTrue(effects.zombie(zombie, 10, 4_000L));
        assertEquals(0.9f, zombie.health, 0.0001f);
        assertEquals(1, effects.trackedCount());
    }

    @Test
    void recycledOnlineSlotResetsLedgerByInstanceAndIdentity() {
        CombatEffects effects = new CombatEffects();
        FakeZombie first = new FakeZombie((short) 5, 10, 1);
        assertTrue(effects.zombie(first, 60, 1_000L));
        assertEquals(0.4f, first.health, 0.0001f);

        FakeZombie nextInstance = new FakeZombie((short) 5, 11, 2);
        assertTrue(effects.zombie(nextInstance, 10, 2_000L));
        assertEquals(0.9f, nextInstance.health, 0.0001f);
        assertEquals(1, effects.trackedCount());

        FakeZombie sameInstance = new FakeZombie((short) 6, 20, 3);
        assertTrue(effects.zombie(sameInstance, 50, 1_000L));
        assertEquals(0.5f, sameInstance.health, 0.0001f);

        FakeZombie newIdentity = new FakeZombie((short) 6, 20, 4);
        assertTrue(effects.zombie(newIdentity, 10, 2_000L));
        assertEquals(0.9f, newIdentity.health, 0.0001f);
        assertEquals(1, effects.trackedCount());
    }

    @Test
    void ledgerIsBoundedAndEvictsOldestEntry() {
        CombatEffects effects = new CombatEffects();
        FakeZombie first = null;
        for (int index = 0; index < CombatEffects.MAX_TRACKED_ZOMBIES; index++) {
            FakeZombie zombie = new FakeZombie((short) (index + 1), index + 1, index + 1);
            if (first == null) {
                first = zombie;
            }
            assertTrue(effects.zombie(zombie, 10, 1_000L));
        }
        assertEquals(CombatEffects.MAX_TRACKED_ZOMBIES, effects.trackedCount());

        first.health = 1.0f;
        FakeZombie extra = new FakeZombie((short) 2_000, 2_000, 2_000);
        assertTrue(effects.zombie(extra, 10, 1_000L));
        assertEquals(CombatEffects.MAX_TRACKED_ZOMBIES, effects.trackedCount());

        assertTrue(effects.zombie(first, 10, 1_000L));
        assertEquals(0.9f, first.health, 0.0001f);
        assertEquals(CombatEffects.MAX_TRACKED_ZOMBIES, effects.trackedCount());
    }

    @Test
    void clearResetsTrackedZombieProgression() {
        CombatEffects effects = new CombatEffects();
        FakeZombie zombie = new FakeZombie((short) 7, 100, 1);
        assertTrue(effects.zombie(zombie, 50, 1_000L));
        assertEquals(0.5f, zombie.health, 0.0001f);
        assertEquals(1, effects.trackedCount());

        effects.clear();
        assertEquals(0, effects.trackedCount());
        zombie.health = 1.0f;
        assertTrue(effects.zombie(zombie, 10, 2_000L));
        assertEquals(0.9f, zombie.health, 0.0001f);
        assertEquals(1, effects.trackedCount());
    }

    @Test
    void invalidZombieArgumentsAndReadFailuresAreSafe() {
        CombatEffects effects = new CombatEffects();
        assertFalse(effects.zombie((IsoZombie) null, 10, 1_000L));
        assertFalse(effects.zombie((CombatEffects.ZombieTarget) null, 10, 1_000L));

        FakeZombie zombie = new FakeZombie((short) 7, 100, 1);
        assertFalse(effects.zombie(zombie, 0, 1_000L));
        assertFalse(effects.zombie(zombie, -10, 1_000L));
        assertTrue(zombie.writes.isEmpty());
        assertEquals(0, effects.trackedCount());

        zombie.onlineIdFailure = new IllegalStateException("identity");
        assertFalse(effects.zombie(zombie, 10, 1_000L));
        assertEquals(0, effects.trackedCount());
        zombie.onlineIdFailure = null;
        assertTrue(effects.zombie(zombie, 10, 1_000L));
        assertEquals(0.9f, zombie.health, 0.0001f);

        effects.clear();
        FakeZombie invalid = new FakeZombie((short) 8, 101, 2);
        invalid.activeFailure = new IllegalStateException("active");
        assertFalse(effects.zombie(invalid, 10, 1_000L));
        assertEquals(0, effects.trackedCount());
        invalid.activeFailure = null;
        assertTrue(effects.zombie(invalid, 10, 1_000L));
        assertEquals(0.9f, invalid.health, 0.0001f);

        effects.clear();
        FakeZombie unhealthy = new FakeZombie((short) 9, 102, 3);
        unhealthy.healthFailure = new IllegalStateException("health");
        assertFalse(effects.zombie(unhealthy, 10, 1_000L));
        assertEquals(0, effects.trackedCount());
        unhealthy.healthFailure = null;
        assertTrue(effects.zombie(unhealthy, 10, 1_000L));
        assertEquals(0.9f, unhealthy.health, 0.0001f);

        effects.clear();
        FakeZombie nonFinite = new FakeZombie((short) 10, 103, 4);
        nonFinite.health = Float.NaN;
        assertFalse(effects.zombie(nonFinite, 10, 1_000L));
        assertEquals(0, effects.trackedCount());
        assertTrue(nonFinite.writes.isEmpty());

        nonFinite.health = Float.POSITIVE_INFINITY;
        assertFalse(effects.zombie(nonFinite, 10, 1_000L));
        assertEquals(0, effects.trackedCount());
        assertTrue(nonFinite.writes.isEmpty());

        FakeZombie noHealth = new FakeZombie((short) 11, 104, 5);
        noHealth.health = 0f;
        assertFalse(effects.zombie(noHealth, 10, 1_000L));
        assertEquals(0, effects.trackedCount());
        assertTrue(noHealth.writes.isEmpty());
    }

    @Test
    void zombieMutationFailureKeepsGuardAndLedgerSafe() {
        CombatEffects effects = new CombatEffects();
        FakeZombie zombie = new FakeZombie((short) 7, 100, 1);
        zombie.setHealthFailure = new IllegalStateException("set");

        assertFalse(effects.zombie(zombie, 30, 1_000L));
        assertEquals(0, effects.trackedCount());
        assertEquals(1.0f, zombie.health, 0.0001f);
        assertTrue(zombie.writes.isEmpty());

        zombie.setHealthFailure = null;
        assertTrue(effects.zombie(zombie, 30, 1_000L));
        assertEquals(0.7f, zombie.health, 0.0001f);
        assertTrue(effects.zombie(zombie, 10, 2_000L));
        assertEquals(0.6f, zombie.health, 0.0001f);
        assertEquals(1, effects.trackedCount());

        zombie.setHealthFailure = new IllegalStateException("set again");
        assertFalse(effects.zombie(zombie, 10, 3_000L));
        assertEquals(1, effects.trackedCount());
        zombie.setHealthFailure = null;
        assertTrue(effects.zombie(zombie, 10, 4_000L));
        assertEquals(0.5f, zombie.health, 0.0001f);
    }

    @Test
    void lethalFailureRemovesEntryAndResetsGuard() {
        CombatEffects effects = new CombatEffects();
        FakeZombie zombie = new FakeZombie((short) 7, 100, 1);
        zombie.dieFailure = new IllegalStateException("die");

        assertFalse(effects.zombie(zombie, 100, 1_000L));
        assertEquals(0, effects.trackedCount());
        assertEquals(1, zombie.dieCalls);
        assertEquals(0f, zombie.health, 0.0001f);
        assertFalse(effects.zombie(zombie, 10, 2_000L));
        assertEquals(1, zombie.dieCalls);
        assertFalse(effects.zombie(zombie, 10, 2_000L));

        zombie.active = false;
        zombie.dieFailure = null;
        FakeZombie other = new FakeZombie((short) 8, 101, 2);
        assertTrue(effects.zombie(other, 10, 2_000L));
        assertEquals(0.9f, other.health, 0.0001f);
        assertEquals(1, zombie.writes.size());
    }

    @Test
    void synchronousReentryDuringMutationIsRejected() {
        CombatEffects effects = new CombatEffects();
        FakeZombie other = new FakeZombie((short) 8, 101, 2);
        FakeZombie zombie = new FakeZombie((short) 7, 100, 1);
        boolean[] nested = new boolean[1];
        zombie.onSetHealth = () -> nested[0] = effects.zombie(other, 50, 1_000L);

        assertTrue(effects.zombie(zombie, 10, 1_000L));
        assertFalse(nested[0]);
        assertEquals(1.0f, other.health, 0.0001f);
        assertTrue(other.writes.isEmpty());
        assertEquals(0.9f, zombie.health, 0.0001f);
        assertEquals(1, effects.trackedCount());

        FakeZombie lethal = new FakeZombie((short) 9, 102, 3);
        lethal.onDie = () -> nested[0] = effects.zombie(other, 50, 2_000L);
        nested[0] = false;
        assertTrue(effects.zombie(lethal, 100, 2_000L));
        assertFalse(nested[0]);
        assertEquals(1, lethal.dieCalls);
        assertEquals(1.0f, other.health, 0.0001f);
        assertTrue(other.writes.isEmpty());
    }

    @Test
    void playerDamageMutationIsFailureSafeAndGuardResets() {
        CombatEffects effects = new CombatEffects();
        List<String> steps = new ArrayList<>();
        IntConsumer reduce = value -> steps.add("reduce:" + value);
        Runnable calculate = () -> steps.add("calculate");
        Runnable sync = () -> steps.add("sync");

        assertTrue(effects.applyPlayerDamage(25, reduce, calculate, sync));
        assertEquals(List.of("reduce:25", "calculate", "sync"), steps);

        steps.clear();
        assertFalse(effects.applyPlayerDamage(10,
                value -> {
                    steps.add("reduce");
                    throw new IllegalStateException("reduce");
                },
                calculate,
                sync));
        assertEquals(List.of("reduce"), steps);

        steps.clear();
        assertFalse(effects.applyPlayerDamage(10, reduce,
                () -> {
                    throw new IllegalStateException("calculate");
                },
                sync));
        assertEquals(List.of("reduce:10"), steps);

        steps.clear();
        assertTrue(effects.applyPlayerDamage(5, reduce, calculate, sync));
        assertEquals(List.of("reduce:5", "calculate", "sync"), steps);

        boolean[] nested = new boolean[1];
        assertTrue(effects.applyPlayerDamage(10, value -> {
        }, () -> {
        }, () -> nested[0] = effects.applyPlayerDamage(1, value -> {
        }, () -> {
        }, () -> {
        })));
        assertFalse(nested[0]);

        assertFalse(effects.applyPlayerDamage(0, reduce, calculate, sync));
        assertFalse(effects.applyPlayerDamage(-1, reduce, calculate, sync));
        assertFalse(effects.applyPlayerDamage(10, null, calculate, sync));
        assertFalse(effects.applyPlayerDamage(10, reduce, null, sync));
        assertFalse(effects.applyPlayerDamage(10, reduce, calculate, null));
        assertFalse(effects.player(null, null, 10));
    }

    private static final class FakeZombie implements CombatEffects.ZombieTarget {

        private final short onlineId;
        private final int instanceId;
        private final int identityHash;
        private boolean active = true;
        private float health = 1.0f;
        private final List<Float> writes = new ArrayList<>();
        private int dieCalls;
        private RuntimeException onlineIdFailure;
        private RuntimeException activeFailure;
        private RuntimeException healthFailure;
        private RuntimeException setHealthFailure;
        private RuntimeException dieFailure;
        private Runnable onSetHealth;
        private Runnable onDie;

        private FakeZombie(short onlineId, int instanceId, int identityHash) {
            this.onlineId = onlineId;
            this.instanceId = instanceId;
            this.identityHash = identityHash;
        }

        /**
         * Returns the configured online slot identifier or throws a test failure.
         *
         * @return signed online slot identifier
         */
        @Override
        public short onlineId() {
            if (onlineIdFailure != null) {
                throw onlineIdFailure;
            }
            return onlineId;
        }

        /**
         * Returns the configured runtime instance identifier.
         *
         * @return runtime instance identifier
         */
        @Override
        public int instanceId() {
            return instanceId;
        }

        /**
         * Returns the configured identity discriminator.
         *
         * @return identity discriminator
         */
        @Override
        public int identityHash() {
            return identityHash;
        }

        /**
         * Returns the configured active state or throws a test failure.
         *
         * @return true when active
         */
        @Override
        public boolean active() {
            if (activeFailure != null) {
                throw activeFailure;
            }
            return active;
        }

        /**
         * Returns the configured health or throws a test failure.
         *
         * @return configured health
         */
        @Override
        public float health() {
            if (healthFailure != null) {
                throw healthFailure;
            }
            return health;
        }

        /**
         * Records a health write or throws a configured test failure.
         *
         * @param health new health value
         */
        @Override
        public void setHealth(float health) {
            if (setHealthFailure != null) {
                throw setHealthFailure;
            }
            writes.add(health);
            this.health = health;
            if (onSetHealth != null) {
                onSetHealth.run();
            }
        }

        /**
         * Records a death call and runs the configured callback.
         */
        @Override
        public void die() {
            dieCalls++;
            if (dieFailure != null) {
                throw dieFailure;
            }
            health = 0f;
            active = false;
            if (onDie != null) {
                onDie.run();
            }
        }
    }
}
