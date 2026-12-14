package io.github.brov3r.citizens.npc;

import com.avrix.api.database.DatabaseError;
import com.avrix.api.database.DatabaseException;
import com.avrix.api.database.SqliteDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenStoreTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void persistsCitizensAcrossCloseAndReopen() throws Exception {
        Path file = directory.resolve("citizens.db");
        UUID firstId = UUID.fromString("00000000-0000-0000-0000-000000000010");
        UUID secondId = UUID.fromString("00000000-0000-0000-0000-000000000020");
        Citizen first = new Citizen(firstId, "Alice", true, List.of("Base.Shirt", "Base.Trousers"),
                "Primary", 123.456f, -987.654f, 0, 1.5707964f);
        Citizen second = new Citizen(secondId, "Bob", false, List.of(), "", -0.5f, 0.25f, -3, 0.25f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "WorldName", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(first, second)));
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "WorldName", 1);
            assertEquals(List.of(first, second), await(store.load()));
        }
    }

    @Test
    void isolatesWorldsAndResetIds() throws Exception {
        Path file = directory.resolve("isolated.db");
        UUID sharedId = UUID.fromString("00000000-0000-0000-0000-000000000030");
        Citizen alphaResetOne = new Citizen(sharedId, "Alpha_One", true, List.of("Shirt"),
                "Primary", 1.0f, 2.0f, 0, 0.5f);
        Citizen betaResetOne = new Citizen(sharedId, "Beta_One", false, List.of("Jacket"),
                "", 3.0f, 4.0f, 1, 1.0f);
        Citizen alphaResetTwo = new Citizen(sharedId, "Alpha_Two", true, List.of("Dress"),
                "Secondary", 5.0f, 6.0f, 2, 1.5f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore alphaOne = new CitizenStore(database, "Alpha", 1);
            CitizenStore betaOne = new CitizenStore(database, "Beta", 1);
            CitizenStore alphaTwo = new CitizenStore(database, "Alpha", 2);
            assertTrue(await(alphaOne.load()).isEmpty());
            assertTrue(await(betaOne.load()).isEmpty());
            assertTrue(await(alphaTwo.load()).isEmpty());

            await(alphaOne.save(List.of(alphaResetOne)));
            await(betaOne.save(List.of(betaResetOne)));
            await(alphaTwo.save(List.of(alphaResetTwo)));

            assertEquals(List.of(alphaResetOne), await(alphaOne.load()));
            assertEquals(List.of(betaResetOne), await(betaOne.load()));
            assertEquals(List.of(alphaResetTwo), await(alphaTwo.load()));
            assertEquals(List.of(alphaResetOne), await(new CitizenStore(database, "Alpha", 1).load()));

            await(alphaOne.delete(sharedId));

            assertTrue(await(alphaOne.load()).isEmpty());
            assertEquals(List.of(betaResetOne), await(betaOne.load()));
            assertEquals(List.of(alphaResetTwo), await(alphaTwo.load()));
        }
    }

    @Test
    void appliesUpsertAndDeleteInSubmissionOrder() throws Exception {
        Path file = directory.resolve("ordering.db");
        UUID firstId = UUID.fromString("00000000-0000-0000-0000-000000000040");
        UUID secondId = UUID.fromString("00000000-0000-0000-0000-000000000050");
        Citizen firstVersion = new Citizen(firstId, "First", true, List.of("Shirt"),
                "Primary", 1.5f, 2.5f, 3, 0.25f);
        Citizen firstUpdated = new Citizen(firstId, "First_Updated", false, List.of("Jacket", "Hat"),
                "", 4.5f, 5.5f, 6, 1.25f);
        Citizen second = new Citizen(secondId, "Second", false, List.of(), "",
                -1.5f, -2.5f, -3, -0.5f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "Ordering", 7);
            assertTrue(await(store.load()).isEmpty());

            CompletableFuture<Void> initial = store.save(List.of(firstVersion));
            CompletableFuture<Void> update = store.save(List.of(firstUpdated, second));
            CompletableFuture<Void> deleteSecond = store.delete(secondId);
            CompletableFuture<Void> reinsertSecond = store.save(List.of(second));
            await(initial);
            await(update);
            await(deleteSecond);
            await(reinsertSecond);

            assertEquals(List.of(firstUpdated, second), await(store.load()));

            CompletableFuture<Void> deleteFirst = store.delete(firstId);
            CompletableFuture<Void> insertFirst = store.save(List.of(firstVersion));
            await(deleteFirst);
            await(insertFirst);
            assertEquals(List.of(second, firstVersion), await(store.load()));

            CompletableFuture<Void> updateFirst = store.save(List.of(firstUpdated));
            CompletableFuture<Void> removeFirst = store.delete(firstId);
            await(updateFirst);
            await(removeFirst);
            assertEquals(List.of(second), await(store.load()));
        }
    }

    @Test
    void rejectsClothingWithLineBreaks() throws Exception {
        Path file = directory.resolve("validation.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000060");

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "Validation", 1);
            assertTrue(await(store.load()).isEmpty());

            for (String invalidItem : List.of("Line\nBreak", "Carriage\rReturn")) {
                Citizen citizen = new Citizen(id, "Invalid", true, List.of(invalidItem),
                        "", 0.0f, 0.0f, 0, 0.0f);
                CompletableFuture<Void> save = store.save(List.of(citizen));
                ExecutionException failure = assertThrows(ExecutionException.class,
                        () -> save.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
                assertInstanceOf(IllegalArgumentException.class, failure.getCause());
            }

            assertTrue(await(store.load()).isEmpty());
        }
    }

    @Test
    void persistsMoreThanBatchLimitWithScopedDelete() throws Exception {
        Path file = directory.resolve("chunked.db");
        UUID removedId = UUID.fromString("00000000-0000-0000-0000-000000000080");
        Citizen removed = new Citizen(removedId, "Removed", false, List.of("Shirt"),
                "", 0.0f, 0.0f, 0, 0.5f);
        Citizen preserved = new Citizen(removedId, "Preserved", false, List.of("Shirt"),
                "", 0.0f, 0.0f, 0, 0.5f);
        List<Citizen> citizens = new ArrayList<>(4097);
        for (int index = 1; index <= 4097; index++) {
            citizens.add(new Citizen(new UUID(0L, index), "C" + index, index % 2 == 0,
                    List.of(), "", index, index, index % 5, 0.5f));
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "ChunkScope", 1);
            CitizenStore other = new CitizenStore(database, "OtherScope", 1);
            await(store.save(List.of(removed)));
            await(other.save(List.of(preserved)));

            await(store.apply(citizens, List.of(removedId)));

            assertEquals(citizens, await(store.load()));
            assertEquals(List.of(preserved), await(other.load()));
        }
    }

    @Test
    void rollsBackDeleteAndUpsertsWhenLaterUpsertFails() throws Exception {
        Path file = directory.resolve("rollback.db");
        UUID keptId = UUID.fromString("00000000-0000-0000-0000-000000000090");
        UUID removedId = UUID.fromString("00000000-0000-0000-0000-000000000091");
        UUID addedId = UUID.fromString("00000000-0000-0000-0000-000000000092");
        UUID forbiddenId = UUID.fromString("00000000-0000-0000-0000-000000000093");
        Citizen kept = new Citizen(keptId, "Kept", true, List.of("Shirt"),
                "", 1.0f, 2.0f, 0, 0.5f);
        Citizen removed = new Citizen(removedId, "Removed", false, List.of(),
                "", 0.0f, 0.0f, 0, 0.0f);
        Citizen added = new Citizen(addedId, "Added", true, List.of("Hat"),
                "", 3.0f, 4.0f, 1, 0.5f);
        Citizen forbidden = new Citizen(forbiddenId, "Forbidden", false, List.of(),
                "", 5.0f, 6.0f, 2, 0.5f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "RollbackScope", 1);
            await(store.save(List.of(kept, removed)));
            database.execute("CREATE TRIGGER reject_forbidden BEFORE INSERT ON citizens_v1 "
                    + "WHEN NEW.name = 'Forbidden' BEGIN SELECT RAISE(ABORT, 'forbidden citizen'); END");

            CompletableFuture<Void> pending = store.apply(List.of(added, forbidden), List.of(removedId));
            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> pending.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertInstanceOf(DatabaseException.class, failure.getCause());

            assertEquals(List.of(kept, removed), await(store.load()));
        }
    }

    @Test
    void propagatesFailuresThroughFuturesWhenDatabaseIsClosed() throws Exception {
        Path file = directory.resolve("closed.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000070");
        Citizen citizen = new Citizen(id, "Closed", false, List.of("Shirt"),
                "Primary", 1.0f, 2.0f, 3, 0.5f);
        SqliteDatabase database = SqliteDatabase.open(file);
        CitizenStore store = new CitizenStore(database, "ClosedWorld", 1);
        assertTrue(await(store.load()).isEmpty());
        database.close();

        assertClosedFailure(store.save(List.of(citizen)));
        assertClosedFailure(store.delete(id));
        assertClosedFailure(store.load());
    }

    private static void assertClosedFailure(CompletableFuture<?> future) {
        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        DatabaseException exception = assertInstanceOf(DatabaseException.class, failure.getCause());
        assertEquals(DatabaseError.CLOSED, exception.error());
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
