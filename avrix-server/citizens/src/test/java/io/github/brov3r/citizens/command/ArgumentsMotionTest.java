package io.github.brov3r.citizens.command;

import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ArgumentsMotionTest {

    @Test
    void parsesMoveGaitCaseInsensitively() {
        assertMove("Alice", "walk", Gait.WALK);
        assertMove("Alice", "WALK", Gait.WALK);
        assertMove("Имя-Ёж_42", "Run", Gait.RUN);
        assertMove("Bob", "SNEAK", Gait.SNEAK);
        assertMove("Bob_1", "auto", Gait.AUTO);

        Arguments.Move upperCommand = Arguments.parseMove(new String[]{"MOVE", "Alice", "walk"});
        assertEquals("Alice", upperCommand.name());
        assertEquals(Gait.WALK, upperCommand.gait());
    }

    @Test
    void rejectsInvalidMoveArguments() {
        assertInvalidMove("move", "Alice");
        assertInvalidMove("move", "Alice", "walk", "extra");
        assertInvalidMove("move", "Alice", "walk", "run");
        assertInvalidMove("stop", "Alice", "walk");
        assertInvalidMove("move", "bad!", "walk");
        assertInvalidMove("move", "Alice", "jump");
        assertInvalidMove("move", "Alice", "");
        assertInvalidMove("move", "Alice", "walk run");
    }

    @Test
    void parsesExactStopName() {
        assertEquals("Alice", Arguments.parseStop(new String[]{"stop", "Alice"}));
        assertEquals("Имя-Ёж", Arguments.parseStop(new String[]{"stop", "Имя-Ёж"}));

        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseStop(new String[]{"stop"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseStop(new String[]{"stop", "Alice", "extra"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseStop(new String[]{"stop", "bad!"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseStop(new String[]{"move", "Alice"}));
    }

    private static void assertMove(String name, String token, Gait expected) {
        Arguments.Move parsed = Arguments.parseMove(new String[]{"move", name, token});
        assertEquals(name, parsed.name());
        assertEquals(expected, parsed.gait());
    }

    private static void assertInvalidMove(String... args) {
        assertThrows(IllegalArgumentException.class, () -> Arguments.parseMove(args));
    }
}
