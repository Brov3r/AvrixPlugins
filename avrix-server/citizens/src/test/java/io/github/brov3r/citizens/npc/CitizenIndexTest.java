package io.github.brov3r.citizens.npc;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitizenIndexTest {

    @Test
    void validNameAcceptsUnicodeLettersDigitsAndSeparators() {
        assertTrue(Citizen.validName("a"));
        assertTrue(Citizen.validName("Alice_01-b"));
        assertTrue(Citizen.validName("Имя-Ёж_42"));
        assertTrue(Citizen.validName("a".repeat(24)));
        assertTrue(Citizen.validName("١٢٣"));

        assertFalse(Citizen.validName(null));
        assertFalse(Citizen.validName(""));
        assertFalse(Citizen.validName("a".repeat(25)));
        assertFalse(Citizen.validName("Alice Smith"));
        assertFalse(Citizen.validName("Alice!"));
        assertFalse(Citizen.validName("bad.name"));
    }

    @Test
    void citizenValidatesFieldsAndCopiesClothing() {
        List<String> clothing = new ArrayList<>(List.of("shirt", "trousers"));
        Citizen citizen = new Citizen(UUID.randomUUID(), "Alice", true, clothing, "axe",
                1.5f, -2.5f, 3, 0.75f);
        clothing.add("hat");

        assertEquals(List.of("shirt", "trousers"), citizen.clothing());
        assertThrows(UnsupportedOperationException.class, () -> citizen.clothing().add("hat"));

        UUID id = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class,
                () -> new Citizen(id, "bad name", false, List.of(), "", 0f, 0f, 0, 0f));
        assertThrows(IllegalArgumentException.class,
                () -> new Citizen(id, "Alice", false, List.of(), "", Float.NaN, 0f, 0, 0f));
        assertThrows(IllegalArgumentException.class,
                () -> new Citizen(id, "Alice", false, List.of(), "", 0f,
                        Float.POSITIVE_INFINITY, 0, 0f));
        assertThrows(IllegalArgumentException.class,
                () -> new Citizen(id, "Alice", false, List.of(), "", 0f, 0f, 0,
                        Float.NEGATIVE_INFINITY));
        assertThrows(NullPointerException.class,
                () -> new Citizen(null, "Alice", false, List.of(), "", 0f, 0f, 0, 0f));
        assertThrows(NullPointerException.class,
                () -> new Citizen(id, null, false, List.of(), "", 0f, 0f, 0, 0f));
        assertThrows(NullPointerException.class,
                () -> new Citizen(id, "Alice", false, null, "", 0f, 0f, 0, 0f));
        assertThrows(NullPointerException.class,
                () -> new Citizen(id, "Alice", false, List.of(), null, 0f, 0f, 0, 0f));
        List<String> withNull = new ArrayList<>();
        withNull.add("shirt");
        withNull.add(null);
        assertThrows(NullPointerException.class,
                () -> new Citizen(id, "Alice", false, withNull, "", 0f, 0f, 0, 0f));
    }

    @Test
    void atPreservesProfileAndRejectsNonFinitePosition() {
        Citizen original = new Citizen(UUID.randomUUID(), "Alice", true, List.of("dress"), "",
                -4f, 12f, -1, 0.5f);
        Citizen moved = original.at(10f, -20f, 2, 1.25f);

        assertNotSame(original, moved);
        assertEquals(original.id(), moved.id());
        assertEquals(original.name(), moved.name());
        assertEquals(original.female(), moved.female());
        assertEquals(original.clothing(), moved.clothing());
        assertEquals(original.hand(), moved.hand());
        assertEquals(10f, moved.x(), 0.0f);
        assertEquals(-20f, moved.y(), 0.0f);
        assertEquals(2, moved.z());
        assertEquals(1.25f, moved.angle(), 0.0f);
        assertEquals(-4f, original.x(), 0.0f);
        assertEquals(12f, original.y(), 0.0f);
        assertEquals(-1, original.z());
        assertEquals(0.5f, original.angle(), 0.0f);
        assertThrows(IllegalArgumentException.class, () -> original.at(Float.NaN, 0f, 0, 0f));
    }

    @Test
    void putStoresCitizenAndAllReturnsUnmodifiableCollection() {
        CitizenIndex index = new CitizenIndex();
        Citizen alice = citizen(UUID.randomUUID(), "Alice", 1f, 2f, 0);
        Citizen bob = citizen(UUID.randomUUID(), "Bob", 90f, -40f, 5);
        index.put(alice);
        index.put(bob);

        assertEquals(alice, index.get(alice.id()));
        assertEquals(bob, index.get(bob.id()));
        assertNull(index.get(UUID.randomUUID()));
        assertEquals(alice, index.named("alice"));
        assertEquals(alice, index.named("ALICE"));
        assertNull(index.named("Charlie"));
        assertNull(index.named(null));

        Collection<Citizen> all = index.all();
        assertEquals(Set.of(alice, bob), Set.copyOf(all));
        assertThrows(UnsupportedOperationException.class, () -> all.add(alice));
    }

    @Test
    void putUpdatesCitizenAcrossBucketsAndAllowsOwnNameCaseChange() {
        CitizenIndex index = new CitizenIndex();
        UUID id = UUID.randomUUID();
        Citizen alice = new Citizen(id, "Alice", false, List.of("shirt"), "axe", 1f, 1f, 0, 0f);
        Citizen bob = citizen(UUID.randomUUID(), "Bob", 30f, 30f, 0);
        index.put(alice);
        index.put(bob);

        Citizen moved = new Citizen(id, "Alice", true, List.of("dress", "boots"), "bat",
                20f, 20f, 2, 1.5f);
        index.put(moved);

        assertEquals(moved, index.get(id));
        assertEquals(moved, index.named("aLiCe"));
        assertEquals(Set.of(moved, bob), Set.copyOf(index.all()));
        assertTrue(index.nearby(1f, 1f, 0).isEmpty());
        assertEquals(Set.of("Alice"), names(index.nearby(20f, 20f, 0)));
        assertEquals(Set.of("Bob"), names(index.nearby(30f, 30f, 0)));

        Citizen renamed = new Citizen(id, "ALICE", true, moved.clothing(), moved.hand(),
                20f, 20f, 2, 1.5f);
        index.put(renamed);
        assertEquals(renamed, index.get(id));
        assertEquals(renamed, index.named("alice"));
        assertEquals(Set.of(renamed, bob), Set.copyOf(index.all()));
    }

    @Test
    void putUpdatesCitizenWithinSameBucketWithoutAffectingOthers() {
        CitizenIndex index = new CitizenIndex();
        UUID aliceId = UUID.randomUUID();
        Citizen alice = citizen(aliceId, "Alice", 1f, 1f, 0);
        Citizen bob = citizen(UUID.randomUUID(), "Bob", 2f, 2f, 0);
        index.put(alice);
        index.put(bob);

        Citizen updated = new Citizen(aliceId, "Alicia", true, List.of("coat"), "knife",
                3f, 3f, 1, 0.5f);
        index.put(updated);

        assertSame(updated, index.get(aliceId));
        assertNull(index.named("alice"));
        assertSame(updated, index.named("alicia"));
        assertEquals(Set.of(updated, bob), Set.copyOf(index.all()));
        assertTrue(index.nearby(1f, 1f, 0).isEmpty());
        assertEquals(Set.of("Alicia"), names(index.nearby(3f, 3f, 0)));
        assertEquals(Set.of("Bob"), names(index.nearby(2f, 2f, 0)));
    }

    @Test
    void putRejectsConflictingNamesWithoutCorruptingIndexes() {
        CitizenIndex index = new CitizenIndex();
        Citizen alice = citizen(UUID.randomUUID(), "Alice", 1f, 1f, 0);
        Citizen bob = citizen(UUID.randomUUID(), "Bob", 20f, 20f, 0);
        index.put(alice);
        index.put(bob);

        Citizen conflictingUpdate = citizen(bob.id(), "aLiCe", 40f, 40f, 0);
        assertThrows(IllegalArgumentException.class, () -> index.put(conflictingUpdate));

        Citizen newcomer = citizen(UUID.randomUUID(), "BOB", 50f, 50f, 0);
        assertThrows(IllegalArgumentException.class, () -> index.put(newcomer));

        assertSame(bob, index.get(bob.id()));
        assertSame(alice, index.get(alice.id()));
        assertSame(alice, index.named("alice"));
        assertSame(bob, index.named("bob"));
        assertEquals(Set.of(alice, bob), Set.copyOf(index.all()));
        assertEquals(Set.of("Alice"), names(index.nearby(1f, 1f, 0)));
        assertEquals(Set.of("Bob"), names(index.nearby(20f, 20f, 0)));
        assertTrue(index.nearby(40f, 40f, 0).isEmpty());
        assertNull(index.get(newcomer.id()));
        assertTrue(index.nearby(50f, 50f, 0).isEmpty());
    }

    @Test
    void nameLookupAndConflictsUseRootLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            CitizenIndex index = new CitizenIndex();
            Citizen citizen = citizen(UUID.randomUUID(), "I", 1f, 1f, 0);
            index.put(citizen);

            assertEquals(citizen, index.named("i"));
            assertThrows(IllegalArgumentException.class,
                    () -> index.put(citizen(UUID.randomUUID(), "i", 2f, 2f, 0)));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void removeDeletesCitizenFromAllIndexesAndReturnsRemovedInstance() {
        CitizenIndex index = new CitizenIndex();
        Citizen keep = citizen(UUID.randomUUID(), "Keep", 1f, 1f, 4);
        Citizen gone = citizen(UUID.randomUUID(), "Gone", 2f, 2f, -3);
        index.put(keep);
        index.put(gone);

        assertEquals(gone, index.remove(gone.id()));
        assertNull(index.get(gone.id()));
        assertNull(index.named("gone"));
        assertNull(index.named("GONE"));
        assertEquals(Set.of(keep), Set.copyOf(index.all()));
        assertEquals(Set.of("Keep"), names(index.nearby(1f, 1f, 2)));
        assertTrue(index.nearby(2f, 2f, 0).isEmpty());
        assertNull(index.remove(gone.id()));
        assertNull(index.remove(UUID.randomUUID()));

        assertEquals(keep, index.remove(keep.id()));
        assertTrue(index.all().isEmpty());
        assertNull(index.named("Keep"));
        assertTrue(index.nearby(1f, 1f, 100).isEmpty());
    }

    @Test
    void nearbyTraversesNegativeBucketsUsingFloor() {
        CitizenIndex index = new CitizenIndex();
        putCitizen(index, "origin", 0f, 0f, 0);
        putCitizen(index, "negXEdge", -0.5f, 0f, 0);
        putCitizen(index, "negYEdge", 0f, -0.5f, 0);
        putCitizen(index, "posYEdge", 0f, 0.5f, 0);
        putCitizen(index, "negBoundary", -8f, 0f, 0);
        putCitizen(index, "negBeyond", -8.5f, 0f, 0);
        putCitizen(index, "negYBoundary", 0f, -8f, 0);
        putCitizen(index, "negYBeyond", 0f, -8.5f, 0);

        assertEquals(Set.of("origin"), names(index.nearby(0f, 0f, 0)));
        assertEquals(Set.of("origin", "negXEdge", "negYEdge", "posYEdge"),
                names(index.nearby(0f, 0f, 1)));
        assertEquals(Set.of("negBoundary"), names(index.nearby(-8f, 0f, 0)));
        assertEquals(Set.of("negBoundary", "negBeyond"), names(index.nearby(-8f, 0f, 1)));
        assertEquals(Set.of("negYBoundary"), names(index.nearby(0f, -8f, 0)));
        assertEquals(Set.of("negYBoundary", "negYBeyond"), names(index.nearby(0f, -8f, 1)));
    }

    @Test
    void nearbyTraversesPositiveBucketTransitions() {
        CitizenIndex index = new CitizenIndex();
        putCitizen(index, "left", 7.5f, 0f, 0);
        putCitizen(index, "boundary", 8f, 0f, 0);
        putCitizen(index, "right", 8.5f, 0f, 0);
        putCitizen(index, "belowBoundary", 0f, 7.5f, 0);
        putCitizen(index, "onYBoundary", 0f, 8f, 0);

        assertEquals(Set.of("boundary"), names(index.nearby(8f, 0f, 0)));
        assertEquals(Set.of("left", "boundary", "right"), names(index.nearby(8f, 0f, 1)));
        assertEquals(Set.of("belowBoundary"), names(index.nearby(0f, 7.5f, 0)));
        assertEquals(Set.of("belowBoundary", "onYBoundary"), names(index.nearby(0f, 8f, 1)));
    }

    @Test
    void nearbyFiltersAxisAlignedSquareAndIgnoresZ() {
        CitizenIndex index = new CitizenIndex();
        putCitizen(index, "lowZ", 10f, 10f, -2);
        putCitizen(index, "highZ", 10f, 10f, 7);
        putCitizen(index, "diagonalInside", 13f, 14f, 0);
        putCitizen(index, "cornerInside", 14f, 6f, 0);
        putCitizen(index, "xOutside", 14.5f, 10f, 0);
        putCitizen(index, "yOutside", 10f, 14.5f, 0);

        Set<String> expected = Set.of("lowZ", "highZ", "diagonalInside", "cornerInside");
        assertEquals(expected, names(index.nearby(10f, 10f, 4)));
    }

    @Test
    void nearbyRejectsNonFiniteCenterAndTreatsNegativeRadiusAsEmpty() {
        CitizenIndex index = new CitizenIndex();
        putCitizen(index, "origin", 0f, 0f, 0);

        assertTrue(index.nearby(0f, 0f, -1).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> index.nearby(Float.NaN, 0f, 1));
        assertThrows(IllegalArgumentException.class,
                () -> index.nearby(0f, Float.NEGATIVE_INFINITY, 1));
    }

    @Test
    void nearbyHandlesExtremeFiniteCoordinatesWithoutRollover() {
        CitizenIndex index = new CitizenIndex();
        Citizen max = citizen(UUID.randomUUID(), "Max", Float.MAX_VALUE, Float.MAX_VALUE, 0);
        Citizen min = citizen(UUID.randomUUID(), "Min", -Float.MAX_VALUE, -Float.MAX_VALUE, 0);
        Citizen tiny = citizen(UUID.randomUUID(), "Tiny", Float.MIN_VALUE, -Float.MIN_VALUE, 0);
        Citizen negTiny = citizen(UUID.randomUUID(), "NegTiny", -Float.MIN_VALUE, Float.MIN_VALUE, 0);
        index.put(max);
        index.put(min);
        index.put(tiny);
        index.put(negTiny);

        assertEquals(Set.of("Max"), names(index.nearby(Float.MAX_VALUE, Float.MAX_VALUE, 0)));
        assertEquals(Set.of("Min"), names(index.nearby(-Float.MAX_VALUE, -Float.MAX_VALUE, 0)));
        assertEquals(Set.of("Tiny"), names(index.nearby(Float.MIN_VALUE, -Float.MIN_VALUE, 0)));
        assertEquals(Set.of("NegTiny"), names(index.nearby(-Float.MIN_VALUE, Float.MIN_VALUE, 0)));
        assertEquals(Set.of("Max"),
                names(index.nearby(Float.MAX_VALUE, Float.MAX_VALUE, Integer.MAX_VALUE)));
    }

    @Test
    void nearbyUsesBoundedFallbackForHugeQueries() {
        CitizenIndex index = new CitizenIndex();
        putCitizen(index, "Near", 10f, -10f, 0);
        putCitizen(index, "Boundary", 1000f, 1000f, 0);
        putCitizen(index, "EdgeInside", 1_000_000f, -1_000_000f, 0);
        putCitizen(index, "EdgeOutside", 1_000_001f, 0f, 0);
        putCitizen(index, "Far", Float.MAX_VALUE, 0f, 0);

        assertEquals(Set.of("Near", "Boundary", "EdgeInside"),
                names(index.nearby(0f, 0f, 1_000_000)));
        assertEquals(Set.of("Near", "Boundary", "EdgeInside", "EdgeOutside"),
                names(index.nearby(0f, 0f, Integer.MAX_VALUE)));
    }

    private static Citizen citizen(UUID id, String name, float x, float y, int z) {
        return new Citizen(id, name, false, List.of("shirt"), "", x, y, z, 0f);
    }

    private static void putCitizen(CitizenIndex index, String name, float x, float y, int z) {
        index.put(citizen(UUID.randomUUID(), name, x, y, z));
    }

    private static Set<String> names(Collection<Citizen> citizens) {
        return citizens.stream().map(Citizen::name).collect(Collectors.toSet());
    }
}
