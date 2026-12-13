package io.github.brov3r.survivex.vehicle;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the argument parsing, model resolution and vehicle selection logic without a running game.
 */
class VehicleCommandsTest {

    @Test
    void parseIdAcceptsOnlyPositiveDecimalIdentifiers() {
        assertEquals(OptionalInt.of(42), VehicleCommands.parseId("42"));
        assertEquals(OptionalInt.of(7), VehicleCommands.parseId("007"));
        assertEquals(OptionalInt.of(40_000), VehicleCommands.parseId("40000"));
        assertEquals(OptionalInt.of(1), VehicleCommands.parseId(" 1 "));
        for (String value : List.of("", " ", "0", "-1", "+1", "1.0", "1 2", "abc", "2147483648")) {
            assertTrue(VehicleCommands.parseId(value).isEmpty(), value);
        }
        assertTrue(VehicleCommands.parseId(null).isEmpty());
    }

    @Test
    void parseListPageUsesOnePageByDefaultAndRejectsExtraArguments() {
        assertEquals(OptionalInt.of(1), VehicleCommands.parseListPage(new String[0]));
        assertEquals(OptionalInt.of(3), VehicleCommands.parseListPage(new String[]{"3"}));
        assertTrue(VehicleCommands.parseListPage(new String[]{"0"}).isEmpty());
        assertTrue(VehicleCommands.parseListPage(new String[]{"abc"}).isEmpty());
        assertTrue(VehicleCommands.parseListPage(new String[]{"1", "2"}).isEmpty());
    }

    @Test
    void parseModelsRequestDistinguishesSearchFromPage() {
        assertEquals(Optional.of(new VehicleCommands.ModelsRequest("", 1)),
                VehicleCommands.parseModelsRequest(new String[0]));
        assertEquals(Optional.of(new VehicleCommands.ModelsRequest("", 2)),
                VehicleCommands.parseModelsRequest(new String[]{"2"}));
        assertEquals(Optional.of(new VehicleCommands.ModelsRequest("car", 1)),
                VehicleCommands.parseModelsRequest(new String[]{"car"}));
        assertEquals(Optional.of(new VehicleCommands.ModelsRequest("mod", 3)),
                VehicleCommands.parseModelsRequest(new String[]{"mod", "3"}));
        assertTrue(VehicleCommands.parseModelsRequest(new String[]{"0"}).isEmpty());
        assertTrue(VehicleCommands.parseModelsRequest(new String[]{"mod", "0"}).isEmpty());
        assertTrue(VehicleCommands.parseModelsRequest(new String[]{"a", "b", "c"}).isEmpty());
    }

    @Test
    void filterModelsMatchesFullNamesCaseInsensitivelyAndSortsThem() {
        List<String> names = List.of(
                "Base.Van", "MyMod.ArmoredCar", "Base.CarNormal", "Acme.truck", "Base.CarNormal");
        assertEquals(List.of("Acme.truck", "Base.CarNormal", "Base.Van", "MyMod.ArmoredCar"),
                VehicleCommands.filterModels(names, ""));
        assertEquals(List.of("Base.CarNormal", "MyMod.ArmoredCar"),
                VehicleCommands.filterModels(names, "CAR"));
        assertEquals(List.of("MyMod.ArmoredCar"), VehicleCommands.filterModels(names, "mymod"));
        assertTrue(VehicleCommands.filterModels(names, "missing").isEmpty());
    }

    @Test
    void matchModelPrefersCaseSensitiveFullNamesAndUsesTheFirstDotForShorts() {
        List<String> names = List.of("Mod.Van", "Mod.van", "Mod.Car.Special", "Base.Truck");
        assertEquals("Mod.Van", VehicleCommands.matchModel("Mod.Van", names).name());
        assertEquals("Mod.van", VehicleCommands.matchModel("Mod.van", names).name());
        assertEquals("Base.Truck", VehicleCommands.matchModel("base.truck", names).name());
        assertEquals("Mod.Car.Special", VehicleCommands.matchModel("Car.Special", names).name());

        VehicleCommands.ModelMatch fullCase = VehicleCommands.matchModel("MOD.VAN", names);
        assertFalse(fullCase.found());
        assertTrue(fullCase.ambiguous());
        assertEquals(List.of("Mod.Van", "Mod.van"), fullCase.candidates());

        VehicleCommands.ModelMatch shortCase = VehicleCommands.matchModel("Van", names);
        assertFalse(shortCase.found());
        assertTrue(shortCase.ambiguous());
        assertEquals(List.of("Mod.Van", "Mod.van"), shortCase.candidates());

        VehicleCommands.ModelMatch missing = VehicleCommands.matchModel("Special", names);
        assertFalse(missing.found());
        assertFalse(missing.ambiguous());
        assertTrue(missing.candidates().isEmpty());
    }

    @Test
    void selectNearestUsesSameFloorDistanceAndIdentifierTieBreak() {
        List<VehicleCommands.VehiclePoint> points = List.of(
                new VehicleCommands.VehiclePoint(1, 10, 10, 0),
                new VehicleCommands.VehiclePoint(2, 13, 14, 0),
                new VehicleCommands.VehiclePoint(3, 10, 10, 1),
                new VehicleCommands.VehiclePoint(4, 16, 10, 0),
                new VehicleCommands.VehiclePoint(5, 13, 10, 0));
        assertEquals(OptionalInt.of(1), VehicleCommands.selectNearest(points, 10, 10, 0, 5));
        assertEquals(OptionalInt.of(3), VehicleCommands.selectNearest(points, 10, 10, 1, 5));

        List<VehicleCommands.VehiclePoint> boundary = List.of(
                new VehicleCommands.VehiclePoint(9, 15, 10, 0),
                new VehicleCommands.VehiclePoint(8, 16, 10, 0));
        assertEquals(OptionalInt.of(9), VehicleCommands.selectNearest(boundary, 10, 10, 0, 5));

        List<VehicleCommands.VehiclePoint> ties = List.of(
                new VehicleCommands.VehiclePoint(12, 10, 10, 0),
                new VehicleCommands.VehiclePoint(11, 10, 10, 0));
        assertEquals(OptionalInt.of(11), VehicleCommands.selectNearest(ties, 10, 10, 0, 5));
        assertTrue(VehicleCommands.selectNearest(List.of(), 10, 10, 0, 5).isEmpty());
        assertTrue(VehicleCommands.selectNearest(points, 10, 10, 0, -1).isEmpty());
    }

    @Test
    void pageHelpersSplitResultsIntoFiveEntryPages() {
        List<Integer> items = new ArrayList<>();
        for (int value = 1; value <= 12; value++) {
            items.add(value);
        }
        assertEquals(1, VehicleCommands.pageCount(0));
        assertEquals(1, VehicleCommands.pageCount(5));
        assertEquals(2, VehicleCommands.pageCount(6));
        assertEquals(3, VehicleCommands.pageCount(12));
        assertEquals(List.of(1, 2, 3, 4, 5), VehicleCommands.pageItems(items, 1));
        assertEquals(List.of(11, 12), VehicleCommands.pageItems(items, 3));
        assertTrue(VehicleCommands.pageItems(items, 4).isEmpty());
        assertTrue(VehicleCommands.pageItems(items, 0).isEmpty());
    }
}
