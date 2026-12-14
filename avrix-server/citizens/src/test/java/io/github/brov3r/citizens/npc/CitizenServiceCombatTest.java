package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenServiceCombatTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void lethalDamagePersistsDeletionAndDropsCorpseOnce() throws Exception {
        Path file = directory.resolve("combat.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000401");
        Citizen alice = new Citizen(id, "Alice", true, List.of("Base.Shirt"), "Primary",
                1.0f, 2.0f, 0, 0.0f, Gait.WALK, true, false, 100, List.of("Base.Axe"));

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "CombatWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));
            List<Citizen> dropped = new ArrayList<>();
            service.setCorpseSink(dropped::add);

            String info = service.info("Alice");
            assertTrue(info.contains("mortal=false"));
            assertTrue(info.contains("health=100"));
            assertTrue(info.contains("loot=[Base.Axe]"));
            assertTrue(info.contains("reaction="));
            assertTrue(service.mortal("Alice", true).contains("Alice"));
            assertTrue(await(store.load()).get(0).mortal());

            long now = System.nanoTime() / 1_000_000L;
            service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 1.0f, 2.0f, 0, now, false);
            assertEquals(75, await(store.load()).get(0).health());

            service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 1.0f, 2.0f, 0,
                    now + 10, false);
            assertEquals(75, service.find("Alice").health());

            service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 1.0f, 2.0f, 0,
                    now + 300, false);
            assertEquals(50, await(store.load()).get(0).health());

            service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 1.0f, 2.0f, 0,
                    now + 600, false);
            assertEquals(25, await(store.load()).get(0).health());

            service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 1.0f, 2.0f, 0,
                    now + 900, false);
            assertNull(service.find("Alice"));
            assertTrue(await(store.load()).isEmpty());
            assertTrue(dropped.isEmpty());

            assertEquals(1, service.pollCorpses(now + 1000));
            assertEquals(1, dropped.size());
            assertEquals(id, dropped.get(0).id());
            assertEquals(25, dropped.get(0).health());

            assertEquals(0, service.pollCorpses(now + 1200));
            service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 1.0f, 2.0f, 0,
                    now + 1200, false);
            assertTrue(service.remove("Alice").contains("not found"));
            assertEquals(0, service.pollCorpses(now + 1500));
            assertEquals(1, dropped.size());
            service.close();
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "CombatWorld", 1);
            assertTrue(await(store.load()).isEmpty());
        }
    }

    @Test
    void deathDuringPreviousSaveKeepsCorpseAndSameNameRecreation() throws Exception {
        Path file = directory.resolve("recreate.db");
        UUID oldId = UUID.fromString("00000000-0000-0000-0000-000000000402");
        UUID newId = UUID.fromString("00000000-0000-0000-0000-000000000403");
        Citizen oldAlice = new Citizen(oldId, "Alice", true, List.of("Base.Shirt"), "Primary",
                1.0f, 2.0f, 0, 0.0f, Gait.WALK, true, true, 100, List.of());

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "RecreateWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(oldAlice)));
            CitizenService service = new CitizenService(store, await(store.load()));
            List<Citizen> dropped = new ArrayList<>();
            service.setCorpseSink(dropped::add);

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
                assertTrue(service.face("Alice", 0.5f).contains("Alice"));
                assertTrue(service.move("Alice", Gait.WALK).contains("Alice"));

                service.damage(oldId, CombatMemory.Source.PLAYER, (short) 9, 1.0f, 2.0f, 0,
                        now, false);
                service.damage(oldId, CombatMemory.Source.PLAYER, (short) 9, 1.0f, 2.0f, 0,
                        now + 300, false);
                service.damage(oldId, CombatMemory.Source.PLAYER, (short) 9, 1.0f, 2.0f, 0,
                        now + 600, false);
                service.damage(oldId, CombatMemory.Source.PLAYER, (short) 9, 1.0f, 2.0f, 0,
                        now + 900, false);
                assertNull(service.find("Alice"));

                Citizen newAlice = new Citizen(newId, "Alice", true, List.of("Base.Shirt"),
                        "Primary", 3.0f, 4.0f, 0, 0.0f, Gait.WALK, true, true, 100, List.of());
                indexOf(service).put(newAlice);
                assertTrue(service.move("Alice", Gait.RUN).contains("Alice"));
                assertEquals(newId, service.find("Alice").id());

                assertEquals(0, service.pollCorpses(now + 1000));
                assertTrue(dropped.isEmpty());
            } finally {
                release.countDown();
            }

            await(store.load());
            assertEquals(0, service.pollCorpses(now + 1200));

            List<Citizen> recreated = await(store.load());
            assertEquals(1, recreated.size());
            assertEquals(newId, recreated.get(0).id());
            assertEquals("Alice", recreated.get(0).name());
            assertEquals(Gait.RUN, recreated.get(0).gait());

            assertEquals(1, service.pollCorpses(now + 1400));
            assertEquals(1, dropped.size());
            assertEquals(oldId, dropped.get(0).id());
            assertEquals(0, service.pollCorpses(now + 1600));
            assertEquals(1, dropped.size());
            service.close();
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "RecreateWorld", 1);
            List<Citizen> reopened = await(store.load());
            assertEquals(1, reopened.size());
            assertEquals(newId, reopened.get(0).id());
            assertEquals("Alice", reopened.get(0).name());
            assertEquals(Gait.RUN, reopened.get(0).gait());
        }
    }

    @Test
    void adminRemoveDeletesWithoutCorpseDrop() throws Exception {
        Path file = directory.resolve("admin-remove.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000404");
        Citizen bob = new Citizen(id, "Bob", false, List.of(), "", 5.0f, 6.0f, 0,
                0.0f, Gait.WALK, true, true, 100, List.of());

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "RemoveWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(bob)));
            CitizenService service = new CitizenService(store, await(store.load()));
            List<Citizen> dropped = new ArrayList<>();
            service.setCorpseSink(dropped::add);

            assertTrue(service.remove("Bob").contains("Bob"));
            assertNull(service.find("Bob"));
            assertTrue(await(store.load()).isEmpty());
            assertEquals(0, service.pollCorpses(System.nanoTime() / 1_000_000L));
            assertTrue(dropped.isEmpty());
            service.close();
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "RemoveWorld", 1);
            assertTrue(await(store.load()).isEmpty());
        }
    }

    private static CitizenIndex indexOf(CitizenService service) throws Exception {
        Field field = CitizenService.class.getDeclaredField("index");
        field.setAccessible(true);
        return (CitizenIndex) field.get(service);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
