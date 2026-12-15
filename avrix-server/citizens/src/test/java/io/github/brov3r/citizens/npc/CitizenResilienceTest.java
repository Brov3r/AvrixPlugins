package io.github.brov3r.citizens.npc;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.citizens.api.RoutineRegistry;
import io.github.brov3r.citizens.movement.Gait;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenResilienceTest {
    private static final long TIMEOUT_SECONDS = 10;
    private static final long HIT_INTERVAL_MILLIS = 300L;

    @TempDir
    Path directory;

    @Test
    void bundledConfigUsesExplicitSurvivalDamageValues() throws Exception {
        URL resource = CitizenResilienceTest.class.getResource("/config.yml");
        assertNotNull(resource);
        ConfigurationNode root = YamlConfigurationLoader.builder().url(resource).build().load();
        assertEquals(10, root.node("survival", "zombieDamage").getInt());
        assertEquals(13, root.node("survival", "playerDamage").getInt());

        Path file = directory.resolve("bundled-resilience.db");
        UUID zombieId = UUID.fromString("00000000-0000-0000-0000-000000000601");
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000602");
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "BundledResilienceWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(citizen(zombieId, "ZombieVictim"),
                    citizen(playerId, "PlayerVictim"))));
            CitizenService service = service(store, root);
            long now = System.nanoTime() / 1_000_000L;

            assertHitsSurviveThenNextKills(service, zombieId, "ZombieVictim",
                    CombatMemory.Source.ZOMBIE, (short) 3, now, 10, 9);
            assertHitsSurviveThenNextKills(service, playerId, "PlayerVictim",
                    CombatMemory.Source.PLAYER, (short) 7, now, 13, 7);

            service.close();
        }
    }

    @Test
    void customDamageValuesApplyIndependentlyPerSource() throws Exception {
        ConfigurationNode root = yaml("""
                survival:
                  zombieDamage: 30
                  playerDamage: 40
                """);
        Path file = directory.resolve("custom-resilience.db");
        UUID zombieId = UUID.fromString("00000000-0000-0000-0000-000000000603");
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000604");
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, "CustomResilienceWorld", 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(citizen(zombieId, "ZombieVictim"),
                    citizen(playerId, "PlayerVictim"))));
            CitizenService service = service(store, root);
            long now = System.nanoTime() / 1_000_000L;

            assertHitsSurviveThenNextKills(service, zombieId, "ZombieVictim",
                    CombatMemory.Source.ZOMBIE, (short) 3, now, 30, 3);
            assertHitsSurviveThenNextKills(service, playerId, "PlayerVictim",
                    CombatMemory.Source.PLAYER, (short) 7, now, 40, 2);

            service.close();
        }
    }

    @Test
    void malformedAndOutOfBoundsDamageValuesFallBackToDefaults() throws Exception {
        assertDefaultDamage("malformed-resilience.db", "MalformedResilienceWorld", yaml("""
                survival:
                  zombieDamage: "strong"
                  playerDamage: "fast"
                """));
        assertDefaultDamage("out-of-bounds-resilience.db", "OutOfBoundsResilienceWorld", yaml("""
                survival:
                  zombieDamage: 101
                  playerDamage: 0
                """));
    }

    private void assertDefaultDamage(String fileName, String world, ConfigurationNode root)
            throws Exception {
        Path file = directory.resolve(fileName);
        UUID zombieId = UUID.fromString("00000000-0000-0000-0000-000000000605");
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000606");
        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            CitizenStore store = new CitizenStore(database, world, 1);
            assertTrue(await(store.load()).isEmpty());
            await(store.save(List.of(citizen(zombieId, "ZombieVictim"),
                    citizen(playerId, "PlayerVictim"))));
            CitizenService service = service(store, root);
            long now = System.nanoTime() / 1_000_000L;

            assertHitsSurviveThenNextKills(service, zombieId, "ZombieVictim",
                    CombatMemory.Source.ZOMBIE, (short) 3, now, 20, 4);
            assertHitsSurviveThenNextKills(service, playerId, "PlayerVictim",
                    CombatMemory.Source.PLAYER, (short) 7, now, 25, 3);

            service.close();
        }
    }

    private static void assertHitsSurviveThenNextKills(CitizenService service, UUID id, String name,
            CombatMemory.Source source, short attackerId, long now, int damage, int survivingHits) {
        for (int hit = 1; hit <= survivingHits; hit++) {
            service.damage(id, source, attackerId, 1.0f, 2.0f, 0,
                    now + (hit - 1) * HIT_INTERVAL_MILLIS, false);
            Citizen alive = service.find(name);
            assertNotNull(alive, name + " should survive hit " + hit);
            assertEquals(Citizen.MAX_HEALTH - hit * damage, alive.health(),
                    name + " health after hit " + hit);
        }
        service.damage(id, source, attackerId, 1.0f, 2.0f, 0,
                now + survivingHits * HIT_INTERVAL_MILLIS, false);
        assertNull(service.find(name), name + " should die on hit " + (survivingHits + 1));
    }

    private static CitizenService service(CitizenStore store, ConfigurationNode root)
            throws Exception {
        CitizenService service = new CitizenService(store, await(store.load()), root,
                new RoutineRegistry(), id -> false);
        List<Citizen> ignored = new ArrayList<>();
        service.setCorpseSink(ignored::add);
        return service;
    }

    private static Citizen citizen(UUID id, String name) {
        return new Citizen(id, name, true, List.of("Base.Shirt"), "Primary",
                1.0f, 2.0f, 0, 0.0f, Gait.WALK, true, true, Citizen.MAX_HEALTH, List.of());
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
