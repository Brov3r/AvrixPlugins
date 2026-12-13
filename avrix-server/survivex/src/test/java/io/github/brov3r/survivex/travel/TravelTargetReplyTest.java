package io.github.brov3r.survivex.travel;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies how a localized travel target and the move state are reported.
 */
class TravelTargetReplyTest {

    private static final String ARRIVED = "Teleported to 123, 456.";

    /**
     * Checks that a started move shows the target before the result.
     */
    @Test
    void startedMoveShowsTargetBeforeResult() {
        assertEquals("Home \"Base\" — " + ARRIVED,
                TravelEngine.withTarget("Home \"Base\"", true, ARRIVED));
    }

    /**
     * Checks that a refused move reports only its error without a target.
     */
    @Test
    void refusedMoveKeepsOnlyTheError() {
        assertEquals("Teleport failed.",
                TravelEngine.withTarget("Warp \"market\"", false, "Teleport failed."));
    }

    /**
     * Checks that a command without a target keeps the plain result.
     */
    @Test
    void missingTargetLeavesResultUnchanged() {
        assertEquals(ARRIVED, TravelEngine.withTarget(null, true, ARRIVED));
        assertEquals(ARRIVED, TravelEngine.withTarget("   ", true, ARRIVED));
    }

    /**
     * Checks that a localized target is joined without any additional escaping.
     */
    @Test
    void targetIsJoinedWithoutAdditionalEscaping() {
        String target = "Home <Base>";

        assertEquals(target + " — " + ARRIVED, TravelEngine.withTarget(target, true, ARRIVED));
    }

    /**
     * Checks that a queued teleport is reported as waiting without inspecting its text.
     */
    @Test
    void queuedMoveIsReportedAsWaiting() {
        TravelEngine.MoveResult pending = new TravelEngine.MoveResult("Preparing.", true, true);
        TravelEngine.MoveResult arrived = new TravelEngine.MoveResult(ARRIVED, true, false);
        TravelEngine.MoveResult failed = new TravelEngine.MoveResult("Teleport failed.", false, false);

        assertTrue(pending.started());
        assertTrue(pending.waiting());
        assertFalse(arrived.waiting());
        assertFalse(failed.started());
        assertFalse(failed.waiting());
    }
}
