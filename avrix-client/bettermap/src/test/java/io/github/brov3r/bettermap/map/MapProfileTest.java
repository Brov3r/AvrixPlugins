package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapSession.Category;
import io.github.brov3r.bettermap.map.MapSession.Layer;
import io.github.brov3r.bettermap.map.MapSession.Pin;
import io.github.brov3r.bettermap.map.MapSession.Theme;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link MapProfile}.
 */
class MapProfileTest {
    @Test
    void defaultsAndComplexProfileRoundTrip() {
        MapProfile defaults = MapProfile.defaults();
        assertEquals(Theme.CLASSIC, defaults.theme());
        assertEquals(EnumSet.complementOf(EnumSet.of(Layer.TRAIL, Layer.ANIMALS, Layer.ZOMBIES)),
                defaults.layers());
        assertTrue(defaults.pins().isEmpty());
        assertEquals(new MiniLayout(false).state(), defaults.layout());
        assertEquals(new MapJournal().state(), defaults.journal());
        assertEquals(defaults, MapProfile.decode(defaults.encode()));

        List<List<Point>> strokes = List.of(
                List.of(new Point(-10.5, 20.25), new Point(0.0, 1.0)),
                List.of(new Point(1e-9, -1e9), new Point(42.0, 43.0), new Point(44.0, 45.0))
        );
        List<Point> trail = List.of(new Point(-5.0, 6.0), new Point(7.0, -8.0));
        MiniLayout.State layout = new MiniLayout.State(
                0.25, 0.75, 320f, false, false, true, true, 1.25, -0.5);
        MapJournal.State journal = new MapJournal.State(strokes, trail, 123.5, true, true);
        MapProfile profile = new MapProfile(Theme.DARK,
                EnumSet.of(Layer.ROADS, Layer.PINS, Layer.ROUTE),
                List.of(
                        new Pin("Base camp", new Point(10.0, 20.0), Category.HOME),
                        new Pin("Shelter \u0423\u0431\u0435\u0436\u0438\u0449\u0435",
                                new Point(-30.5, 40.25), Category.SUPPLIES),
                        new Pin("Danger zone", new Point(50.0, 60.0), Category.DANGER)
                ),
                layout, journal);

        String encoded = profile.encode();
        MapProfile decoded = MapProfile.decode(encoded);

        assertEquals(profile, decoded);
        assertEquals(encoded, decoded.encode());
        assertEquals(layout, decoded.layout());
        assertEquals(journal, decoded.journal());
    }

    @Test
    void legacyProfileHidesTrailOnceWithoutDiscardingJournalOrMarkers() {
        MapProfile original = new MapProfile(Theme.DARK, EnumSet.of(Layer.TRAIL, Layer.PINS),
                List.of(new Pin("Home", new Point(11, 12), Category.HOME)), new MiniLayout(false).state(),
                new MapJournal.State(List.of(), List.of(new Point(18, 19)), 3.5, false, true));
        byte[] data = Base64.getDecoder().decode(original.encode());
        // Version one ended after the tracking flag, before scale, rotation, floor and empty filter.
        byte[] old = Arrays.copyOf(data, data.length - 19);
        old[3] = 1;
        MapProfile migrated = MapProfile.decode(Base64.getEncoder().encodeToString(old));
        assertEquals(Set.of(Layer.PINS), migrated.layers());
        assertEquals(original.journal(), migrated.journal());
        assertEquals(original.pins(), migrated.pins());
        assertEquals(Theme.DARK, migrated.theme());
        assertEquals(original, MapProfile.decode(original.encode()));
    }

    @Test
    void corruptedAndOversizedProfilesAreRejected() {
        String valid = MapProfile.defaults().encode();
        byte[] raw = Base64.getDecoder().decode(valid);

        assertCorrupt(null);
        assertCorrupt("not-base64!");
        assertCorrupt(Base64.getEncoder().encodeToString(new byte[] {0, 0, 0, 1}));
        assertCorrupt("A".repeat(4 * 1024 * 1024 + 1));

        byte[] wrongVersion = raw.clone();
        wrongVersion[3] = 3;
        assertCorrupt(Base64.getEncoder().encodeToString(wrongVersion));

        byte[] wrongEnum = raw.clone();
        wrongEnum[6] = 'X';
        assertCorrupt(Base64.getEncoder().encodeToString(wrongEnum));

        byte[] truncated = Arrays.copyOf(raw, raw.length - 1);
        assertCorrupt(Base64.getEncoder().encodeToString(truncated));

        byte[] trailing = Arrays.copyOf(raw, raw.length + 1);
        assertCorrupt(Base64.getEncoder().encodeToString(trailing));
    }

    @Test
    void invalidProfileLimitsAndFieldsAreRejected() {
        MiniLayout.State layout = new MiniLayout(false).state();
        MapJournal.State emptyJournal = new MapJournal().state();

        assertThrows(IllegalArgumentException.class, () -> new MapProfile(Theme.CLASSIC,
                EnumSet.allOf(Layer.class),
                List.of(new Pin("n".repeat(1025), new Point(0.0, 0.0), Category.GENERAL)),
                layout, emptyJournal));

        List<Pin> tooManyPins = new ArrayList<>();
        for (int index = 0; index < 4097; index++) {
            tooManyPins.add(new Pin("Pin " + index, new Point(0.0, 0.0), Category.GENERAL));
        }
        assertThrows(IllegalArgumentException.class, () -> new MapProfile(Theme.CLASSIC,
                EnumSet.allOf(Layer.class), tooManyPins, layout, emptyJournal));

        List<List<Point>> tooManyStrokes = new ArrayList<>();
        for (int index = 0; index < 129; index++) {
            tooManyStrokes.add(List.of());
        }
        assertThrows(IllegalArgumentException.class, () -> new MapProfile(Theme.CLASSIC,
                EnumSet.allOf(Layer.class), List.of(), layout,
                new MapJournal.State(tooManyStrokes, List.of(), 0.0, false, false)));

        List<Point> longStroke = new ArrayList<>();
        for (int index = 0; index < 257; index++) {
            longStroke.add(new Point(index, index));
        }
        assertThrows(IllegalArgumentException.class, () -> new MapProfile(Theme.CLASSIC,
                EnumSet.allOf(Layer.class), List.of(), layout,
                new MapJournal.State(List.of(longStroke), List.of(), 0.0, false, false)));

        List<Point> longTrail = new ArrayList<>();
        for (int index = 0; index < 2049; index++) {
            longTrail.add(new Point(index, index));
        }
        assertThrows(IllegalArgumentException.class, () -> new MapProfile(Theme.CLASSIC,
                EnumSet.allOf(Layer.class), List.of(), layout,
                new MapJournal.State(List.of(), longTrail, 0.0, false, false)));

        assertThrows(IllegalArgumentException.class, () -> new MapProfile(Theme.CLASSIC,
                EnumSet.allOf(Layer.class), List.of(), layout,
                new MapJournal.State(List.of(), List.of(), -1.0, false, false)));

        assertThrows(IllegalArgumentException.class, () -> new MapProfile(Theme.CLASSIC,
                EnumSet.allOf(Layer.class), List.of(), layout,
                new MapJournal.State(List.of(), List.of(), Double.NaN, false, false)));

        assertThrows(IllegalArgumentException.class, () -> new MapProfile(Theme.CLASSIC,
                EnumSet.allOf(Layer.class),
                List.of(new Pin("NaN", new Point(Double.NaN, 0.0), Category.GENERAL)),
                layout, emptyJournal));

        assertThrows(IllegalArgumentException.class, () -> new MapProfile(Theme.CLASSIC,
                EnumSet.allOf(Layer.class), List.of(),
                new MiniLayout.State(0.0, 0.0, -1f, true, true, false, false, 0.62, 0.0),
                emptyJournal));
    }

    @Test
    void profilesAreIsolatedAndAutomaticMarkersReplaceTheirCategory() {
        Pin general = new Pin("Camp", new Point(1.0, 2.0), Category.GENERAL);
        Pin oldDeath = new Pin("Old death", new Point(3.0, 4.0), Category.DEATH);
        Pin oldParking = new Pin("Old parking", new Point(5.0, 6.0), Category.PARKING);
        Pin home = new Pin("Home", new Point(7.0, 8.0), Category.HOME);
        List<Pin> pins = new ArrayList<>(List.of(general, oldDeath, oldParking, home));
        Set<Layer> layers = EnumSet.of(Layer.ROADS, Layer.PINS);
        List<Point> stroke = new ArrayList<>(List.of(new Point(1.0, 1.0), new Point(2.0, 2.0)));
        List<List<Point>> strokes = new ArrayList<>();
        strokes.add(stroke);
        List<Point> trail = new ArrayList<>(List.of(new Point(3.0, 3.0)));
        MapJournal.State journal = new MapJournal.State(strokes, trail, 10.0, false, true);
        MapProfile original = new MapProfile(Theme.MODERN, layers, pins,
                new MiniLayout(false).state(), journal);

        pins.clear();
        layers.clear();
        stroke.add(new Point(9.0, 9.0));
        strokes.clear();
        trail.add(new Point(8.0, 8.0));

        assertEquals(List.of(general, oldDeath, oldParking, home), original.pins());
        assertEquals(EnumSet.of(Layer.ROADS, Layer.PINS), original.layers());
        assertEquals(List.of(new Point(1.0, 1.0), new Point(2.0, 2.0)),
                original.journal().strokes().get(0));
        assertEquals(List.of(new Point(3.0, 3.0)), original.journal().trail());
        assertThrows(UnsupportedOperationException.class, () -> original.pins().add(general));
        assertThrows(UnsupportedOperationException.class, () -> original.layers().add(Layer.PLACES));
        assertThrows(UnsupportedOperationException.class, () -> original.journal().strokes().add(List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> original.journal().strokes().get(0).add(new Point(0.0, 0.0)));
        assertThrows(UnsupportedOperationException.class,
                () -> original.journal().trail().add(new Point(0.0, 0.0)));

        MapProfile death = original.automatic(Category.DEATH, new Point(100.0, 200.0));
        assertNotSame(original, death);
        assertEquals(4, death.pins().size());
        assertFalse(death.pins().contains(oldDeath));
        assertTrue(death.pins().contains(general));
        assertTrue(death.pins().contains(oldParking));
        assertTrue(death.pins().contains(home));
        Pin lastDeath = new Pin("Last death", new Point(100.0, 200.0), Category.DEATH);
        assertTrue(death.pins().contains(lastDeath));

        MapProfile parked = death.automatic(Category.PARKING, new Point(300.0, 400.0));
        assertNotSame(death, parked);
        assertEquals(4, parked.pins().size());
        assertFalse(parked.pins().contains(oldParking));
        assertTrue(parked.pins().contains(lastDeath));
        assertTrue(parked.pins().contains(general));
        assertTrue(parked.pins().contains(home));
        assertTrue(parked.pins().contains(
                new Pin("Parked car", new Point(300.0, 400.0), Category.PARKING)));
        assertSame(parked, parked.automatic(Category.GENERAL, new Point(0.0, 0.0)));
    }

    @Test
    void keyIsStableCaseSensitiveAndDoesNotRevealParts() {
        String key = MapProfile.key("Survivor", "SteamId:76561198000000000", "Region");
        assertEquals(64, key.length());
        assertTrue(key.matches("[0-9a-f]{64}"));
        assertEquals(key, MapProfile.key("Survivor", "SteamId:76561198000000000", "Region"));
        assertNotEquals(key, MapProfile.key("survivor", "SteamId:76561198000000000", "Region"));
        assertNotEquals(MapProfile.key("ab", "c"), MapProfile.key("a", "bc"));
        assertFalse(key.contains("Survivor"));
        assertFalse(key.contains("SteamId"));
        assertThrows(IllegalArgumentException.class, () -> MapProfile.key("a", null));
        assertThrows(IllegalArgumentException.class, () -> MapProfile.key((String[]) null));
    }

    private static void assertCorrupt(String value) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> MapProfile.decode(value));
        assertTrue(error.getCause() != null);
    }
}
