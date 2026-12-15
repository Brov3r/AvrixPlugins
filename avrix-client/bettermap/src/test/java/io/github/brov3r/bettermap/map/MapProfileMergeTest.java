package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapSession.Category;
import io.github.brov3r.bettermap.map.MapSession.Layer;
import io.github.brov3r.bettermap.map.MapSession.Pin;
import io.github.brov3r.bettermap.map.MapSession.Theme;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link MapProfile#mergeAutomatic(MapProfile, MapProfile)}.
 */
class MapProfileMergeTest {
    @Test
    void unchangedBaseReturnsLatestWithoutCopying() {
        Pin home = new Pin("Home", new Point(1.0, 2.0), Category.HOME);
        MapProfile expected = profile(Theme.CLASSIC, List.of(home));
        MapProfile current = expected.automatic(Category.DEATH, new Point(10.0, 20.0));
        MapProfile latest = profile(Theme.DARK, List.of(
                new Pin("Trip", new Point(3.0, 4.0), Category.GENERAL)));

        assertSame(latest, current.mergeAutomatic(current, latest));
        MapProfile samePinsExpected = new MapProfile(Theme.MODERN, current.layers(), current.pins(),
                current.layout(), current.journal());
        assertSame(latest, current.mergeAutomatic(samePinsExpected, latest));

        Pin death = new Pin("Last death", new Point(10.0, 20.0), Category.DEATH);
        MapProfile manualExpected = profile(Theme.CLASSIC, List.of(home, death));
        MapProfile manualCurrent = profile(Theme.CLASSIC, List.of(
                home, new Pin("Camp", new Point(5.0, 6.0), Category.GENERAL), death));
        assertSame(latest, manualCurrent.mergeAutomatic(manualExpected, latest));
    }

    @Test
    void deathRaceKeepsFreshDeathWithLatestThemeAndManualPins() {
        Pin home = new Pin("Home", new Point(10.0, 20.0), Category.HOME);
        MapProfile expected = profile(Theme.CLASSIC, List.of(home));
        MapProfile current = expected.automatic(Category.DEATH, new Point(100.0, 200.0));
        Pin camp = new Pin("Camp", new Point(30.0, 40.0), Category.GENERAL);
        Pin danger = new Pin("Danger", new Point(50.0, 60.0), Category.DANGER);
        MapProfile latest = profile(Theme.DARK, List.of(home, camp, danger));

        MapProfile merged = current.mergeAutomatic(expected, latest);

        assertEquals(Theme.DARK, merged.theme());
        assertEquals(latest.layers(), merged.layers());
        assertEquals(latest.layout(), merged.layout());
        assertEquals(latest.journal(), merged.journal());
        List<Pin> expectedPins = new ArrayList<>(List.of(home, camp, danger));
        expectedPins.add(new Pin("Last death", new Point(100.0, 200.0), Category.DEATH));
        assertEquals(expectedPins, merged.pins());
    }

    @Test
    void parkingRacePreservesLatestManualDuplicatesAndFreshParking() {
        Pin manual = new Pin("Water", new Point(5.0, 6.0), Category.SUPPLIES);
        Pin oldParking = new Pin("Parked car", new Point(1.0, 1.0), Category.PARKING);
        MapProfile expected = profile(Theme.CLASSIC, List.of(manual, oldParking));
        MapProfile current = expected.automatic(Category.PARKING, new Point(300.0, 400.0));
        MapProfile latest = profile(Theme.MILITARY, List.of(manual, manual, oldParking));

        MapProfile merged = current.mergeAutomatic(expected, latest);

        assertEquals(Theme.MILITARY, merged.theme());
        assertEquals(3, merged.pins().size());
        assertEquals(manual, merged.pins().get(0));
        assertEquals(manual, merged.pins().get(1));
        assertEquals(new Pin("Parked car", new Point(300.0, 400.0), Category.PARKING),
                merged.pins().get(2));
        assertFalse(merged.pins().contains(oldParking));
    }

    @Test
    void deletesActualAutomaticWhenExpectedMatchesCurrent() {
        Pin manual = new Pin("Home", new Point(1.0, 1.0), Category.HOME);
        Pin death = new Pin("Last death", new Point(10.0, 20.0), Category.DEATH);
        MapProfile expected = profile(Theme.CLASSIC, List.of(manual, death));
        MapProfile current = expected.automatic(Category.PARKING, new Point(50.0, 60.0));
        MapProfile latest = profile(Theme.MODERN, List.of(manual));

        MapProfile merged = current.mergeAutomatic(expected, latest);

        assertEquals(Theme.MODERN, merged.theme());
        assertEquals(List.of(manual,
                new Pin("Parked car", new Point(50.0, 60.0), Category.PARKING)), merged.pins());
        assertFalse(merged.pins().stream().anyMatch(pin -> pin.category() == Category.DEATH));
    }

    @Test
    void staleDeletionDoesNotDropFreshAutomatic() {
        Pin manual = new Pin("Home", new Point(1.0, 1.0), Category.HOME);
        Pin oldDeath = new Pin("Last death", new Point(10.0, 20.0), Category.DEATH);
        MapProfile expected = profile(Theme.CLASSIC, List.of(manual, oldDeath));
        MapProfile current = expected.automatic(Category.DEATH, new Point(30.0, 40.0));
        Pin newManual = new Pin("Camp", new Point(2.0, 3.0), Category.GENERAL);
        MapProfile latest = profile(Theme.DARK, List.of(manual, newManual));

        MapProfile merged = current.mergeAutomatic(expected, latest);

        assertEquals(Theme.DARK, merged.theme());
        assertEquals(List.of(manual, newManual,
                new Pin("Last death", new Point(30.0, 40.0), Category.DEATH)), merged.pins());
        assertFalse(merged.pins().contains(oldDeath));
    }

    private static MapProfile profile(Theme theme, List<Pin> pins) {
        return new MapProfile(theme, EnumSet.allOf(Layer.class), pins,
                new MiniLayout(false).state(), new MapJournal().state());
    }
}
