package io.github.brov3r.citizens.command;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArgumentsTest {

    private static final float NORTH = (float) (-Math.PI / 2.0);
    private static final float NORTH_EAST = (float) (-Math.PI / 4.0);
    private static final float EAST = 0.0f;
    private static final float SOUTH_EAST = (float) (Math.PI / 4.0);
    private static final float SOUTH = (float) (Math.PI / 2.0);
    private static final float SOUTH_WEST = (float) (3.0 * Math.PI / 4.0);
    private static final float WEST = (float) Math.PI;
    private static final float NORTH_WEST = (float) (-3.0 * Math.PI / 4.0);

    @Test
    void parsesCreateDefaultsAndGender() {
        Arguments.Create female = Arguments.parseCreate(new String[]{"create", "Alice", "female"});
        assertEquals("Alice", female.name());
        assertTrue(female.female());
        assertEquals(List.of("Base.Tshirt_WhiteTINT", "Base.Trousers_Denim"), female.clothing());
        assertEquals("", female.hand());

        Arguments.Create male = Arguments.parseCreate(new String[]{"create", "Bob", "male"});
        assertEquals("Bob", male.name());
        assertFalse(male.female());
        assertEquals(Arguments.DEFAULT_CLOTHING, male.clothing());
        assertEquals("", male.hand());
    }

    @Test
    void parsesCreateOptionsUnicodeNameAndWeaponAlias() {
        Arguments.Create withHand = Arguments.parseCreate(new String[]{
                "create", "Имя-Ёж_42", "female",
                "clothes=Base.WaterBottle,Base.Hat_Army-2", "hand=Base.WaterBottle"
        });
        assertEquals("Имя-Ёж_42", withHand.name());
        assertTrue(withHand.female());
        assertEquals(List.of("Base.WaterBottle", "Base.Hat_Army-2"), withHand.clothing());
        assertEquals("Base.WaterBottle", withHand.hand());

        Arguments.Create withWeapon = Arguments.parseCreate(new String[]{
                "create", "Bob", "male", "weapon=Base.Axe", "clothes=Base.Shirt"
        });
        assertEquals(List.of("Base.Shirt"), withWeapon.clothing());
        assertEquals("Base.Axe", withWeapon.hand());
    }

    @Test
    void acceptsTwelveClothingItemsAndRejectsMore() {
        StringJoiner twelve = new StringJoiner(",", "clothes=", "");
        StringJoiner thirteen = new StringJoiner(",", "clothes=", "");
        for (int index = 0; index < 13; index++) {
            String item = "Base.Item-" + index + "_X";
            if (index < 12) {
                twelve.add(item);
            }
            thirteen.add(item);
        }

        Arguments.Create parsed = Arguments.parseCreate(new String[]{
                "create", "Alice", "female", twelve.toString()
        });
        assertEquals(Arguments.MAX_CLOTHING_ITEMS, parsed.clothing().size());
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseCreate(new String[]{
                        "create", "Alice", "female", thirteen.toString()
                }));
    }

    @Test
    void rejectsInvalidCreateArguments() {
        assertInvalidCreate("create", "Alice");
        assertInvalidCreate("info", "Alice", "female");
        assertInvalidCreate("create", "bad name", "female");
        assertInvalidCreate("create", "Alice!", "female");
        assertInvalidCreate("create", "a".repeat(25), "female");
        assertInvalidCreate("create", "", "female");
        assertInvalidCreate("create", "Alice", "other");
        assertInvalidCreate("create", "Alice", "female", "clothes");
        assertInvalidCreate("create", "Alice", "female", "hat=Base.Hat");
        assertInvalidCreate("create", "Alice", "female", "clothes=");
        assertInvalidCreate("create", "Alice", "female", "hand=");
        assertInvalidCreate("create", "Alice", "female", "hand=Base.A", "hand=Base.B");
        assertInvalidCreate("create", "Alice", "female", "hand=Base.A", "weapon=Base.B");
        assertInvalidCreate("create", "Alice", "female", "clothes=Base.A", "clothes=Base.B");
        assertInvalidCreate("create", "Alice", "female", "clothes=Base.A,Base.A");
        assertInvalidCreate("create", "Alice", "female", "clothes=Base.");
        assertInvalidCreate("create", "Alice", "female", "clothes=base.Item");
        assertInvalidCreate("create", "Alice", "female", "clothes=Mod.Item");
        assertInvalidCreate("create", "Alice", "female", "clothes=Base.Item.Extra");
        assertInvalidCreate("create", "Alice", "female", "clothes=Base.Item!");
        assertInvalidCreate("create", "Alice", "female", "clothes=Base.Item,");
        assertInvalidCreate("create", "Alice", "female", "hand=Base.Bad Item");
    }

    @Test
    void parsesExactNameCommands() {
        assertEquals("Alice", Arguments.parseInfo(new String[]{"info", "Alice"}));
        assertEquals("Имя-Ёж", Arguments.parseCome(new String[]{"come", "Имя-Ёж"}));
        assertEquals("Bob_1", Arguments.parseRemove(new String[]{"remove", "Bob_1"}));

        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseInfo(new String[]{"info"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseInfo(new String[]{"info", "Alice", "extra"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseRemove(new String[]{"remove", "bad!"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseCome(new String[]{"info", "Alice"}));
    }

    @Test
    void parsesListPage() {
        assertEquals(1, Arguments.parseList(new String[]{"list"}));
        assertEquals(3, Arguments.parseList(new String[]{"list", "3"}));

        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseList(new String[]{"list", "0"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseList(new String[]{"list", "-1"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseList(new String[]{"list", "abc"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseList(new String[]{"list", "999999999999"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseList(new String[]{"list", "1", "2"}));
    }

    @Test
    void parsesCompassDirectionsAndMe() {
        String[][] directions = {
                {"n", "north"},
                {"ne", "northeast"},
                {"e", "east"},
                {"se", "southeast"},
                {"s", "south"},
                {"sw", "southwest"},
                {"w", "west"},
                {"nw", "northwest"}
        };
        float[] angles = {NORTH, NORTH_EAST, EAST, SOUTH_EAST, SOUTH, SOUTH_WEST, WEST, NORTH_WEST};
        for (int index = 0; index < directions.length; index++) {
            for (String token : directions[index]) {
                assertDirection(token, angles[index]);
            }
            assertDirection(directions[index][1].toUpperCase(Locale.ROOT), angles[index]);
        }

        Arguments.Face me = Arguments.parseFace(new String[]{"face", "Alice", "me"});
        assertEquals(Arguments.FacingKind.ME, me.kind());
        assertEquals("Alice", me.name());
    }

    @Test
    void parsesFaceCoordinatesAndRejectsInvalidFaceInput() {
        Arguments.Face point = Arguments.parseFace(new String[]{"face", "Bob", "-12.5", "30.25"});
        assertEquals(Arguments.FacingKind.POINT, point.kind());
        assertEquals("Bob", point.name());
        assertEquals(-12.5f, point.x(), 0.0f);
        assertEquals(30.25f, point.y(), 0.0f);

        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseFace(new String[]{"face", "Bob"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseFace(new String[]{"face", "Bob", "up"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseFace(new String[]{"face", "Bob", "10"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseFace(new String[]{"face", "Bob", "NaN", "2"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseFace(new String[]{"face", "Bob", "1", "Infinity"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseFace(new String[]{"face", "Bob", "abc", "2"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseFace(new String[]{"face", "Bob", "2", "3", "4"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseFace(new String[]{"face", "Bob", "north", "2"}));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseFace(new String[]{"face", "bad!", "north"}));
    }

    @Test
    void computesFacingAnglesFromCoordinatesAndRejectsSamePoint() {
        assertEquals(NORTH, Arguments.angleTo(10f, 20f, 10f, 15f), 1e-6f);
        assertEquals(EAST, Arguments.angleTo(10f, 20f, 15f, 20f), 1e-6f);
        assertEquals(SOUTH, Arguments.angleTo(10f, 20f, 10f, 25f), 1e-6f);
        assertEquals(WEST, Arguments.angleTo(10f, 20f, 5f, 20f), 1e-6f);
        assertEquals(NORTH_EAST, Arguments.angleTo(10f, 20f, 11f, 19f), 1e-6f);
        assertEquals(SOUTH_WEST, Arguments.angleTo(10f, 20f, 9f, 21f), 1e-6f);
        assertEquals((float) Math.atan2(2.0, 1.0), Arguments.angleTo(0f, 0f, 1f, 2f), 1e-6f);

        assertThrows(IllegalArgumentException.class, () -> Arguments.angleTo(3f, 4f, 3f, 4f));
        assertThrows(IllegalArgumentException.class, () -> Arguments.angleTo(Float.NaN, 0f, 1f, 1f));
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.angleTo(0f, 0f, 1f, Float.POSITIVE_INFINITY));
    }

    @Test
    void validatesHelpArguments() {
        Arguments.parseHelp(new String[]{"help"});
        assertThrows(IllegalArgumentException.class,
                () -> Arguments.parseHelp(new String[]{"help", "extra"}));
    }

    private static void assertInvalidCreate(String... args) {
        assertThrows(IllegalArgumentException.class, () -> Arguments.parseCreate(args));
    }

    private static void assertDirection(String token, float expectedAngle) {
        Arguments.Face face = Arguments.parseFace(new String[]{"face", "Alice", token});
        assertEquals(Arguments.FacingKind.DIRECTION, face.kind());
        assertEquals("Alice", face.name());
        assertEquals(expectedAngle, face.angle(), 1e-6f);
    }
}
