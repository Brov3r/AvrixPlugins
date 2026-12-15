package io.github.brov3r.citizens.api;

import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import io.github.brov3r.citizens.npc.Citizen;
import io.github.brov3r.citizens.npc.CitizenService;
import io.github.brov3r.citizens.npc.CitizenStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenCombatApiTest {

    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void unavailableClosedAndInvalidRequestsReturnSafeResults() throws Exception {
        CitizensApi unavailable = new CitizensApiImpl(() -> null, new DialogueRegistry());
        UUID unknown = UUID.randomUUID();

        assertFalse(unavailable.attackZombie(unknown, null));
        assertFalse(unavailable.attackPlayer(unknown, null));
        assertFalse(unavailable.attackCitizen(unknown, unknown));
        assertFalse(unavailable.guard(unknown, 1, 2, 0, 4));
        assertFalse(unavailable.clearGuard(unknown));
        assertFalse(unavailable.healing(unknown));

        Path file = directory.resolve("combat-api-safe.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000801");
        Citizen alice = citizen(id, "Alice", 1f, 2f);
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "CombatApiSafeWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));
            AtomicReference<CitizenService> reference = new AtomicReference<>(service);
            CitizensApi api = new CitizensApiImpl(reference::get, new DialogueRegistry());
            try {
                assertFalse(api.attackZombie(null, null));
                assertFalse(api.attackZombie(id, null));
                assertFalse(api.attackPlayer(null, null));
                assertFalse(api.attackPlayer(id, null));
                assertFalse(api.attackCitizen(null, id));
                assertFalse(api.attackCitizen(id, null));
                assertFalse(api.attackCitizen(id, id));
                assertFalse(api.guard(null, 1, 2, 0, 4));
                assertFalse(api.guard(id, 1, 2, 0, 0));
                assertFalse(api.guard(id, 1, 2, 0, 9));
                assertFalse(api.guard(unknown, 1, 2, 0, 4));
                assertFalse(api.clearGuard(null));
                assertFalse(api.clearGuard(unknown));
                assertFalse(api.healing(null));
                assertFalse(api.healing(unknown));
            } finally {
                service.close();
            }
            assertFalse(api.attackCitizen(id, unknown));
            assertFalse(api.guard(id, 1, 2, 0, 4));
            assertFalse(api.clearGuard(id));
            assertFalse(api.healing(id));
        }
    }

    @Test
    void dormantDisabledCitizenRejectsCombatAndHealingWhileEnabledGuardIsSessionScoped()
            throws Exception {
        Path file = directory.resolve("combat-api-dormant.db");
        UUID enabledId = UUID.fromString("00000000-0000-0000-0000-000000000802");
        UUID disabledId = UUID.fromString("00000000-0000-0000-0000-000000000803");
        Citizen enabled = citizen(enabledId, "Enabled", 10f, 20f).withHealth(50)
                .withPersonalityId("example:guard");
        Citizen disabled = citizen(disabledId, "Disabled", 12f, 20f)
                .withPersonalityId("example:pacifist");
        ConfigurationNode root = combatConfig();

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "CombatApiDormantWorld", 1);
            await(store.save(List.of(enabled, disabled)));
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), candidate -> false);
            CitizensApi api = new CitizensApiImpl(() -> service, new DialogueRegistry());
            EventRecorder recorder = new EventRecorder();
            EventManager.register(recorder);
            try {
                assertFalse(api.attackCitizen(enabledId, disabledId));
                assertFalse(api.healing(enabledId));
                assertFalse(api.attackCitizen(disabledId, enabledId));
                assertFalse(api.guard(disabledId, 10, 20, 0, 4));
                assertFalse(api.clearGuard(disabledId));
                assertFalse(api.healing(disabledId));

                assertFalse(api.guard(enabledId, 10, 20, 0, 0));
                assertFalse(api.guard(enabledId, 10, 20, 0, 9));
                assertTrue(api.guard(enabledId, 10, 20, 0, 8));
                service.tick();
                assertTrue(api.clearGuard(enabledId));
                assertFalse(api.clearGuard(enabledId));
                assertTrue(api.guard(enabledId, 11, 21, 0, 1));
                assertTrue(api.clearGuard(enabledId));
                assertTrue(recorder.attacked.isEmpty());
                assertTrue(recorder.healed.isEmpty());
                assertEquals(50, api.find(enabledId).orElseThrow().health());
            } finally {
                EventManager.unregister(recorder);
                service.close();
            }
        }
    }

    @Test
    void dormantManualBandageActivityIsRejectedWithoutHealingOrHealedEvent() throws Exception {
        Path file = directory.resolve("combat-api-bandage.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000804");
        Citizen alice = citizen(id, "Alice", 10f, 20f).withHealth(50)
                .withPersonalityId("example:guard");

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "CombatApiBandageWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()), combatConfig(),
                    new RoutineRegistry(), candidate -> false);
            CitizensApi api = new CitizensApiImpl(() -> service, new DialogueRegistry());
            EventRecorder recorder = new EventRecorder();
            EventManager.register(recorder);
            try {
                assertEquals(ActivityResult.REFUSED, api.perform(id, CitizenActivity.BANDAGE));
                assertEquals(ActivityResult.REFUSED,
                        api.perform(id, CitizenActivity.BANDAGE, null, false, 0L));
                assertEquals(50, api.find(id).orElseThrow().health());
                assertFalse(api.healing(id));
                assertTrue(recorder.healed.isEmpty());
            } finally {
                EventManager.unregister(recorder);
                service.close();
            }
        }
    }

    @Test
    void dynamicDisabledCombatProfileRejectsGuardAndUnregisterRestoresGlobalFallback()
            throws Exception {
        Path file = directory.resolve("combat-api-dynamic.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000805");
        Citizen alice = citizen(id, "Alice", 10f, 20f).withHealth(50);
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: true
                combat:
                  enabled: true
                healing:
                  enabled: true
                """);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "CombatApiDynamicWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), candidate -> false);
            CitizensApi api = new CitizensApiImpl(() -> service, new DialogueRegistry());
            Object owner = new Object();
            try {
                assertTrue(api.guard(id, 10, 20, 0, 4));
                assertTrue(api.clearGuard(id));

                assertTrue(api.registerPersonality(owner, "example:disabled", yaml("""
                        combat:
                          enabled: false
                        """)));
                assertTrue(api.setPersonality(id, "example:disabled"));
                assertEquals("example:disabled",
                        api.find(id).orElseThrow().personalityId());
                assertFalse(api.guard(id, 10, 20, 0, 4));

                assertEquals(1, api.unregisterPersonalities(owner));
                assertEquals("example:disabled",
                        api.find(id).orElseThrow().personalityId());
                assertTrue(api.guard(id, 10, 20, 0, 4));
                assertTrue(api.clearGuard(id));
            } finally {
                service.close();
            }
        }
    }

    @Test
    void populationOnlyConfigRejectsPermanentGuard() throws Exception {
        Path file = directory.resolve("combat-api-population.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000806");
        Citizen alice = citizen(id, "Alice", 10f, 20f);
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: true
                combat:
                  enabled: true
                healing:
                  enabled: true
                """);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "CombatApiPopulationWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), candidate -> false);
            CitizensApi api = new CitizensApiImpl(() -> service, new DialogueRegistry());
            try {
                assertFalse(api.guard(id, 10, 20, 0, 4));
                assertFalse(api.clearGuard(id));
            } finally {
                service.close();
            }
        }
    }

    private static ConfigurationNode combatConfig() throws Exception {
        return yaml("""
                autonomy:
                  enabled: true
                combat:
                  enabled: true
                healing:
                  enabled: true
                personalities:
                  profiles:
                    "example:guard":
                      combat:
                        enabled: true
                      healing:
                        enabled: true
                    "example:pacifist":
                      combat:
                        enabled: false
                      healing:
                        enabled: false
                """);
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }

    private static Citizen citizen(UUID id, String name, float x, float y) {
        return new Citizen(id, name, false, List.of(), "", x, y, 0, 0.0f);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private static final class EventRecorder {
        private final List<Citizen> attacked = new ArrayList<>();
        private final List<Citizen> healed = new ArrayList<>();

        @SubscribeEvent(CitizensEvents.ATTACKED)
        private void onAttacked(Citizen citizen) {
            attacked.add(citizen);
        }

        @SubscribeEvent(CitizensEvents.HEALED)
        private void onHealed(Citizen citizen) {
            healed.add(citizen);
        }
    }
}
