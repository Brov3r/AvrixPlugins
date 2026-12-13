package io.github.brov3r.survivex.travel;

import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Verifies persistence, normalization and in-memory behavior of the travel store.
 */
class PlacesTest extends DatabaseTest {

    @Test
    void persistedPointsSurviveReloadWithNormalizedKeys(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point spawn = new Point(100.5f, 200.25f, 0.0f);
        Point home = new Point(300.5f, 400.75f, 1.0f);
        Point warp = new Point(500.5f, 600.5f, 2.0f);

        Places places = places(file);
        places.setSpawn(spawn);
        places.setHome("Alice", home);
        places.setWarp("Trade Post", warp);

        Places reloaded = places(file);
        assertEquals(spawn, reloaded.spawn());
        assertEquals(home, reloaded.home("alice"));
        assertEquals(home, reloaded.home("ALICE"));
        assertEquals(warp, reloaded.warp("trade post"));
        assertEquals(List.of("trade post"), reloaded.warps());
    }

    @Test
    void removalOfWarpSurvivesReload(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");

        Places places = places(file);
        places.setWarp("Base", new Point(10.5f, 20.5f, 0.0f));
        places.setWarp("Second", new Point(30.5f, 40.5f, 0.0f));
        places.setWarp("BASE", null);

        Places reloaded = places(file);
        assertNull(reloaded.warp("base"));
        assertEquals(List.of("second"), reloaded.warps());
    }

    @Test
    void separateStoresDoNotShareData(@TempDir Path directory) {
        Path firstFile = directory.resolve("first.db");
        Path secondFile = directory.resolve("second.db");
        Point firstPoint = new Point(1.5f, 2.5f, 0.0f);
        Point secondPoint = new Point(4.5f, 5.5f, 6.0f);

        Places first = places(firstFile);
        Places second = places(secondFile);
        first.setSpawn(firstPoint);
        first.setHome("Alice", firstPoint);
        second.setSpawn(secondPoint);

        assertEquals(firstPoint, first.home("alice"));
        assertNull(second.home("alice"));
        assertEquals(firstPoint, places(firstFile).spawn());
        assertEquals(secondPoint, places(secondFile).spawn());
    }

    @Test
    void homesOfNonAsciiNamesStayDistinct(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point upper = new Point(1.5f, 2.5f, 0.0f);
        Point lower = new Point(3.5f, 4.5f, 5.0f);

        Places places = places(file);
        places.setHome("É", upper);
        places.setHome("é", lower);

        Places reloaded = places(file);
        assertEquals(upper, reloaded.home("É"));
        assertEquals(lower, reloaded.home("é"));
    }

    @Test
    void backPositionIsUnknownWithoutObservedTeleport(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");

        Places places = places(file);
        places.setWarp("Base", new Point(10.5f, 20.5f, 0.0f));

        assertNull(places.back("alice"));
        assertNull(places(file).back("alice"));
    }

    @Test
    void backPositionSurvivesReloadWithNormalizedAccountKey(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point point = new Point(10.5f, 20.5f, 0.0f);

        Places places = places(file);
        places.setBack("Alice", point);

        assertEquals(point, places.back("alice"));
        assertEquals(point, places.back("ALICE"));
        places.database().close();

        assertEquals(point, places(file).back("alice"));
    }

    @Test
    void rapidBackReplacementsKeepTheLatestPoint(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point first = new Point(1.5f, 2.5f, 0.0f);
        Point second = new Point(3.5f, 4.5f, 0.0f);
        Point third = new Point(5.5f, 6.5f, 1.0f);

        Places places = places(file);
        places.setBack("Alice", first);
        places.setBack("alice", second);
        places.setBack("ALICE", third);

        assertEquals(third, places.back("Alice"));
        places.database().close();

        assertEquals(third, places(file).back("alice"));
    }

    @Test
    void backPointsOfDifferentAccountsAreIndependent(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point alice = new Point(1.5f, 2.5f, 0.0f);
        Point bob = new Point(3.5f, 4.5f, 0.0f);

        Places places = places(file);
        places.setBack("Alice", alice);
        places.setBack("Bob", bob);
        places.database().close();

        Places reloaded = places(file);
        assertEquals(alice, reloaded.back("alice"));
        assertEquals(bob, reloaded.back("bob"));
    }

    @Test
    void invalidBackPointsAreIgnored(@TempDir Path directory) {
        Path file = directory.resolve("travel.db");
        Point valid = new Point(7.5f, 8.5f, 0.0f);

        Places places = places(file);
        places.setBack("Alice", valid);
        places.setBack("Alice", new Point(Float.NaN, 8.5f, 0.0f));
        places.setBack("Alice", new Point(7.5f, Float.POSITIVE_INFINITY, 0.0f));
        places.setBack("Alice", new Point(7.5f, 8.5f, Float.NaN));
        places.setBack("Alice", null);
        places.setBack("Bob", new Point(Float.NaN, 0.0f, 0.0f));

        assertEquals(valid, places.back("alice"));
        assertNull(places.back("bob"));
        places.database().close();

        Places reloaded = places(file);
        assertEquals(valid, reloaded.back("alice"));
        assertNull(reloaded.back("bob"));
    }

    private Places places(Path file) {
        return new Places(open(file));
    }
}
