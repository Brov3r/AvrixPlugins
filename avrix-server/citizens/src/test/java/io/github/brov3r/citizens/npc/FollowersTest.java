package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.npc.Followers.Decision;
import io.github.brov3r.citizens.npc.Followers.Kind;
import io.github.brov3r.citizens.npc.Followers.Settings;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FollowersTest {

    @Test
    void emptyAndNullConfigurationUseDocumentedDefaults() {
        Settings settings = Followers.loadSettings(CommentedConfigurationNode.root());

        assertTrue(settings.enabled());
        assertEquals(35, settings.maxDistance());
        assertEquals(500L, settings.intervalMillis());
        assertEquals(16, settings.maxFollowers());
        assertEquals(2, settings.distance());
        assertEquals(settings, Followers.loadSettings(null));
    }

    @Test
    void configurationClampsBoundsAndFallsBackForMalformedValues() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        CommentedConfigurationNode follow = root.node("follow");
        follow.node("enabled").raw(true);
        follow.node("maxDistance").raw(100);
        follow.node("intervalMillis").raw(1);
        follow.node("maxFollowers").raw(500);
        follow.node("distance").raw(9);

        Settings settings = Followers.loadSettings(root);
        assertTrue(settings.enabled());
        assertEquals(80, settings.maxDistance());
        assertEquals(250L, settings.intervalMillis());
        assertEquals(128, settings.maxFollowers());
        assertEquals(3, settings.distance());

        follow.node("maxDistance").raw(0);
        follow.node("intervalMillis").raw(9000);
        follow.node("maxFollowers").raw(0);
        follow.node("distance").raw(0);
        settings = Followers.loadSettings(root);
        assertEquals(4, settings.maxDistance());
        assertEquals(5000L, settings.intervalMillis());
        assertEquals(1, settings.maxFollowers());
        assertEquals(1, settings.distance());

        follow.node("enabled").raw(false);
        assertFalse(Followers.loadSettings(root).enabled());

        follow.node("enabled").raw("true");
        follow.node("maxDistance").raw("wide");
        follow.node("intervalMillis").raw(2.5);
        follow.node("maxFollowers").raw(3.5);
        follow.node("distance").raw("two");
        settings = Followers.loadSettings(root);
        assertTrue(settings.enabled());
        assertEquals(35, settings.maxDistance());
        assertEquals(500L, settings.intervalMillis());
        assertEquals(16, settings.maxFollowers());
        assertEquals(2, settings.distance());
    }

    @Test
    void startIsGatedByConfigurationArgumentsAndPlayerValidation() {
        Citizen unsubscribed = citizen(1L, 0.5f, 0.5f, 0);
        CommentedConfigurationNode disabledRoot = CommentedConfigurationNode.root();
        disabledRoot.node("follow").node("enabled").raw(false);
        assertFalse(Followers.loadSettings(disabledRoot).enabled());
        Followers disabled = new Followers(disabledRoot);
        assertFalse(disabled.start(unsubscribed, null, 1_000L));

        Followers defaulted = new Followers(null);
        assertTrue(defaulted.empty());
        assertFalse(defaulted.start(unsubscribed, null, 1_000L));

        Followers enabled = new Followers(followRoot(true));
        assertFalse(enabled.start(null, null, 1_000L));
        assertFalse(enabled.start(unsubscribed, null, 1_000L));
        assertFalse(enabled.contains(unsubscribed.id()));
        assertFalse(enabled.contains(null));
        assertNull(enabled.player(unsubscribed.id()));
        assertFalse(enabled.remove(unsubscribed.id()));
        assertTrue(enabled.empty());
        assertTrue(enabled.due(1_000L).isEmpty());
        assertEquals(new Decision(Kind.END, 0, 0),
                enabled.decide(unsubscribed, 1_000L, false));
        assertEquals(new Decision(Kind.END, 0, 0),
                enabled.decide(null, 1_000L, false));
        enabled.clear();
        assertTrue(enabled.empty());
    }

    @Test
    void evaluateEndsOnInvalidDeadFloorMismatchOrOutOfRangeTarget() {
        Settings settings = Followers.loadSettings(followRoot(true));
        Decision end = new Decision(Kind.END, 0, 0);

        assertEquals(end, Followers.evaluate(0.5f, 0.5f, 0,
                10.5f, 0.5f, 0f, false, false, false, 0, 0, false, 0L, 1_000L, settings));
        assertEquals(end, Followers.evaluate(0.5f, 0.5f, 0,
                10.5f, 0.5f, 1f, true, false, false, 0, 0, false, 0L, 1_000L, settings));
        assertEquals(end, Followers.evaluate(0.5f, 0.5f, 0,
                36.5f, 0.5f, 0f, true, false, false, 0, 0, false, 0L, 1_000L, settings));
        assertEquals(end, Followers.evaluate(0.5f, 0.5f, 0,
                Float.NaN, 0.5f, 0f, true, false, false, 0, 0, false, 0L, 1_000L, settings));
    }

    @Test
    void evaluateHoldsWithinFollowDistanceAndMovesOutsideIt() {
        Settings settings = Followers.loadSettings(followRoot(true));

        assertEquals(new Decision(Kind.HOLD, 1, 0), Followers.evaluate(0.5f, 0.5f, 0,
                1.5f, 0.5f, 0f, true, false, false, 0, 0, false, 0L, 1_000L, settings));
        assertEquals(new Decision(Kind.HOLD, 2, 0), Followers.evaluate(0.5f, 0.5f, 0,
                2.5f, 0.5f, 0f, true, false, false, 0, 0, false, 0L, 1_000L, settings));
        assertEquals(new Decision(Kind.MOVE, 3, 0), Followers.evaluate(0.5f, 0.5f, 0,
                3.5f, 0.5f, 0f, true, false, false, 0, 0, false, 0L, 1_000L, settings));
        assertEquals(new Decision(Kind.MOVE, 35, 0), Followers.evaluate(0.5f, 0.5f, 0,
                35.5f, 0.5f, 0f, true, false, false, 0, 0, false, 0L, 1_000L, settings));
    }

    @Test
    void changedTargetOnlyReplansAfterConfiguredInterval() {
        Settings settings = Followers.loadSettings(followRoot(true));

        assertEquals(new Decision(Kind.KEEP, 10, 0), Followers.evaluate(0.5f, 0.5f, 0,
                10.5f, 0.5f, 0f, true, true, true, 10, 0, true, 1_000L, 5_000L, settings));
        assertEquals(new Decision(Kind.KEEP, 11, 0), Followers.evaluate(0.5f, 0.5f, 0,
                11.5f, 0.5f, 0f, true, true, true, 10, 0, true, 1_000L, 1_499L, settings));
        assertEquals(new Decision(Kind.MOVE, 11, 0), Followers.evaluate(0.5f, 0.5f, 0,
                11.5f, 0.5f, 0f, true, true, true, 10, 0, true, 1_000L, 1_500L, settings));
        assertEquals(new Decision(Kind.KEEP, 10, 0), Followers.evaluate(0.5f, 0.5f, 0,
                10.5f, 0.5f, 0f, true, false, true, 10, 0, true, 1_000L, 1_100L, settings));
        assertEquals(new Decision(Kind.MOVE, 10, 0), Followers.evaluate(0.5f, 0.5f, 0,
                10.5f, 0.5f, 0f, true, false, true, 10, 0, true, 1_000L, 1_500L, settings));
    }

    @Test
    void configuredDistancesAndIntervalDriveDecisions() {
        CommentedConfigurationNode root = followRoot(true);
        CommentedConfigurationNode follow = root.node("follow");
        follow.node("maxDistance").raw(4);
        follow.node("intervalMillis").raw(250);
        follow.node("maxFollowers").raw(1);
        follow.node("distance").raw(3);
        Settings settings = Followers.loadSettings(root);

        assertEquals(new Decision(Kind.END, 0, 0), Followers.evaluate(0.5f, 0.5f, 0,
                5.5f, 0.5f, 0f, true, false, false, 0, 0, false, 0L, 1_000L, settings));
        assertEquals(new Decision(Kind.HOLD, 3, 0), Followers.evaluate(0.5f, 0.5f, 0,
                3.5f, 0.5f, 0f, true, false, false, 0, 0, false, 0L, 1_000L, settings));
        assertEquals(new Decision(Kind.MOVE, 4, 0), Followers.evaluate(0.5f, 0.5f, 0,
                4.5f, 0.5f, 0f, true, false, false, 0, 0, false, 0L, 1_000L, settings));
        assertEquals(new Decision(Kind.KEEP, 4, 0), Followers.evaluate(0.5f, 0.5f, 0,
                4.5f, 0.5f, 0f, true, false, false, 0, 0, true, 1_000L, 1_249L, settings));
        assertEquals(new Decision(Kind.MOVE, 4, 0), Followers.evaluate(0.5f, 0.5f, 0,
                4.5f, 0.5f, 0f, true, false, false, 0, 0, true, 1_000L, 1_250L, settings));
    }

    @Test
    void failureBackoffDoublesFromIntervalAndCapsAtEightSeconds() {
        assertEquals(500L, Followers.failureBackoffMillis(1, 500L));
        assertEquals(1000L, Followers.failureBackoffMillis(2, 500L));
        assertEquals(2000L, Followers.failureBackoffMillis(3, 500L));
        assertEquals(4000L, Followers.failureBackoffMillis(4, 500L));
        assertEquals(8000L, Followers.failureBackoffMillis(5, 500L));
        assertEquals(8000L, Followers.failureBackoffMillis(30, 500L));
        assertEquals(500L, Followers.failureBackoffMillis(0, 500L));
        assertEquals(250L, Followers.failureBackoffMillis(1, 250L));
        assertEquals(8000L, Followers.failureBackoffMillis(2, 5000L));
        assertEquals(0L, Followers.failureBackoffMillis(4, 0L));
    }

    @Test
    void failureStreakOnlyEscalatesForIdenticalDestination() {
        assertEquals(1, Followers.nextFailureCount(0, 0, 0, 10, 0));
        assertEquals(2, Followers.nextFailureCount(1, 10, 0, 10, 0));
        assertEquals(3, Followers.nextFailureCount(2, 10, 0, 10, 0));
        assertEquals(1, Followers.nextFailureCount(3, 10, 0, 11, 0));
        assertEquals(1, Followers.nextFailureCount(3, 10, 0, 10, 1));
        assertEquals(30, Followers.nextFailureCount(29, 10, 0, 10, 0));
        assertEquals(30, Followers.nextFailureCount(30, 10, 0, 10, 0));
    }

    @Test
    void failureBackoffBlocksIdenticalDestinationUntilElapsed() {
        Settings settings = Followers.loadSettings(followRoot(true));

        assertEquals(new Decision(Kind.KEEP, 10, 0), Followers.evaluate(0.5f, 0.5f, 0,
                10.5f, 0.5f, 0f, true, false, true, 10, 0, true, 1_000L, 1_999L,
                true, 10, 0, 2_000L, settings));
        assertEquals(new Decision(Kind.MOVE, 10, 0), Followers.evaluate(0.5f, 0.5f, 0,
                10.5f, 0.5f, 0f, true, false, true, 10, 0, true, 1_000L, 2_000L,
                true, 10, 0, 2_000L, settings));
    }

    @Test
    void changedDestinationClearsBackoffAndRespectsNormalInterval() {
        Settings settings = Followers.loadSettings(followRoot(true));

        assertEquals(new Decision(Kind.KEEP, 11, 0), Followers.evaluate(0.5f, 0.5f, 0,
                11.5f, 0.5f, 0f, true, false, true, 10, 0, true, 1_000L, 1_499L,
                true, 10, 0, 10_000L, settings));
        assertEquals(new Decision(Kind.MOVE, 11, 0), Followers.evaluate(0.5f, 0.5f, 0,
                11.5f, 0.5f, 0f, true, false, true, 10, 0, true, 1_000L, 1_500L,
                true, 10, 0, 10_000L, settings));
        assertEquals(new Decision(Kind.HOLD, 1, 0), Followers.evaluate(0.5f, 0.5f, 0,
                1.5f, 0.5f, 0f, true, false, true, 1, 0, true, 1_000L, 1_500L,
                true, 1, 0, 10_000L, settings));
    }

    private static CommentedConfigurationNode followRoot(boolean enabled) {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("follow").node("enabled").raw(enabled);
        return root;
    }

    private static Citizen citizen(long seed, float x, float y, int z) {
        return new Citizen(new UUID(0L, seed), "Follower" + seed, false, List.of(), "",
                x, y, z, 0f, Gait.WALK);
    }
}
