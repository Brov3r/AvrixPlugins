package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenServiceTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void dormantFacingPersistsAcrossCloseAndReopen() throws Exception {
        Path file = directory.resolve("facing.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000101");
        Citizen alice = new Citizen(id, "Alice", true, List.of("Base.Shirt", "Base.Trousers"),
                "Primary", 12.5f, -4.25f, 2, 0.0f);
        Citizen expected = alice.at(alice.x(), alice.y(), alice.z(), 1.25f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "FacingWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));

            String response = service.face("alice", 1.25f);
            assertTrue(response.contains("Alice"));
            Citizen updated = service.find("Alice");
            assertNotNull(updated);
            assertEquals(1.25f, updated.angle(), 0.0f);

            service.close();
            service.close();
            assertNull(service.find("Alice"));
            assertTrue(service.face("Alice", 0.5f).contains("closed"));
            assertEquals(List.of(expected), await(store.load()));
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "FacingWorld", 1);
            assertEquals(List.of(expected), await(store.load()));
        }
    }

    @Test
    void removalPersistsAcrossReopenWithoutResurrectingDirtyPose() throws Exception {
        Path file = directory.resolve("removal.db");
        Citizen keep = new Citizen(
                UUID.fromString("00000000-0000-0000-0000-000000000102"), "Keep", false,
                List.of(), "", 1.0f, 2.0f, 0, 0.0f);
        Citizen gone = new Citizen(
                UUID.fromString("00000000-0000-0000-0000-000000000103"), "Gone", true,
                List.of("Base.Shirt"), "Axe", 3.0f, 4.0f, 0, 0.0f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "RemovalWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(keep, gone)));
            CitizenService service = new CitizenService(store, await(store.load()));

            assertTrue(service.face("Gone", 0.75f).contains("Gone"));
            assertTrue(service.remove("Gone").contains("Gone"));
            assertNull(service.find("Gone"));
            assertNotNull(service.find("Keep"));

            service.close();
            assertEquals(List.of(keep), await(store.load()));
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "RemovalWorld", 1);
            assertEquals(List.of(keep), await(store.load()));
        }
    }

    @Test
    void listPaginatesSortedCitizensAndFindsByName() throws Exception {
        Path file = directory.resolve("list.db");
        List<Citizen> citizens = new ArrayList<>();
        for (int index = 1; index <= 10; index++) {
            String name = String.format(Locale.ROOT, "Citizen%02d", index);
            citizens.add(new Citizen(new UUID(0x100L, index), name, index % 2 == 0,
                    List.of("Base.Shirt"), "", index, -index * 0.5f, 0, 0.0f));
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "ListWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(citizens));
            CitizenService service = new CitizenService(store, await(store.load()));

            String firstPage = service.list(1);
            assertTrue(firstPage.startsWith("Citizens: 10 (page 1/2)"));
            assertTrue(firstPage.contains("Citizen01"));
            assertTrue(firstPage.contains("Citizen08"));
            assertFalse(firstPage.contains("Citizen09"));

            String secondPage = service.list(2);
            assertTrue(secondPage.startsWith("Citizens: 10 (page 2/2)"));
            assertTrue(secondPage.contains("Citizen09"));
            assertTrue(secondPage.contains("Citizen10"));
            assertFalse(secondPage.contains("Citizen01"));

            String outOfRange = service.list(3);
            assertTrue(outOfRange.contains("out of range"));
            assertTrue(outOfRange.contains("Citizens: 10"));

            Citizen found = service.find("cItIzEn05");
            assertNotNull(found);
            assertEquals("Citizen05", found.name());
            assertEquals(5.0f, found.x(), 0.0f);
            assertNull(service.find("Missing"));

            String info = service.info("Citizen05");
            assertTrue(info.contains("Citizen05"));
            assertTrue(info.contains("location=(5.00, -2.50, 0)"));
            assertTrue(info.contains("status=dormant"));
            service.close();
        }
    }

    @Test
    void closeWhileWritePendingIncludesRemovalWithoutResurrecting() throws Exception {
        Path file = directory.resolve("pending-close.db");
        Citizen keep = new Citizen(
                UUID.fromString("00000000-0000-0000-0000-000000000104"), "Keep", false,
                List.of(), "", 1.0f, 2.0f, 0, 0.0f);
        Citizen gone = new Citizen(
                UUID.fromString("00000000-0000-0000-0000-000000000105"), "Gone", true,
                List.of("Base.Shirt"), "Axe", 3.0f, 4.0f, 0, 0.0f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "PendingWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(keep, gone)));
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
                assertTrue(service.face("Keep", 0.75f).contains("Keep"));
                assertTrue(service.remove("Gone").contains("Gone"));
                assertTrue(service.remove("Keep").contains("Keep"));
                assertTimeoutPreemptively(Duration.ofSeconds(5), () -> service.close());
            } finally {
                release.countDown();
            }
            await(blocker);
            assertTrue(service.list(1).contains("closed"));
            assertEquals(List.of(), await(store.load()));
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "PendingWorld", 1);
            assertEquals(List.of(), await(store.load()));
        }
    }

    @Test
    void listReportsExplicitZeroWhenEmpty() throws Exception {
        Path file = directory.resolve("empty.db");
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "EmptyWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            CitizenService service = new CitizenService(store, List.of());

            assertEquals("Citizens: 0", service.list(1));
            assertNull(service.find("Nobody"));
            service.close();
        }
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
