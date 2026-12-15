package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.RoutineRegistry;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutonomySurvivalTest {

    @Test
    void survivalWrappersAreSafeWhenPopulationIsDisabled() throws Exception {
        Autonomy autonomy = Autonomy.create(yaml("""
                autonomy:
                  enabled: true
                population:
                  enabled: false
                """), new RoutineRegistry());
        assertNotNull(autonomy);
        UUID id = uuid(1);
        Citizen citizen = new Citizen(id, "Alice", false, List.of(), "", 1f, 2f, 0, 0f);

        assertFalse(autonomy.survivalEnabled());
        assertEquals(List.of(), autonomy.members(id));
        assertEquals(List.of(), autonomy.members(null));
        assertNull(autonomy.goal(citizen, 1_000L, null, new CitizenIndex(), activity -> true));
        assertDoesNotThrow(() -> autonomy.danger(id, 3, 4, 1_000L));
    }

    @Test
    void survivalWrappersTrackAcceptedGroupAndSurvivalToggle() throws Exception {
        Autonomy autonomy = Autonomy.create(yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: true
                """), new RoutineRegistry());
        assertNotNull(autonomy);
        UUID firstId = uuid(1);
        UUID secondId = uuid(2);
        Citizen first = new Citizen(firstId, "Wanderer1", false, List.of(), "", 1f, 2f, 0, 0f);
        Citizen second = new Citizen(secondId, "Wanderer2", false, List.of(), "", 2f, 2f, 0, 0f);
        autonomy.accepted(List.of(first, second), 1_000L);

        assertTrue(autonomy.survivalEnabled());
        assertEquals(List.of(firstId, secondId), autonomy.members(firstId));
        assertEquals(List.of(firstId, secondId), autonomy.members(secondId));
        assertDoesNotThrow(() -> autonomy.danger(firstId, 5, 6, 2_000L));
        autonomy.forget(firstId);
        assertEquals(List.of(secondId), autonomy.members(secondId));

        Autonomy disabledSurvival = Autonomy.create(yaml("""
                population:
                  enabled: true
                  survival:
                    enabled: false
                """), new RoutineRegistry());
        assertNotNull(disabledSurvival);
        assertFalse(disabledSurvival.survivalEnabled());
        assertNull(disabledSurvival.goal(first, 1_000L, null, new CitizenIndex(),
                activity -> true));
    }

    @Test
    void retreatAttemptsAreThrottledPreservedByInterruptAndClearedByForget() throws Exception {
        Autonomy autonomy = Autonomy.create(yaml("""
                autonomy:
                  enabled: true
                population:
                  enabled: false
                """), new RoutineRegistry());
        assertNotNull(autonomy);
        UUID id = uuid(1);

        assertFalse(autonomy.retreatPaused(id, 1_000L));
        autonomy.retreatAttempted(id, 1_000L);
        assertTrue(autonomy.retreatPaused(id, 1_000L));
        assertTrue(autonomy.retreatPaused(id, 1_999L));
        assertFalse(autonomy.retreatPaused(id, 2_000L));

        autonomy.retreatAttempted(id, 3_000L);
        autonomy.interrupt(id);
        assertTrue(autonomy.retreatPaused(id, 3_000L));
        assertFalse(autonomy.retreatPaused(id, 4_000L));

        autonomy.retreatAttempted(id, 4_000L);
        autonomy.forget(id);
        assertFalse(autonomy.retreatPaused(id, 4_000L));
        autonomy.retreatAttempted(null, 5_000L);
        assertFalse(autonomy.retreatPaused(null, 5_000L));
    }

    private static UUID uuid(int suffix) {
        return UUID.fromString("00000000-0000-0000-0000-" + String.format("%012d", suffix));
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }
}
