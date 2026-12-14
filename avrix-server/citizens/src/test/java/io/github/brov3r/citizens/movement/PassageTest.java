package io.github.brov3r.citizens.movement;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PassageTest {

    @Test
    void stepCheckDefaultsHaveNoPenaltyAndNoPassage() {
        WorldGrid.StepCheck open = (x, y, nx, ny, z) -> true;

        assertEquals(0, open.penalty(1, 2, 0));
        assertEquals(0, open.penalty(-4, 7, -1));
        assertNull(open.passage(1, 2, 2, 2, 0));
        assertNull(open.passage(1, 2, 0, 2, 0));
    }
}
