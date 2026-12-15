package io.github.brov3r.citizens.api;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.movement.Gait;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenControlApiTest {

    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void unavailableServiceAndInvalidArgumentsReturnSafeResults() throws Exception {
        CitizensApi unavailable = new CitizensApiImpl(() -> null, new DialogueRegistry());
        UUID unknown = UUID.randomUUID();
        ActivityTarget target = new ActivityTarget(10, 20, 0, 1, 2, 3);

        assertFalse(unavailable.stop(unknown));
        assertFalse(unavailable.face(unknown, 1f));
        assertFalse(unavailable.setGait(unknown, Gait.SNEAK));
        assertFalse(unavailable.setMortal(unknown, true));
        assertFalse(unavailable.setZombieVisible(unknown, true));
        assertFalse(unavailable.setAppearance(unknown, 42, List.of(), ""));
        assertFalse(unavailable.follow(unknown, null));
        assertFalse(unavailable.stopFollowing(unknown));
        assertFalse(unavailable.following(unknown));
        assertFalse(unavailable.approach(unknown, 3, 4));
        assertFalse(unavailable.remember(unknown, "Plugin", "example:key", "value", 0L));
        assertTrue(unavailable.recall(unknown, "Plugin", "example:key").isEmpty());
        assertFalse(unavailable.forget(unknown, "Plugin", "example:key"));
        assertEquals(ActivityResult.REFUSED,
                unavailable.perform(unknown, CitizenActivity.WAVE));
        assertEquals(ActivityResult.REFUSED,
                unavailable.perform(unknown, CitizenActivity.WAVE, target, true, 0L));
        assertFalse(unavailable.stopActivity(unknown));
        assertFalse(unavailable.performing(unknown));
        assertTrue(unavailable.inventory(unknown).isEmpty());

        Path file = directory.resolve("invalid-api.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000701");
        Citizen alice = new Citizen(id, "Alice", false, List.of(), "", 1f, 2f, 0, 0f);
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "InvalidApiWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));
            try {
                CitizensApi api = new CitizensApiImpl(() -> service, new DialogueRegistry());

                assertFalse(api.stop(null));
                assertFalse(api.face(null, 0f));
                assertFalse(api.face(id, Float.NaN));
                assertFalse(api.setGait(null, Gait.RUN));
                assertFalse(api.setGait(id, null));
                assertFalse(api.setMortal(null, true));
                assertFalse(api.setZombieVisible(null, true));
                assertFalse(api.setAppearance(null, 0, List.of(), ""));
                assertFalse(api.setAppearance(id, 0, null, ""));
                assertFalse(api.setAppearance(id, 0, List.of(), null));
                assertFalse(api.setAppearance(id, -1, List.of(), ""));
                assertFalse(api.follow(null, null));
                assertFalse(api.follow(id, null));
                assertFalse(api.stopFollowing(null));
                assertFalse(api.following(null));
                assertFalse(api.approach(null, 1, 2));
                assertFalse(api.remember(null, "Plugin", "example:key", "value", 0L));
                assertFalse(api.remember(id, null, "example:key", "value", 0L));
                assertFalse(api.remember(id, "Plugin", null, "value", 0L));
                assertFalse(api.remember(id, "Plugin", "example:key", null, 0L));
                assertTrue(api.recall(null, "Plugin", "example:key").isEmpty());
                assertTrue(api.recall(id, null, "example:key").isEmpty());
                assertTrue(api.recall(id, "Plugin", null).isEmpty());
                assertFalse(api.forget(null, "Plugin", "example:key"));
                assertFalse(api.forget(id, null, "example:key"));
                assertFalse(api.forget(id, "Plugin", null));
                assertEquals(ActivityResult.REFUSED, api.perform(id, null));
                assertEquals(ActivityResult.REFUSED, api.perform(null, CitizenActivity.WAVE));
                assertEquals(ActivityResult.REFUSED,
                        api.perform(id, null, null, false, 0L));
                assertFalse(api.stopActivity(null));
                assertFalse(api.performing(null));
                assertTrue(api.inventory(null).isEmpty());

                assertFalse(api.stop(unknown));
                assertFalse(api.face(unknown, 1f));
                assertFalse(api.setGait(unknown, Gait.RUN));
                assertFalse(api.setMortal(unknown, true));
                assertFalse(api.setZombieVisible(unknown, true));
                assertFalse(api.setAppearance(unknown, 1, List.of(), ""));
                assertFalse(api.stopFollowing(unknown));
                assertFalse(api.following(unknown));
                assertFalse(api.approach(unknown, 1, 2));
                assertFalse(api.remember(unknown, "Plugin", "example:key", "value", 0L));
                assertTrue(api.recall(unknown, "Plugin", "example:key").isEmpty());
                assertFalse(api.forget(unknown, "Plugin", "example:key"));
                assertEquals(ActivityResult.REFUSED,
                        api.perform(unknown, CitizenActivity.WAVE));
                assertFalse(api.stopActivity(unknown));
                assertFalse(api.performing(unknown));
                assertTrue(api.inventory(unknown).isEmpty());
            } finally {
                service.close();
            }
        }
    }

    @Test
    void dormantCitizenControlChangesMemoryActivitiesAndPersistence() throws Exception {
        Path file = directory.resolve("control-api.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000702");
        Citizen alice = new Citizen(id, "Alice", true, List.of("Base.Shirt"), "Primary",
                10.5f, 20.25f, 0, 0.25f);

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "ControlApiWorld", 1);
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));
            try {
                CitizensApi api = new CitizensApiImpl(() -> service, new DialogueRegistry());

                assertTrue(api.stop(id));
                assertTrue(api.face(id, 1.25f));
                assertTrue(api.setGait(id, Gait.SNEAK));
                assertTrue(api.setMortal(id, true));
                assertTrue(api.setZombieVisible(id, true));
                assertTrue(api.setAppearance(id, 4242, List.of(), ""));
                Citizen updated = api.find(id).orElseThrow();
                assertEquals(1.25f, updated.angle(), 0.0f);
                assertEquals(Gait.SNEAK, updated.gait());
                assertTrue(updated.mortal());
                assertTrue(updated.zombieVisible());
                assertEquals(4242, updated.appearanceSeed());
                assertTrue(updated.clothing().isEmpty());
                assertEquals("", updated.hand());

                assertTrue(api.remember(id, "PluginOne", "example:greeted", "hello", 0L));
                assertEquals(Optional.of("hello"),
                        api.recall(id, "PluginOne", "example:greeted"));
                assertTrue(api.recall(id, "plugInOne", "example:greeted").isEmpty());
                assertTrue(api.recall(id, "PluginOne", "example:other").isEmpty());
                assertTrue(api.remember(id, "PluginOne", "example:greeted", "updated", 3600L));
                assertEquals(Optional.of("updated"),
                        api.recall(id, "PluginOne", "example:greeted"));
                String maxValue = "v".repeat(512);
                assertTrue(api.remember(id, "PluginOne", "example:max", maxValue, 31536000L));
                assertEquals(Optional.of(maxValue),
                        api.recall(id, "PluginOne", "example:max"));
                assertFalse(api.remember(id, "PluginOne", "example:bad", "v", -1L));
                assertFalse(api.remember(id, "PluginOne", "example:bad", "v", 31536001L));
                assertFalse(api.remember(id, "PluginOne", "met", "value", 0L));
                assertFalse(api.remember(id, "PluginOne", "example:" + "k".repeat(90),
                        "value", 0L));
                assertFalse(api.remember(id, "PluginOne", "example:value",
                        "v".repeat(513), 0L));
                assertFalse(api.remember(id, " ", "example:key", "value", 0L));
                assertFalse(api.remember(id, "p".repeat(129), "example:key", "value", 0L));
                assertTrue(api.forget(id, "PluginOne", "example:greeted"));
                assertTrue(api.recall(id, "PluginOne", "example:greeted").isEmpty());
                assertFalse(api.forget(id, "PluginOne", "example:greeted"));
                assertTrue(api.forget(id, "PluginOne", "example:max"));

                assertEquals(ActivityResult.REFUSED,
                        api.perform(id, CitizenActivity.WAVE));
                ActivityTarget target = new ActivityTarget(10, 20, 0, 1, 2, 3);
                assertEquals(ActivityResult.REFUSED,
                        api.perform(id, CitizenActivity.OPEN_DOOR, target, true, 0L));
                assertFalse(api.performing(id));
                assertTrue(api.inventory(id).isEmpty());
            } finally {
                service.close();
            }
            List<Citizen> saved = await(store.load());
            assertEquals(1, saved.size());
            Citizen persisted = saved.get(0);
            assertNotNull(persisted);
            assertEquals(1.25f, persisted.angle(), 0.0f);
            assertEquals(Gait.SNEAK, persisted.gait());
            assertTrue(persisted.mortal());
            assertTrue(persisted.zombieVisible());
            assertEquals(4242, persisted.appearanceSeed());
            assertTrue(persisted.clothing().isEmpty());
            assertEquals("", persisted.hand());
        }

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "ControlApiWorld", 1);
            List<Citizen> reopened = await(store.load());
            assertEquals(1, reopened.size());
            Citizen persisted = reopened.get(0);
            assertNotNull(persisted);
            assertEquals(1.25f, persisted.angle(), 0.0f);
            assertEquals(Gait.SNEAK, persisted.gait());
            assertTrue(persisted.mortal());
            assertTrue(persisted.zombieVisible());
            assertEquals(4242, persisted.appearanceSeed());
            assertTrue(persisted.clothing().isEmpty());
            assertEquals("", persisted.hand());
        }
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
