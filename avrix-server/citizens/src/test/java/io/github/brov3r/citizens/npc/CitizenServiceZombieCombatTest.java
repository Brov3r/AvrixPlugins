package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenServiceZombieCombatTest {
    private static final long TIMEOUT_SECONDS = 10;

    @TempDir
    Path directory;

    @Test
    void zombieVisibilityIsIndependentFromMortalAndPreservesPlayerReaction() throws Exception {
        Path file = directory.resolve("zombie-combat.db");
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000501");
        Citizen alice = new Citizen(id, "Alice", true, List.of("Base.Shirt"), "Primary",
                1.0f, 2.0f, 0, 0.0f, Gait.WALK, false, false, 100, List.of());

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "ZombieCombatWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(alice)));
            CitizenService service = new CitizenService(store, await(store.load()));
            List<Citizen> dropped = new ArrayList<>();
            service.setCorpseSink(dropped::add);
            long now = System.nanoTime() / 1_000_000L;

            assertTrue(service.zombies("Alice", true).contains("Alice"));
            String immortalVisible = service.info("Alice");
            assertTrue(immortalVisible.contains("zombies=true"));
            assertTrue(immortalVisible.contains("mortal=false"));
            service.damage(id, CombatMemory.Source.ZOMBIE, (short) 3, 1.0f, 2.0f, 0,
                    now, false);
            assertEquals(100, service.find("Alice").health());
            assertTrue(service.info("Alice").contains("source=none"));

            assertTrue(service.mortal("Alice", true).contains("Alice"));
            assertTrue(service.info("Alice").contains("mortal=true"));
            assertTrue(service.zombies("Alice", false).contains("Alice"));
            service.damage(id, CombatMemory.Source.ZOMBIE, (short) 3, 1.0f, 2.0f, 0,
                    now + 300, false);
            assertEquals(100, service.find("Alice").health());

            assertTrue(service.zombies("Alice", true).contains("Alice"));
            service.damage(id, CombatMemory.Source.ZOMBIE, (short) 3, 1.0f, 2.0f, 0,
                    now + 600, false);
            assertEquals(80, service.find("Alice").health());
            String zombieInfo = service.info("Alice");
            assertTrue(zombieInfo.contains("source=ZOMBIE"));
            assertTrue(zombieInfo.contains("targetId=3"));
            assertTrue(zombieInfo.contains("mortal=true"));

            assertTrue(service.zombies("Alice", false).contains("Alice"));
            String cleared = service.info("Alice");
            assertTrue(cleared.contains("source=none"));
            assertTrue(cleared.contains("reaction="));
            assertEquals(80, service.find("Alice").health());

            assertTrue(service.zombies("Alice", true).contains("Alice"));
            service.damage(id, CombatMemory.Source.PLAYER, (short) 7, 1.0f, 2.0f, 0,
                    now + 900, false);
            assertEquals(55, service.find("Alice").health());
            String playerInfo = service.info("Alice");
            assertTrue(playerInfo.contains("source=PLAYER"));
            assertTrue(playerInfo.contains("targetId=7"));

            assertTrue(service.zombies("Alice", false).contains("Alice"));
            String preserved = service.info("Alice");
            assertTrue(preserved.contains("source=PLAYER"));
            assertTrue(preserved.contains("targetId=7"));
            assertTrue(preserved.contains("zombies=false"));
            assertTrue(preserved.contains("mortal=true"));
            assertEquals(55, service.find("Alice").health());

            assertTrue(service.mortal("Alice", false).contains("Alice"));
            String immortalHidden = service.info("Alice");
            assertTrue(immortalHidden.contains("zombies=false"));
            assertTrue(immortalHidden.contains("mortal=false"));
            service.damage(id, CombatMemory.Source.PLAYER, (short) 8, 1.0f, 2.0f, 0,
                    now + 1200, false);
            assertEquals(55, service.find("Alice").health());
            assertTrue(dropped.isEmpty());
            service.close();
        }
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
