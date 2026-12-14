package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.movement.Gait;

import java.nio.ByteBuffer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Tests for {@link MovementPacket} prediction math and wire encoding without game startup.
 */
class MovementPacketTest {
    private static final float SPEED = 1.5f;

    /**
     * Verifies that walking prediction copies the position and angle and caps the distance to the
     * prediction window.
     */
    @Test
    void walkingPredictionCopiesStateAndCapsDistance() {
        float x = 10.5f;
        float y = -20.25f;
        float z = 2f;
        float angle = 1.25f;

        MovementPacket.PredictionState state = MovementPacket.predict(x, y, z, angle, 1f, SPEED);

        assertEquals((byte) 1, state.type());
        assertEquals(x, state.x(), 0f);
        assertEquals(y, state.y(), 0f);
        assertEquals(z, state.z(), 0f);
        assertEquals(angle, state.direction(), 0f);
        assertEquals(angle, state.moveDirection(), 0f);
        assertEquals(SPEED, state.speed(), 0f);
        assertEquals((byte) 2, state.distance());
    }

    /**
     * Verifies that idle prediction stops movement direction and distance while retaining position
     * and facing angle.
     */
    @Test
    void idlePredictionClearsMovementDirectionAndDistance() {
        float x = -3f;
        float y = 7.5f;
        float z = -1f;
        float angle = -0.75f;

        MovementPacket.PredictionState state = MovementPacket.predict(x, y, z, angle, 0f, SPEED);

        assertEquals((byte) 0, state.type());
        assertEquals(x, state.x(), 0f);
        assertEquals(y, state.y(), 0f);
        assertEquals(z, state.z(), 0f);
        assertEquals(angle, state.direction(), 0f);
        assertEquals(0f, state.moveDirection(), 0f);
        assertEquals(0f, state.speed(), 0f);
        assertEquals((byte) 0, state.distance());
    }

    /**
     * Verifies that corner prediction is limited by the remaining distance and never predicts past
     * the next corner.
     */
    @Test
    void cornerPredictionNeverExtendsPastRemainingDistance() {
        assertEquals((byte) 0, MovementPacket.predict(0f, 0f, 0f, 0f, 0.1f, SPEED).distance());
        assertEquals((byte) 1, MovementPacket.predict(0f, 0f, 0f, 0f, 0.2f, SPEED).distance());
        assertEquals((byte) 2, MovementPacket.predict(0f, 0f, 0f, 0f, 0.3f, SPEED).distance());
        assertEquals((byte) 2, MovementPacket.predict(0f, 0f, 0f, 0f, 5f, SPEED).distance());
        assertEquals((byte) 3, MovementPacket.predict(0f, 0f, 0f, 0f, 5f, 2f).distance());
    }

    /**
     * Verifies that deferred movement is the only boolean variable set while walking.
     */
    @Test
    void booleanVariablesEnableDeferredMovementOnlyWhenWalking() {
        assertEquals((short) (1 << 8), MovementPacket.booleanVariables(true));
        assertEquals((short) 0, MovementPacket.booleanVariables(false));
    }

    /**
     * Verifies that walking variables encode walk injury and walk speed entries.
     */
    @Test
    void walkingVariablesEncodeWalkInjuryAndWalkSpeed() {
        ByteBuffer buffer = ByteBuffer.wrap(MovementPacket.encodeVariables(true));

        assertEquals((byte) 2, buffer.get());
        assertEquals((byte) 1, buffer.get());
        assertEquals(0f, buffer.getFloat(), 0f);
        assertEquals((byte) 2, buffer.get());
        assertEquals(1f, buffer.getFloat(), 0f);
        assertFalse(buffer.hasRemaining());
    }

    /**
     * Verifies that idle variables encode the idle speed entry.
     */
    @Test
    void idleVariablesEncodeIdleSpeed() {
        ByteBuffer buffer = ByteBuffer.wrap(MovementPacket.encodeVariables(false));

        assertEquals((byte) 1, buffer.get());
        assertEquals((byte) 0, buffer.get());
        assertEquals(1f, buffer.getFloat(), 0f);
        assertFalse(buffer.hasRemaining());
    }

    /**
     * Verifies that movement prediction can use a travel heading different from the visual facing
     * angle during a smooth turn, while idle movement direction remains zero.
     */
    @Test
    void movementHeadingCanDifferFromFacingDuringTurn() {
        float x = 4.5f;
        float y = -2.25f;
        float z = 1f;
        float facing = 0.75f;
        float movementAngle = -1.25f;

        MovementPacket.PredictionState moving = MovementPacket.predict(x, y, z, facing,
                movementAngle, 1f, SPEED);

        assertEquals((byte) 1, moving.type());
        assertEquals(x, moving.x(), 0f);
        assertEquals(y, moving.y(), 0f);
        assertEquals(z, moving.z(), 0f);
        assertEquals(facing, moving.direction(), 0f);
        assertEquals(movementAngle, moving.moveDirection(), 0f);
        assertEquals(SPEED, moving.speed(), 0f);
        assertEquals((byte) 2, moving.distance());

        MovementPacket.PredictionState idle = MovementPacket.predict(x, y, z, facing,
                movementAngle, 0f, SPEED);

        assertEquals((byte) 0, idle.type());
        assertEquals(facing, idle.direction(), 0f);
        assertEquals(0f, idle.moveDirection(), 0f);
        assertEquals(0f, idle.speed(), 0f);
        assertEquals((byte) 0, idle.distance());
    }

    /**
     * Verifies vanilla movement flags for walking, running, sneaking, and automatic gait modes
     * while moving and idle.
     */
    @Test
    void movementFlagsEncodeResolvedGaitModes() {
        short sneakFlag = (short) (1 << 0);
        short runFlag = (short) (1 << 3);
        short deferredFlag = (short) (1 << 8);

        assertEquals(deferredFlag, MovementPacket.booleanVariables(true, Gait.WALK));
        assertEquals((short) 0, MovementPacket.booleanVariables(false, Gait.WALK));

        assertEquals((short) (runFlag | deferredFlag), MovementPacket.booleanVariables(true, Gait.RUN));
        assertEquals((short) 0, MovementPacket.booleanVariables(false, Gait.RUN));

        assertEquals((short) (sneakFlag | deferredFlag),
                MovementPacket.booleanVariables(true, Gait.SNEAK));
        assertEquals(sneakFlag, MovementPacket.booleanVariables(false, Gait.SNEAK));

        assertEquals(deferredFlag, MovementPacket.booleanVariables(true, Gait.AUTO));
        assertEquals((short) 0, MovementPacket.booleanVariables(false, Gait.AUTO));
    }
}
