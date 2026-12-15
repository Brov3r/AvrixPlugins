package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.api.CitizensApi;
import io.github.brov3r.citizens.api.CitizensApiImpl;
import io.github.brov3r.citizens.api.DialogueRegistry;
import io.github.brov3r.citizens.api.RoutineRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenPersonalityApiTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void unavailableAndClosedServiceReturnSafeResults() throws Exception {
        CitizensApi unavailable = new CitizensApiImpl(() -> null, new DialogueRegistry());
        UUID unknown = UUID.randomUUID();

        assertTrue(unavailable.personality(unknown).isEmpty());
        assertFalse(unavailable.setPersonality(unknown, "example:guard"));
        assertFalse(unavailable.resetPersonality(unknown));
        assertTrue(unavailable.personalities().isEmpty());
        assertFalse(unavailable.registerPersonality(new Object(), "example:guard",
                yaml("dialogue: \"example:guard\"")));
        assertEquals(0, unavailable.unregisterPersonalities(new Object()));

        Path file = directory.resolve("closed-api.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000401");
        Citizen alice = new Citizen(id, "Alice", false, List.of(), "", 1f, 2f, 0, 0f);
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "ClosedApiWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));
            AtomicReference<CitizenService> reference = new AtomicReference<>(service);
            CitizensApi api = new CitizensApiImpl(reference::get, new DialogueRegistry());
            assertTrue(service.personality(null).isEmpty());
            assertFalse(service.setPersonality(null, null));
            assertFalse(service.resetPersonality(null));

            service.close();
            assertTrue(api.personality(id).isEmpty());
            assertFalse(api.setPersonality(id, "example:guard"));
            assertFalse(api.resetPersonality(id));
            assertTrue(api.personalities().isEmpty());
            assertFalse(api.registerPersonality(new Object(), "example:guard",
                    yaml("dialogue: \"example:guard\"")));
            assertEquals(0, api.unregisterPersonalities(new Object()));
        }
    }

    @Test
    void registerOwnershipUpdateReadSetAndResetWorkThroughApi() throws Exception {
        Path file = directory.resolve("registry-api.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000402");
        Citizen alice = new Citizen(id, "Alice", false, List.of(), "", 1f, 2f, 0, 0f);
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "RegistryApiWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));
            CitizensApi api = new CitizensApiImpl(() -> service, new DialogueRegistry());
            Object owner = new Object();
            Object other = new Object();

            assertTrue(api.registerPersonality(owner, "example:guard", yaml("""
                    dialogue: "example:guard"
                    gait: sneak
                    wanderIntervalSeconds: 5
                    """)));
            assertEquals("example:guard",
                    api.personalities().get("example:guard").node("dialogue").getString());
            assertEquals("sneak",
                    api.personalities().get("example:guard").node("gait").getString());
            assertFalse(api.registerPersonality(other, "example:guard",
                    yaml("dialogue: \"example:other\"")));
            assertTrue(api.registerPersonality(owner, "example:guard", yaml("""
                    dialogue: "example:other"
                    gait: run
                    wanderIntervalSeconds: 9
                    """)));
            assertEquals("example:other",
                    api.personalities().get("example:guard").node("dialogue").getString());
            assertEquals("run",
                    api.personalities().get("example:guard").node("gait").getString());
            assertTrue(api.registerPersonality(owner, "example:second",
                    yaml("dialogue: \"example:second\"")));
            assertTrue(api.registerPersonality(other, "example:third",
                    yaml("dialogue: \"example:third\"")));

            assertTrue(api.personality(id).isEmpty());
            assertFalse(api.setPersonality(id, "example:missing"));
            assertTrue(api.setPersonality(id, "example:guard"));
            assertEquals(Optional.of("example:guard"), api.personality(id));
            Citizen assigned = api.find(id).orElseThrow();
            assertEquals("example:guard", assigned.personalityId());
            assertEquals("example:other", service.personalityDialogue(id));
            assertTrue(api.resetPersonality(id));
            assertEquals("", service.find("Alice").personalityId());
            assertTrue(api.personality(id).isEmpty());
            assertNull(service.personalityDialogue(id));
            assertFalse(api.resetPersonality(UUID.randomUUID()));

            assertEquals(2, api.unregisterPersonalities(owner));
            assertFalse(api.personalities().containsKey("example:guard"));
            assertFalse(api.personalities().containsKey("example:second"));
            assertTrue(api.personalities().containsKey("example:third"));
            service.close();
        }
    }

    @Test
    void persistedLatestIdAndTemporaryAssignmentIsNotStored() throws Exception {
        Path file = directory.resolve("persisted-api.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000403");
        UUID temporaryId = UUID.fromString("00000000-0000-0000-0000-000000000404");
        Citizen alice = new Citizen(id, "Alice", false, List.of(), "", 1f, 2f, 0, 0f);
        Citizen temporary = new Citizen(temporaryId, "Wanderer1", false, List.of(), "",
                5.5f, 6.5f, 0, 0f);
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: true
                """);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "PersistedApiWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), candidate -> false);
            CitizensApi api = new CitizensApiImpl(() -> service, new DialogueRegistry());
            Object owner = new Object();

            assertTrue(api.registerPersonality(owner, "example:first",
                    yaml("dialogue: \"example:first\"")));
            assertTrue(api.registerPersonality(owner, "example:latest",
                    yaml("dialogue: \"example:latest\"")));
            assertTrue(api.setPersonality(id, "example:first"));
            assertTrue(api.setPersonality(id, "example:latest"));
            assertEquals(Optional.of("example:latest"), api.personality(id));

            service.insertTemporaryGroup(List.of(temporary), 1_000L);
            assertTrue(api.setPersonality(temporaryId, "example:latest"));
            Citizen temporaryStored = service.find("Wanderer1");
            assertEquals("example:latest", temporaryStored.personalityId());
            assertEquals("example:latest", service.personalityDialogue(temporaryId));

            service.close();
            List<Citizen> saved = await(store.load());
            assertEquals(1, saved.size());
            assertEquals("Alice", saved.get(0).name());
            assertEquals("example:latest", saved.get(0).personalityId());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "PersistedApiWorld", 1);
            List<Citizen> reopened = await(store.load());
            assertEquals(1, reopened.size());
            assertEquals("example:latest", reopened.get(0).personalityId());
        }
    }

    @Test
    void disabledPopulationGuardRejectsInsertion() throws Exception {
        Path file = directory.resolve("guard-api.db");
        UUID persistentId = UUID.fromString("00000000-0000-0000-0000-000000000405");
        UUID temporaryId = UUID.fromString("00000000-0000-0000-0000-000000000406");
        Citizen alice = new Citizen(persistentId, "Alice", false, List.of(), "", 1f, 2f, 0, 0f);
        Citizen temporary = new Citizen(temporaryId, "Wanderer1", false, List.of(), "",
                5.5f, 6.5f, 0, 0f);
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: true
                population:
                  enabled: false
                """);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "GuardApiWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), candidate -> false);
            service.insertTemporaryGroup(List.of(temporary), 1_000L);
            assertNull(service.find("Wanderer1"));
            assertTrue(service.personality(temporaryId).isEmpty());
            service.close();
            service.insertTemporaryGroup(List.of(temporary), 1_000L);
            assertTrue(service.personality(temporaryId).isEmpty());
        }
    }

    @Test
    void yamlResolutionKeepsAssignedDialogueWhenAutomaticDisabled() throws Exception {
        Path file = directory.resolve("yaml-api.db");
        UUID aliceId = UUID.fromString("00000000-0000-0000-0000-000000000407");
        UUID bobId = UUID.fromString("00000000-0000-0000-0000-000000000408");
        Citizen alice = new Citizen(aliceId, "Alice", false, List.of(), "", 1f, 2f, 0, 0f);
        Citizen bob = new Citizen(bobId, "Bob", false, List.of(), "", 3f, 4f, 0, 0f);
        ConfigurationNode root = yaml("""
                autonomy:
                  enabled: false
                population:
                  enabled: false
                personalities:
                  bindings:
                    Alice: "citizens:friendly"
                  profiles:
                    "citizens:friendly":
                      dialogue: "citizens:talkative"
                      gait: sneak
                      schedule:
                        - from: "24:00"
                          steps:
                            - move: [1, 0, 0]
                    "citizens:chatty":
                      dialogue: "citizens:chatty"
                """);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "YamlApiWorld", 1);
            await(store.save(List.of(alice, bob)));
            CitizenService service = new CitizenService(store, await(store.load()), root,
                    new RoutineRegistry(), candidate -> false);
            CitizensApi api = new CitizensApiImpl(() -> service, new DialogueRegistry());

            assertEquals(Optional.of("citizens:friendly"), api.personality(aliceId));
            assertEquals("citizens:talkative", service.personalityDialogue(aliceId));
            assertTrue(api.setPersonality(bobId, "citizens:chatty"));
            assertEquals(Optional.of("citizens:chatty"), api.personality(bobId));
            assertEquals("citizens:chatty", service.personalityDialogue(bobId));
            assertFalse(api.registerPersonality(new Object(), "citizens:friendly",
                    yaml("dialogue: \"citizens:other\"")));
            assertTrue(api.resetPersonality(bobId));
            assertTrue(api.personality(bobId).isEmpty());
            assertNull(service.personalityDialogue(bobId));
            service.close();
        }
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
