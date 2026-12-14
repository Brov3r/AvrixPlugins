package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.api.RoutineRegistry;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutonomyTest {

    @Test
    void disabledByDefaultAndFlagsAreIndependent() throws Exception {
        Autonomy disabled = new Autonomy(yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: false
                """), new RoutineRegistry());
        assertFalse(disabled.routinesEnabled());
        assertFalse(disabled.populationEnabled());
        assertFalse(disabled.enabled());
        assertFalse(disabled.due(1_000L));

        Autonomy populationOnly = new Autonomy(yaml("""
                autonomy:
                  enabled: false
                  radius: 12
                  decisions: 2
                  maxPaths: 1
                  intervalMillis: 100
                  pauseSeconds: 2
                population:
                  enabled: true
                """), new RoutineRegistry());
        assertFalse(populationOnly.routinesEnabled());
        assertTrue(populationOnly.populationEnabled());
        assertTrue(populationOnly.enabled());
        assertEquals(12, populationOnly.radius());
        assertEquals(2, populationOnly.decisions());
        assertEquals(1, populationOnly.maxPaths());
        assertEquals(100L, populationOnly.intervalMillis());
        assertEquals(2, populationOnly.pauseSeconds());

        Autonomy routinesOnly = new Autonomy(yaml("""
                autonomy:
                  enabled: true
                population:
                  enabled: false
                """), new RoutineRegistry());
        assertTrue(routinesOnly.routinesEnabled());
        assertFalse(routinesOnly.populationEnabled());
        assertTrue(routinesOnly.enabled());
    }

    @Test
    void planRoundRobinsActiveIdentifiersAndHonorsBudgets() throws Exception {
        Autonomy autonomy = new Autonomy(yaml("""
                autonomy:
                  enabled: false
                  decisions: 2
                  maxPaths: 1
                  intervalMillis: 100
                population:
                  enabled: true
                """), new RoutineRegistry());
        UUID first = uuid(1);
        UUID second = uuid(2);
        UUID third = uuid(3);
        List<UUID> active = List.of(first, second, third);

        assertTrue(autonomy.due(1_000L));
        Autonomy.Plan firstPlan = autonomy.planCycle(active, 1_000L, 0);
        assertEquals(List.of(first, second), firstPlan.candidates());
        assertTrue(autonomy.claim(firstPlan));
        assertFalse(autonomy.due(1_099L));
        assertTrue(autonomy.due(1_100L));

        Autonomy.Plan secondPlan = autonomy.planCycle(active, 1_100L, 0);
        assertEquals(List.of(third, first), secondPlan.candidates());
        assertTrue(autonomy.claim(secondPlan));

        Autonomy.Plan noPathBudget = autonomy.planCycle(active, 1_200L, 1);
        assertTrue(noPathBudget.candidates().isEmpty());
        assertFalse(autonomy.claim(firstPlan));
    }

    @Test
    void pauseBackoffDeactivateAndForgetUseConfiguredSeconds() throws Exception {
        Autonomy autonomy = new Autonomy(yaml("""
                autonomy:
                  enabled: true
                  pauseSeconds: 2
                """), new RoutineRegistry());
        UUID id = uuid(1);

        autonomy.pause(id, 10_000L);
        assertTrue(autonomy.paused(id, 10_000L));
        assertTrue(autonomy.paused(id, 11_999L));
        assertFalse(autonomy.paused(id, 12_000L));

        autonomy.finished(id, false, 10_000L);
        assertTrue(autonomy.backedOff(id, 11_999L));
        assertFalse(autonomy.backedOff(id, 12_000L));
        autonomy.finished(id, false, 12_000L);
        assertTrue(autonomy.backedOff(id, 15_999L));
        assertFalse(autonomy.backedOff(id, 16_000L));

        autonomy.finished(id, true, 16_000L);
        assertFalse(autonomy.backedOff(id, 16_000L));
        autonomy.finished(id, false, 20_000L);
        assertTrue(autonomy.backedOff(id, 21_999L));
        assertFalse(autonomy.backedOff(id, 22_000L));

        autonomy.deactivate(id, 30_000L);
        assertTrue(autonomy.paused(id, 30_000L));
        assertFalse(autonomy.paused(id, 32_000L));

        autonomy.pause(id, 40_000L);
        autonomy.finished(id, false, 40_000L);
        autonomy.forget(id);
        assertFalse(autonomy.paused(id, 40_000L));
        assertFalse(autonomy.backedOff(id, 40_000L));
    }

    @Test
    void temporaryGroupTracksAcceptedIdentifiersWithoutTouchingPersistence() throws Exception {
        Autonomy autonomy = new Autonomy(yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: true
                """), new RoutineRegistry());
        UUID id = uuid(1);
        Citizen wanderer = new Citizen(id, "Wanderer1", false, List.of(), "", 0f, 0f, 0, 0f);
        Citizen normal = new Citizen(uuid(2), "Alice", false, List.of(), "", 0f, 0f, 0, 0f);

        autonomy.accepted(List.of(wanderer), 1_000L);
        assertTrue(autonomy.temporary(id));
        assertFalse(autonomy.temporary(normal.id()));
        assertTrue(autonomy.firstShowAllowed(normal));
        assertFalse(autonomy.firstShowAllowed(wanderer));

        List<UUID> expired = autonomy.expired(2_000L, new CitizenIndex());
        assertEquals(List.of(id), expired);
        assertTrue(autonomy.temporary(id));

        autonomy.forget(id);
        assertFalse(autonomy.temporary(id));
    }

    @Test
    void minuteOfDayNormalizesGameTimeHours() {
        assertEquals(0, Autonomy.minuteOfDay(0f));
        assertEquals(750, Autonomy.minuteOfDay(12.5f));
        assertEquals(1_439, Autonomy.minuteOfDay(23.999f));
        assertEquals(0, Autonomy.minuteOfDay(24f));
        assertEquals(1_380, Autonomy.minuteOfDay(-1f));
        assertEquals(0, Autonomy.minuteOfDay(Float.NaN));
    }

    private static UUID uuid(long value) {
        return new UUID(0x100L, value);
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }
}
