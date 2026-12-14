package io.github.brov3r.citizens.api;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.npc.Citizen;
import io.github.brov3r.citizens.npc.CitizenService;
import io.github.brov3r.citizens.npc.CitizenStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizensApiImplTest {

    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void unavailableServiceReturnsSafeEmptyAndFalseResults() {
        DialogueRegistry dialogues = new DialogueRegistry();
        CitizensApi api = new CitizensApiImpl(() -> null, dialogues);
        Citizen citizen = citizen(UUID.randomUUID(), "Alice", 1f, 2f);

        assertFalse(api.ready());
        assertTrue(api.find(citizen.id()).isEmpty());
        assertTrue(api.find("Alice").isEmpty());
        assertTrue(api.findVisibleByOnlineId((short) 1, null).isEmpty());
        assertEquals(List.of(), api.nearby(1f, 2f, 10));
        assertFalse(api.spawn(citizen));
        assertFalse(api.moveTo(citizen.id(), 3, 4));
        assertFalse(api.startDialogue(null, citizen.id()));
        assertFalse(api.dismiss(citizen.id()));
        assertSame(dialogues, api.dialogues());
        assertNotNull(api.interactions());
    }

    @Test
    void startDialogueRejectsNullPlayerBeforeAccessingServices() {
        DialogueRegistry dialogues = new DialogueRegistry();
        CitizensApi api = new CitizensApiImpl(
                () -> {
                    throw new AssertionError("Citizen service supplier must not be invoked");
                },
                dialogues,
                () -> {
                    throw new AssertionError("Dialogue service supplier must not be invoked");
                });

        assertFalse(api.startDialogue(null, UUID.randomUUID()));
        assertFalse(api.startDialogue(null, null));
    }

    @Test
    void constructorRejectsNullDialogueServiceSupplier() {
        assertThrows(NullPointerException.class,
                () -> new CitizensApiImpl(() -> null, new DialogueRegistry(), null));
    }

    @Test
    void interactionsRegistryIsStableAcrossCallsAndIndependentPerApiInstance() {
        DialogueRegistry dialogues = new DialogueRegistry();
        CitizensApi api = new CitizensApiImpl(() -> null, dialogues);

        InteractionRegistry interactions = api.interactions();

        assertNotNull(interactions);
        assertSame(interactions, api.interactions());
        assertSame(interactions, api.interactions());
        assertNotSame(interactions, new CitizensApiImpl(() -> null, dialogues).interactions());
    }

    @Test
    void routinesRegistryIsStableAcrossCallsAndIndependentPerApiInstance() {
        DialogueRegistry dialogues = new DialogueRegistry();
        CitizensApi api = new CitizensApiImpl(() -> null, dialogues);

        RoutineRegistry routines = api.routines();

        assertNotNull(routines);
        assertSame(routines, api.routines());
        assertSame(routines, api.routines());
        assertNotSame(routines, new CitizensApiImpl(() -> null, dialogues).routines());
    }

    @Test
    void delegatesToPublishedServiceUntilSupplierClears() throws Exception {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000201");
        Citizen alice = citizen(id, "Alice", 12.5f, -4.25f);
        AtomicReference<CitizenService> reference = new AtomicReference<>();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("api.db"))) {
            CitizenStore store = new CitizenStore(database, "ApiWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));
            try {
                reference.set(service);
                CitizensApi api = new CitizensApiImpl(reference::get, new DialogueRegistry());
                InteractionRegistry interactions = api.interactions();

                assertTrue(api.ready());
                assertEquals(Optional.of(alice), api.find(id));
                assertEquals(Optional.of(alice), api.find("alice"));
                assertTrue(api.find("Missing").isEmpty());
                assertEquals(List.of(alice), api.nearby(alice.x(), alice.y(), 2));
                assertTrue(api.nearby(alice.x(), alice.y(), -1).isEmpty());
                assertFalse(api.moveTo(UUID.randomUUID(), 1, 1));
                assertFalse(api.dismiss(UUID.randomUUID()));
                UUID spawnedId = UUID.fromString("00000000-0000-0000-0000-000000000202");
                Citizen spawned = citizen(spawnedId, "Bob", 30f, 40f);
                assertTrue(api.spawn(spawned));
                assertEquals(Optional.of(spawned), api.find(spawnedId));
                assertFalse(api.spawn(spawned));
                assertTrue(api.dismiss(id));
                assertTrue(api.find(id).isEmpty());
                assertFalse(api.dismiss(id));

                reference.set(null);
                assertFalse(api.ready());
                assertTrue(api.find(id).isEmpty());
                assertTrue(api.findVisibleByOnlineId((short) 1, null).isEmpty());
                assertEquals(List.of(), api.nearby(alice.x(), alice.y(), 2));
                assertFalse(api.spawn(alice));
                assertFalse(api.moveTo(id, 1, 1));
                assertFalse(api.dismiss(id));
                assertSame(interactions, api.interactions());
            } finally {
                service.close();
            }
        }
    }

    private static Citizen citizen(UUID id, String name, float x, float y) {
        return new Citizen(id, name, false, List.of(), "", x, y, 0, 0f);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
