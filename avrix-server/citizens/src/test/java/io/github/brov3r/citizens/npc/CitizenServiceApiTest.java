package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import io.github.brov3r.citizens.api.CitizensEvents;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenServiceApiTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void getAndNearbyQueryIndexAndRespectClosedState() throws Exception {
        Path file = directory.resolve("query.db");
        Citizen alice = citizen(UUID.fromString("00000000-0000-0000-0000-000000000501"),
                "Alice", 0.5f, 0.5f);
        Citizen bob = citizen(UUID.fromString("00000000-0000-0000-0000-000000000502"),
                "Bob", 5.5f, 5.5f);
        Citizen carol = citizen(UUID.fromString("00000000-0000-0000-0000-000000000503"),
                "Carol", 50.5f, 50.5f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "QueryWorld", 1);
            await(store.save(List.of(alice, bob, carol)));
            CitizenService service = new CitizenService(store, await(store.load()));

            assertEquals(alice, service.get(alice.id()));
            assertNull(service.get(null));
            assertNull(service.get(UUID.randomUUID()));

            List<Citizen> nearby = service.nearby(0.5f, 0.5f, 5);
            assertEquals(2, nearby.size());
            assertTrue(nearby.contains(alice));
            assertTrue(nearby.contains(bob));
            assertFalse(nearby.contains(carol));
            assertThrows(UnsupportedOperationException.class, () -> nearby.add(carol));
            assertTrue(service.nearby(0.5f, 0.5f, -1).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> service.nearby(Float.NaN, 0f, 1));

            service.close();
            assertNull(service.get(alice.id()));
            assertTrue(service.nearby(0.5f, 0.5f, 5).isEmpty());
        }
    }

    @Test
    void dismissUsesRemovalPathAndPublishesRemovedSnapshot() throws Exception {
        Path file = directory.resolve("dismiss.db");
        Citizen alice = citizen(UUID.fromString("00000000-0000-0000-0000-000000000504"),
                "Alice", 1.0f, 2.0f);
        EventRecorder recorder = new EventRecorder();
        EventManager.register(recorder);
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "DismissWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));

            assertTrue(service.dismiss(alice.id()));
            assertNull(service.get(alice.id()));
            assertFalse(service.dismiss(alice.id()));
            assertFalse(service.dismiss(null));
            assertEquals(List.of(alice), recorder.removed);

            service.close();
            assertFalse(service.dismiss(alice.id()));
            assertTrue(await(store.load()).isEmpty());
        } finally {
            EventManager.unregister(recorder);
        }
    }

    @Test
    void spawnRejectsNullClosedAndActiveDuplicatesBeforeItemValidation() throws Exception {
        Path file = directory.resolve("spawn-duplicates.db");
        Citizen alice = citizen(UUID.fromString("00000000-0000-0000-0000-000000000505"),
                "Alice", 1.0f, 2.0f);
        Citizen duplicateId = citizen(alice.id(), "Other", 3.0f, 4.0f);
        Citizen duplicateName = citizen(UUID.randomUUID(), "aLiCe", 5.0f, 6.0f);
        Citizen fresh = citizen(UUID.randomUUID(), "Fresh", 7.0f, 8.0f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "DuplicateWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));

            assertFalse(service.spawn(null));
            assertFalse(service.spawn(duplicateId));
            assertFalse(service.spawn(duplicateName));

            service.close();
            assertFalse(service.spawn(fresh));
        }
    }

    @Test
    void spawnRejectsPendingDeletionByIdentifierAndName() throws Exception {
        Path file = directory.resolve("spawn-pending-delete.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000506");
        Citizen gone = citizen(id, "Gone", 1.0f, 2.0f);
        Citizen sameId = citizen(id, "Other", 3.0f, 4.0f);
        Citizen sameName = citizen(UUID.randomUUID(), "gone", 5.0f, 6.0f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "PendingDeleteWorld", 1);
            await(store.save(List.of(gone)));
            CitizenService service = new CitizenService(store, await(store.load()));

            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            CompletableFuture<Void> blocker = database.submit(connection -> {
                entered.countDown();
                try {
                    if (!release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                        throw new SQLException("Timed out while blocking database worker");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLException("Interrupted while blocking database worker", e);
                }
                return null;
            });
            try {
                assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
                assertTrue(service.remove("Gone").contains("Gone"));
                assertFalse(service.spawn(sameId));
                assertFalse(service.spawn(sameName));
            } finally {
                release.countDown();
            }
            await(blocker);
            service.close();
        }
    }

    @Test
    void spawnRejectsPendingDeathByIdentifierAndName() throws Exception {
        Path file = directory.resolve("spawn-pending-death.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000507");
        Citizen alice = new Citizen(id, "Alice", true, List.of(), "", 1.0f, 2.0f, 0, 0.0f,
                Gait.WALK, true, true, 25, List.of());
        Citizen sameId = citizen(id, "Other", 3.0f, 4.0f);
        Citizen sameName = citizen(UUID.randomUUID(), "Alice", 5.0f, 6.0f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "PendingDeathWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));

            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            CompletableFuture<Void> blocker = database.submit(connection -> {
                entered.countDown();
                try {
                    if (!release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                        throw new SQLException("Timed out while blocking database worker");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLException("Interrupted while blocking database worker", e);
                }
                return null;
            });
            long now = System.nanoTime() / 1_000_000L;
            try {
                assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
                service.damage(id, CombatMemory.Source.PLAYER, (short) 3, 1.0f, 2.0f, 0,
                        now, false);
                assertNull(service.get(id));
                assertFalse(service.spawn(sameId));
                assertFalse(service.spawn(sameName));
            } finally {
                release.countDown();
            }
            await(blocker);
            service.close();
        }
    }

    @Test
    void damagePublishesSnapshotAndAllowsReentrantDismiss() throws Exception {
        Path file = directory.resolve("damaged-event.db");
        Citizen alice = new Citizen(UUID.fromString("00000000-0000-0000-0000-000000000508"),
                "Alice", true, List.of(), "", 1.0f, 2.0f, 0, 0.0f,
                Gait.WALK, true, true, 100, List.of());
        Citizen bob = citizen(UUID.fromString("00000000-0000-0000-0000-000000000509"),
                "Bob", 5.0f, 6.0f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "DamageEventWorld", 1);
            await(store.save(List.of(alice, bob)));
            CitizenService service = new CitizenService(store, await(store.load()));
            EventRecorder recorder = new EventRecorder();
            recorder.onDamaged = ignored -> service.dismiss(bob.id());
            EventManager.register(recorder);
            try {
                long now = System.nanoTime() / 1_000_000L;
                service.damage(alice.id(), CombatMemory.Source.PLAYER, (short) 4,
                        1.0f, 2.0f, 0, now, false);

                assertEquals(1, recorder.damaged.size());
                assertEquals(alice.id(), recorder.damaged.get(0).id());
                assertEquals(75, recorder.damaged.get(0).health());
                assertEquals(1, recorder.removed.size());
                assertEquals(bob.id(), recorder.removed.get(0).id());
                assertNull(service.get(bob.id()));
            } finally {
                EventManager.unregister(recorder);
            }
            service.close();
        }
    }

    @Test
    void lethalDamagePublishesDiedWithoutDamaged() throws Exception {
        Path file = directory.resolve("died-event.db");
        Citizen alice = new Citizen(UUID.fromString("00000000-0000-0000-0000-000000000510"),
                "Alice", true, List.of(), "", 1.0f, 2.0f, 0, 0.0f,
                Gait.WALK, true, true, 25, List.of());

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "DiedEventWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));
            EventRecorder recorder = new EventRecorder();
            EventManager.register(recorder);
            try {
                long now = System.nanoTime() / 1_000_000L;
                service.damage(alice.id(), CombatMemory.Source.PLAYER, (short) 5,
                        1.0f, 2.0f, 0, now, false);

                assertTrue(recorder.damaged.isEmpty());
                assertTrue(recorder.removed.isEmpty());
                assertEquals(List.of(alice), recorder.died);
                assertNull(service.get(alice.id()));
            } finally {
                EventManager.unregister(recorder);
            }
            service.close();
        }
    }

    private static Citizen citizen(UUID id, String name, float x, float y) {
        return new Citizen(id, name, false, List.of(), "", x, y, 0, 0.0f);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private static final class EventRecorder {
        private final List<Citizen> removed = new ArrayList<>();
        private final List<Citizen> damaged = new ArrayList<>();
        private final List<Citizen> died = new ArrayList<>();
        private Consumer<Citizen> onDamaged;

        @SubscribeEvent(CitizensEvents.REMOVED)
        private void onRemoved(Citizen citizen) {
            removed.add(citizen);
        }

        @SubscribeEvent(CitizensEvents.DAMAGED)
        private void onDamaged(Citizen citizen) {
            damaged.add(citizen);
            if (onDamaged != null) {
                onDamaged.accept(citizen);
            }
        }

        @SubscribeEvent(CitizensEvents.DIED)
        private void onDied(Citizen citizen) {
            died.add(citizen);
        }
    }
}
