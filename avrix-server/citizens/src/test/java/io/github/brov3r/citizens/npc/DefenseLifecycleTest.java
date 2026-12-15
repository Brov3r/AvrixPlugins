package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.EventManager;
import io.github.brov3r.citizens.api.RoutineRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefenseLifecycleTest {
    private static final String EVENT = "OnWeaponHitXp";
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void disabledAutonomyAndPopulationRegisterNoListenerEvenWithCombatAndHealingEnabled()
            throws Exception {
        assertListenerLifecycle("disabled-autonomy-population.db", """
                autonomy:
                  enabled: false
                population:
                  enabled: false
                combat:
                  enabled: true
                  protectLeader: true
                  allowPlayers: true
                healing:
                  enabled: true
                """, 0);
    }

    @Test
    void enabledAutonomyWithCombatDisabledRegistersNoListener() throws Exception {
        assertListenerLifecycle("combat-disabled.db", """
                autonomy:
                  enabled: true
                population:
                  enabled: false
                combat:
                  enabled: false
                  protectLeader: true
                  allowPlayers: true
                healing:
                  enabled: true
                """, 0);
    }

    @Test
    void enabledAutonomyWithoutLeaderProtectionRegistersNoListener() throws Exception {
        assertListenerLifecycle("protect-leader-disabled.db", """
                autonomy:
                  enabled: true
                population:
                  enabled: false
                combat:
                  enabled: true
                  protectLeader: false
                  allowPlayers: true
                healing:
                  enabled: true
                """, 0);
    }

    @Test
    void enabledAutonomyWithoutPlayerTargetingRegistersNoListener() throws Exception {
        assertListenerLifecycle("allow-players-disabled.db", """
                autonomy:
                  enabled: true
                population:
                  enabled: false
                combat:
                  enabled: true
                  protectLeader: true
                  allowPlayers: false
                healing:
                  enabled: true
                """, 0);
    }

    @Test
    void disabledFollowRegistersNoListenerEvenWithAutonomyCombatAndHealingEnabled()
            throws Exception {
        assertListenerLifecycle("follow-disabled.db", """
                follow:
                  enabled: false
                autonomy:
                  enabled: true
                population:
                  enabled: false
                combat:
                  enabled: true
                  protectLeader: true
                  allowPlayers: true
                healing:
                  enabled: true
                """, 0);
    }

    @Test
    void eligibleAutonomyRegistersOneListenerAtConstructionAndCloseRestoresBaseline()
            throws Exception {
        assertListenerLifecycle("defense-enabled.db", """
                autonomy:
                  enabled: true
                population:
                  enabled: false
                combat:
                  enabled: true
                  protectLeader: true
                  allowPlayers: true
                healing:
                  enabled: true
                """, 1);
    }

    private void assertListenerLifecycle(String databaseName, String config, int expectedDelta)
            throws Exception {
        Path file = directory.resolve(databaseName);
        ConfigurationNode root = yaml(config);
        int baseline = EventManager.getSubscriberCount(EVENT);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, databaseName, 1);
            assertTrue(await(store.load()).isEmpty());
            assertEquals(baseline, EventManager.getSubscriberCount(EVENT));

            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), id -> false);
            try {
                assertEquals(baseline + expectedDelta, EventManager.getSubscriberCount(EVENT));
            } finally {
                service.close();
            }

            assertEquals(baseline, EventManager.getSubscriberCount(EVENT));
            service.close();
            assertEquals(baseline, EventManager.getSubscriberCount(EVENT));
        }

        assertEquals(baseline, EventManager.getSubscriberCount(EVENT));
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
