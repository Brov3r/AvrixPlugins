package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.VehicleMemory.Sighting;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VehicleMemoryTest {
    private final VehicleMemory memory = new VehicleMemory();
    private final Sighting car = new Sighting("123:Wagon", new Point(30, 20), 0, 0.1, "Wagon");

    @Test
    void reconnectRemembersLastLocationAndReplacesItWhenCarMoves() {
        assertFalse(memory.observe(List.of(car), null, c -> true).getFirst().remembered());
        VehicleMemory restored = VehicleMemory.decode(memory.encode());
        assertEquals(List.of(new MapDetails.Vehicle(car.point(), "Wagon", 0.1, true)),
                restored.observe(List.of(), null, c -> false));
        Sighting moved = new Sighting(car.id(), new Point(50, 20), 0, 1.0, "Wagon");
        assertEquals(List.of(new MapDetails.Vehicle(moved.point(), "Wagon", 1.0)),
                restored.observe(List.of(moved), null, c -> true));
        assertTrue(restored.observe(List.of(), moved.id(), c -> true).isEmpty());
    }

    @Test
    void onlyConsecutiveVisibleEmptyChecksForgetACar() {
        memory.observe(List.of(car), null, c -> true);
        memory.observe(List.of(), null, c -> true);
        for (int i = 0; i < 10; i++) {
            assertTrue(memory.observe(List.of(), null, c -> false).getFirst().remembered());
        }
        memory.observe(List.of(), null, c -> true);
        assertEquals(1, memory.observe(List.of(), null, c -> true).size());
        assertTrue(memory.observe(List.of(), null, c -> true).isEmpty());
        assertTrue(VehicleMemory.decode(memory.encode()).observe(List.of(), null, c -> false).isEmpty());
    }
}
