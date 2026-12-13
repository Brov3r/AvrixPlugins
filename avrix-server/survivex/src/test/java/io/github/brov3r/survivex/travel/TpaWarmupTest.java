package io.github.brov3r.survivex.travel;

import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests TPA warmup configuration, movement detection and delay thresholds without a game runtime.
 */
class TpaWarmupTest {

    @Test
    void fillsDefaultsWhenTravelSectionIsMissing() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();

        TpaWarmup warmup = TpaWarmup.load(root);

        assertEquals(0, warmup.seconds());
        assertTrue(warmup.cancelOnMove());
        assertEquals(0, ((Number) root.node("travel", "tpa-delay-seconds").raw()).intValue());
        assertEquals(Boolean.TRUE, root.node("travel", "tpa-cancel-on-move").raw());
    }

    @Test
    void fillsOnlyMissingSettings() {
        CommentedConfigurationNode delayOnly = CommentedConfigurationNode.root();
        delayOnly.node("travel", "tpa-delay-seconds").raw(7);

        TpaWarmup withDelay = TpaWarmup.load(delayOnly);

        assertEquals(7, withDelay.seconds());
        assertTrue(withDelay.cancelOnMove());
        assertEquals(Boolean.TRUE, delayOnly.node("travel", "tpa-cancel-on-move").raw());

        CommentedConfigurationNode moveOnly = CommentedConfigurationNode.root();
        moveOnly.node("travel", "tpa-cancel-on-move").raw(false);

        TpaWarmup withoutMovementCancellation = TpaWarmup.load(moveOnly);

        assertEquals(0, withoutMovementCancellation.seconds());
        assertFalse(withoutMovementCancellation.cancelOnMove());
        assertEquals(0, ((Number) moveOnly.node("travel", "tpa-delay-seconds").raw()).intValue());
    }

    @Test
    void clampsDelaySecondsToSupportedRange() {
        CommentedConfigurationNode high = CommentedConfigurationNode.root();
        high.node("travel", "tpa-delay-seconds").raw(999L);
        assertEquals(300, TpaWarmup.load(high).seconds());

        CommentedConfigurationNode negative = CommentedConfigurationNode.root();
        negative.node("travel", "tpa-delay-seconds").raw(-7);
        assertEquals(0, TpaWarmup.load(negative).seconds());
    }

    @Test
    void readyIncludesExactDeadline() {
        TpaWarmup warmup = new TpaWarmup(5, true);
        long deadline = 5L * 1_000_000_000L;

        assertFalse(warmup.ready(deadline - 1));
        assertTrue(warmup.ready(deadline));
        assertTrue(warmup.ready(deadline + 1));
    }

    @Test
    void zeroDelayIsReadyImmediately() {
        TpaWarmup warmup = new TpaWarmup(0, true);

        assertTrue(warmup.ready(0));
        assertTrue(warmup.ready(1));
    }

    @Test
    void movementCancellationCanBeDisabled() {
        TpaWarmup warmup = new TpaWarmup(5, false);
        Point start = new Point(10f, 10f, 0f);

        assertFalse(warmup.moved(start, new Point(10.2f, 10f, 0f)));
        assertFalse(warmup.moved(start, new Point(10f, 10f, 1f)));
        assertFalse(warmup.moved(start, new Point(50f, 50f, 2f)));
    }

    @Test
    void fractionalMovementInSameTileCancels() {
        TpaWarmup warmup = new TpaWarmup(5, true);
        Point start = new Point(10f, 10f, 0f);

        assertFalse(warmup.moved(start, new Point(10.03f, 10.03f, 0f)));
        assertTrue(warmup.moved(start, new Point(10.2f, 10f, 0f)));
        assertTrue(warmup.moved(start, new Point(10f, 10.2f, 0f)));
    }

    @Test
    void floorChangeCancelsWithoutHorizontalMovement() {
        TpaWarmup warmup = new TpaWarmup(5, true);
        Point start = new Point(10f, 10f, 0f);

        assertTrue(warmup.moved(start, new Point(10f, 10f, 1f)));
        assertTrue(warmup.moved(start, new Point(10f, 10f, -1f)));
    }
}
