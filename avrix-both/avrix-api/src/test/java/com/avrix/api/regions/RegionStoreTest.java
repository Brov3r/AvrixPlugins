package com.avrix.api.regions;

import com.avrix.api.database.SqliteDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class RegionStoreTest {

    private static final long TIMEOUT_SECONDS = 30L;

    @TempDir
    Path directory;

    @Test
    void roundTripsEveryShapeAndDataValue() throws Exception {
        UUID uuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("boolean", true);
        data.put("double", Math.PI);
        data.put("empty", "");
        data.put("float", -0.0f);
        data.put("integer", Integer.MIN_VALUE);
        data.put("long", Long.MAX_VALUE);
        data.put("string", "tag: s:value\nwith colon");
        data.put("unicode", "Привет, 世界 🌍");
        data.put("uuid", uuid);

        Region cuboid = new Region("world-a", "cuboid",
                new Cuboid(-1.5f, 2.25f, 3f, 4.5f, 6.75f, 7f), 10, data);
        Region cylinder = new Region("world-a", "cylinder",
                new Cylinder(1f, -2f, 3.5f, 4f, 5f), -4,
                Map.of("material", "stone"));
        Region polygon = new Region("world-a", "polygon",
                new Polygon(List.of(
                        new Point(0f, 0f),
                        new Point(10f, 0f),
                        new Point(10f, 10f)), -1f, 8f), 0);

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("shapes.db"))) {
            RegionStore store = new RegionStore(database);
            await(store.save(cuboid));
            await(store.save(cylinder));
            await(store.save(polygon));

            List<Region> loaded = await(store.load("world-a"));

            assertThat(loaded).containsExactly(cuboid, cylinder, polygon);
            assertThat(loaded.getFirst().data()).containsExactlyInAnyOrderEntriesOf(data);
        }
    }

    @Test
    void usesEmptyDataForFourArgumentRegion() throws Exception {
        Region region = new Region("world-empty", "plain",
                new Cuboid(0f, 0f, 0f, 1f, 2f, 3f), 7);

        assertThat(region.data()).isEmpty();

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("empty-data.db"))) {
            RegionStore store = new RegionStore(database);
            await(store.save(region));

            List<Region> loaded = await(store.load("world-empty"));

            assertThat(loaded).containsExactly(region);
            assertThat(loaded.getFirst().data()).isEmpty();
        }
    }

    @Test
    void replacesRegionWithTheSameWorldAndIdentifier() throws Exception {
        Region original = new Region("world-update", "region",
                new Cuboid(0f, 0f, 0f, 1f, 1f, 1f), 1, Map.of("step", 1));
        Region updated = new Region("world-update", "region",
                new Cylinder(4f, 5f, 6f, 7f, 8f), 9,
                Map.of("step", 2, "note", "updated"));

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("update.db"))) {
            RegionStore store = new RegionStore(database);
            await(store.save(original));
            await(store.save(updated));

            List<Region> loaded = await(store.load("world-update"));

            assertThat(loaded).containsExactly(updated);
        }
    }

    @Test
    void roundTripsBoundaryDataKeyAndLongUtf8ValueAcrossReopen() throws Exception {
        String longKey = "k".repeat(256);
        String longValue = "begin-" + "Ж".repeat(120_000) + "-世界-🌍-" + "z".repeat(8_000) + "-end";
        assertThat(longValue.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(65_535);
        Region region = new Region("world-long", "long",
                new Polygon(List.of(
                        new Point(-1f, -2f),
                        new Point(3f, 4f),
                        new Point(5f, 6f)), -7f, 8f), 5,
                Map.of(longKey, longValue));
        Path file = directory.resolve("long.db");

        try (SqliteDatabase database = SqliteDatabase.open(file)) {
            RegionStore store = new RegionStore(database);
            await(store.save(region));
            assertThat(await(store.load("world-long"))).containsExactly(region);
        }

        try (SqliteDatabase reopened = SqliteDatabase.open(file)) {
            RegionStore store = new RegionStore(reopened);
            List<Region> loaded = await(store.load("world-long"));

            assertThat(loaded).containsExactly(region);
            assertThat(loaded.getFirst().data()).containsEntry(longKey, longValue);
        }
    }

    @Test
    void separatesWorldsAndRemovesOnlyTheRequestedRegion() throws Exception {
        Region alphaShared = new Region("alpha", "shared",
                new Cuboid(0f, 0f, 0f, 1f, 1f, 1f), 1, Map.of("world", "alpha"));
        Region betaShared = new Region("beta", "shared",
                new Cuboid(0f, 0f, 0f, 1f, 1f, 1f), 2, Map.of("world", "beta"));
        Region alphaOnly = new Region("alpha", "only",
                new Cylinder(1f, 2f, 3f, 4f, 5f), 3);

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("worlds.db"))) {
            RegionStore store = new RegionStore(database);
            await(store.save(alphaShared));
            await(store.save(betaShared));
            await(store.save(alphaOnly));

            assertThat(await(store.load("alpha"))).containsExactly(alphaOnly, alphaShared);
            assertThat(await(store.load("beta"))).containsExactly(betaShared);
            assertThat(await(store.load("gamma"))).isEmpty();

            assertThat(await(store.remove("gamma", "shared"))).isFalse();
            assertThat(await(store.remove("beta", "missing"))).isFalse();
            assertThat(await(store.remove("alpha", "shared"))).isTrue();

            assertThat(await(store.load("alpha"))).containsExactly(alphaOnly);
            assertThat(await(store.load("beta"))).containsExactly(betaShared);

            assertThat(await(store.remove("beta", "shared"))).isTrue();
            assertThat(await(store.remove("beta", "shared"))).isFalse();
            assertThat(await(store.load("beta"))).isEmpty();
        }
    }

    @Test
    void rejectsPayloadWhoseWorldOrIdentifierDoesNotMatchRow() throws Exception {
        Region wrongWorld = new Region("payload-world", "same-id",
                new Cuboid(0f, 0f, 0f, 1f, 1f, 1f), 1);
        Region wrongId = new Region("world-b", "payload-id",
                new Cuboid(0f, 0f, 0f, 1f, 1f, 1f), 2);

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("identity.db"))) {
            RegionStore store = new RegionStore(database);
            insertRegion(database, "world-a", "same-id", RegionCodec.encode(wrongWorld));
            insertRegion(database, "world-b", "row-id", RegionCodec.encode(wrongId));

            assertLoadRejected(store, "world-a", "does not match");
            assertLoadRejected(store, "world-b", "does not match");
        }
    }

    @Test
    void rejectsTruncatedPayload() throws Exception {
        Region region = new Region("world-truncated", "row",
                new Cuboid(0f, 0f, 0f, 1f, 1f, 1f), 1, Map.of("value", "payload"));
        byte[] payload = RegionCodec.encode(region);
        byte[] truncated = Arrays.copyOf(payload, payload.length - 1);

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("truncated.db"))) {
            RegionStore store = new RegionStore(database);
            insertRegion(database, "world-truncated", "row", truncated);

            assertLoadRejected(store, "world-truncated", "truncated");
        }
    }

    @Test
    void rejectsUnsupportedPayloadVersion() throws Exception {
        Region region = new Region("world-version", "row",
                new Cuboid(0f, 0f, 0f, 1f, 1f, 1f), 1);
        byte[] payload = RegionCodec.encode(region);
        payload[0] = 0;
        payload[1] = 0;
        payload[2] = 0;
        payload[3] = 99;

        try (SqliteDatabase database = SqliteDatabase.open(directory.resolve("version.db"))) {
            RegionStore store = new RegionStore(database);
            insertRegion(database, "world-version", "row", payload);

            assertLoadRejected(store, "world-version", "Unsupported region payload version");
        }
    }

    private static void insertRegion(SqliteDatabase database, String world, String id, byte[] payload) {
        database.execute("INSERT INTO persistent_regions (world, id, payload) VALUES (?, ?, ?)",
                world, id, payload);
    }

    private static void assertLoadRejected(RegionStore store, String world, String message) {
        Throwable failure = catchThrowable(() -> await(store.load(world)));
        assertThat(failure).isInstanceOf(ExecutionException.class);
        assertThat(failure.getCause())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
