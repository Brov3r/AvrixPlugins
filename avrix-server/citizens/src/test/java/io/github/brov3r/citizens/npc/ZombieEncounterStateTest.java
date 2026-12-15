package io.github.brov3r.citizens.npc;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.network.NetworkVariables;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZombieEncounterStateTest {

    @BeforeEach
    void resetHelpers() {
        ZombieFastSync.clear();
        ZombieAttackEpisodes.clear();
    }

    @Test
    void fastSyncLeaseIsOwnerSpecificRenewableAndBoundedByExpiry() {
        assertFalse(ZombieFastSync.isActive(7L, 1_000L));

        ZombieFastSync.grant(7L, 1_000L);
        assertTrue(ZombieFastSync.isActive(7L, 1_000L));
        assertTrue(ZombieFastSync.isActive(7L, 5_499L));
        assertFalse(ZombieFastSync.isActive(7L, 5_500L));
        assertFalse(ZombieFastSync.isActive(7L, 999L));
        assertFalse(ZombieFastSync.isActive(8L, 1_000L));

        ZombieFastSync.grant(7L, 5_000L);
        assertTrue(ZombieFastSync.isActive(7L, 9_499L));
        assertFalse(ZombieFastSync.isActive(7L, 9_500L));

        ZombieFastSync.grant(7L, 10_000L);
        assertFalse(ZombieFastSync.isActive(7L, 9_999L));
    }

    @Test
    void fastSyncLeaseRetentionIsBoundedByOwnerCount() {
        for (int owner = 0; owner < ZombieEncounterRules.MAX_TRACKED_OWNERS; owner++) {
            ZombieFastSync.grant(owner, 1_000L);
        }
        assertTrue(ZombieFastSync.isActive(0, 1_000L));

        ZombieFastSync.grant(ZombieEncounterRules.MAX_TRACKED_OWNERS, 1_000L);
        assertFalse(ZombieFastSync.isActive(0, 1_000L));
        assertTrue(ZombieFastSync.isActive(1, 1_000L));
        assertTrue(ZombieFastSync.isActive(ZombieEncounterRules.MAX_TRACKED_OWNERS, 1_000L));
    }

    @Test
    void acceptedAttackEpisodeStaysBlockedAndRefreshesWhileContinuous() {
        UUID citizenId = UUID.fromString("00000000-0000-0000-0000-000000000701");
        assertFalse(ZombieAttackEpisodes.isAcceptedEpisode((short) 5, 7, (short) 11, 1_000L));

        ZombieAttackEpisodes.recordAccepted((short) 5, 7, (short) 11, citizenId, 1_000L);
        assertTrue(ZombieAttackEpisodes.isAcceptedEpisode((short) 5, 7, (short) 11, 1_000L));

        ZombieAttackEpisodes.observePacket((short) 5, 7, NetworkVariables.ZombieState.Attack,
                (short) 11, 6_000L);
        assertTrue(ZombieAttackEpisodes.isAcceptedEpisode((short) 5, 7, (short) 11, 15_999L));
        assertFalse(ZombieAttackEpisodes.isAcceptedEpisode((short) 5, 7, (short) 11, 16_000L));
    }

    @Test
    void nonAttackTargetChangeAndInstanceChangeResetEpisode() {
        UUID citizenId = UUID.fromString("00000000-0000-0000-0000-000000000702");
        ZombieAttackEpisodes.recordAccepted((short) 5, 7, (short) 11, citizenId, 1_000L);
        ZombieAttackEpisodes.observePacket((short) 5, 7, NetworkVariables.ZombieState.Idle,
                (short) -1, 1_100L);
        assertFalse(ZombieAttackEpisodes.isAcceptedEpisode((short) 5, 7, (short) 11, 1_200L));
        assertEquals(0, ZombieAttackEpisodes.trackedCount());

        ZombieAttackEpisodes.recordAccepted((short) 5, 7, (short) 11, citizenId, 2_000L);
        ZombieAttackEpisodes.observePacket((short) 5, 7, NetworkVariables.ZombieState.Attack,
                (short) 12, 2_100L);
        assertEquals(0, ZombieAttackEpisodes.trackedCount());
        assertFalse(ZombieAttackEpisodes.isAcceptedEpisode((short) 5, 7, (short) 11, 2_200L));
        assertFalse(ZombieAttackEpisodes.isAcceptedEpisode((short) 5, 7, (short) 12, 2_200L));

        ZombieAttackEpisodes.recordAccepted((short) 5, 7, (short) 11, citizenId, 3_000L);
        ZombieAttackEpisodes.observePacket((short) 5, 8, NetworkVariables.ZombieState.Attack,
                (short) 11, 3_100L);
        assertEquals(0, ZombieAttackEpisodes.trackedCount());
        assertFalse(ZombieAttackEpisodes.isAcceptedEpisode((short) 5, 8, (short) 11, 3_200L));
    }

    @Test
    void untrackedZombiesAreNotRetainedByEpisodeTransitions() {
        ZombieAttackEpisodes.observePacket((short) 5, 7, NetworkVariables.ZombieState.Attack,
                (short) 11, 1_000L);
        ZombieAttackEpisodes.observePacket((short) 5, 7, NetworkVariables.ZombieState.Idle,
                (short) -1, 1_100L);
        assertEquals(0, ZombieAttackEpisodes.trackedCount());
    }

    @Test
    void restoreFailureThrottleIsSeparateFromSuccessfulRestoreCooldown() {
        assertTrue(ZombieEncounterRules.allowRestoreFailureRetry(5_000L, 0L));
        assertFalse(ZombieEncounterRules.allowRestoreFailureRetry(5_999L, 5_000L));
        assertTrue(ZombieEncounterRules.allowRestoreFailureRetry(6_000L, 5_000L));
        assertFalse(ZombieEncounterRules.allowRestoreFailureRetry(4_999L, 5_000L));

        assertTrue(ZombieEncounterRules.allowRestore(5_000L, 0L));
        assertFalse(ZombieEncounterRules.allowRestore(5_000L + 10_000L - 1L, 5_000L));
        assertTrue(ZombieEncounterRules.allowRestore(5_000L + 10_000L, 5_000L));
    }

    @Test
    void earlyFirstRestoreIsClosedByEitherAttemptAndEndsWithControlWindow() {
        long sentAt = 1_000L;

        assertTrue(ZombieEncounterRules.allowEarlyFirstRestore(2_499L, sentAt, 0L, 0L, true, true));
        assertFalse(ZombieEncounterRules.allowEarlyFirstRestore(2_500L, sentAt, 0L, 0L, true, true));
        assertFalse(ZombieEncounterRules.allowEarlyFirstRestore(999L, sentAt, 0L, 0L, true, true));
        assertFalse(ZombieEncounterRules.allowEarlyFirstRestore(2_000L, sentAt, 1_500L, 0L, true, true));
        assertFalse(ZombieEncounterRules.allowEarlyFirstRestore(2_000L, sentAt, 0L, 1_500L, true, true));
        assertFalse(ZombieEncounterRules.allowEarlyFirstRestore(2_000L, sentAt, 0L, 0L, false, true));
        assertFalse(ZombieEncounterRules.allowEarlyFirstRestore(2_000L, sentAt, 0L, 0L, true, false));
    }

    @Test
    void observationAndRelevantDistanceRulesAreBounded() {
        long ttl = ZombieEncounterRules.OBSERVATION_TTL_MILLIS;
        assertTrue(ZombieEncounterRules.isObservationLive(10_000L + ttl - 1L, 10_000L));
        assertFalse(ZombieEncounterRules.isObservationLive(10_000L + ttl, 10_000L));
        assertFalse(ZombieEncounterRules.isObservationLive(9_999L, 10_000L));

        assertTrue(ZombieEncounterRules.withinRelevantDistance(4f, 0f, 0f, 0f, 0f, 0));
        assertFalse(ZombieEncounterRules.withinRelevantDistance(4.01f, 0f, 0f, 0f, 0f, 0));
        assertFalse(ZombieEncounterRules.withinRelevantDistance(1f, 1f, 1f, 1f, 1f, 0));
        assertFalse(ZombieEncounterRules.withinRelevantDistance(Float.NaN, 1f, 0f, 1f, 1f, 0));
    }
}
