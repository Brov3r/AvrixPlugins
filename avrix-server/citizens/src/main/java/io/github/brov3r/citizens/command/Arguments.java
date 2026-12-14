package io.github.brov3r.citizens.command;

import io.github.brov3r.citizens.movement.Gait;
import io.github.brov3r.citizens.npc.Citizen;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Parser and validator for the arguments of the {@code /npc} command.
 * <p>
 * Every parsing method receives the full argument array where index zero is the subcommand name.
 * Invalid input is rejected with an {@link IllegalArgumentException} whose message is suitable
 * for returning directly to the command sender.
 */
final class Arguments {

    /**
     * Maximum number of clothing items accepted on creation.
     */
    static final int MAX_CLOTHING_ITEMS = 12;

    /**
     * Clothing items used when the {@code clothes} option is omitted.
     */
    static final List<String> DEFAULT_CLOTHING = List.of("Base.Tshirt_WhiteTINT", "Base.Trousers_Denim");

    private static final Pattern ITEM_ID = Pattern.compile("Base\\.[A-Za-z0-9_-]+");
    private static final Pattern COORDINATE = Pattern.compile(
            "[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");

    private static final String CREATE_USAGE = "Usage: /npc create <name> <male|female> "
            + "[clothes=Base.Item,Base.Other] [hand=Base.Item OR weapon=Base.Item (mutually exclusive)] "
            + "[zombies=true|false] [mortal=true|false] [loot=Base.Item,Base.Other]";
    private static final String FACE_USAGE = "Usage: /npc face <name> <n|ne|e|se|s|sw|w|nw|me|x y>";
    private static final String MOVE_USAGE = "Usage: /npc move <name> <walk|run|sneak|auto>";
    private static final String LIST_USAGE = "Usage: /npc list [page]";
    private static final String HELP_USAGE = "Usage: /npc help";
    private static final String PAGE_ERROR = "Page must be a positive integer.";

    private static final float NORTH = (float) (-Math.PI / 2.0);
    private static final float NORTH_EAST = (float) (-Math.PI / 4.0);
    private static final float EAST = 0.0f;
    private static final float SOUTH_EAST = (float) (Math.PI / 4.0);
    private static final float SOUTH = (float) (Math.PI / 2.0);
    private static final float SOUTH_WEST = (float) (3.0 * Math.PI / 4.0);
    private static final float WEST = (float) Math.PI;
    private static final float NORTH_WEST = (float) (-3.0 * Math.PI / 4.0);

    /**
     * Parsed valid arguments of {@code /npc create}.
     *
     * @param name     validated citizen name
     * @param female   whether the female body model was requested
     * @param clothing      immutable list of validated clothing item identifiers
     * @param hand          validated item identifier held in the hand, or an empty string when omitted
     * @param zombieVisible whether the citizen is visible to zombies
     * @param mortal        whether the citizen is mortal
     * @param loot          immutable list of validated loot item identifiers
     */
    record Create(String name, boolean female, List<String> clothing, String hand, boolean zombieVisible,
                  boolean mortal, List<String> loot) {
        Create {
            clothing = List.copyOf(clothing);
            loot = List.copyOf(loot);
        }
    }

    /**
     * Kind of facing target accepted by {@code /npc face}.
     */
    enum FacingKind {
        /**
         * Fixed compass direction expressed in radians.
         */
        DIRECTION,

        /**
         * Face towards the command sender.
         */
        ME,

        /**
         * Face towards explicit world coordinates.
         */
        POINT
    }

    /**
     * Parsed valid arguments of {@code /npc face}.
     *
     * @param name  validated citizen name
     * @param kind  kind of the facing target
     * @param angle facing angle in radians for {@link FacingKind#DIRECTION}, otherwise zero
     * @param x     target x coordinate for {@link FacingKind#POINT}, otherwise zero
     * @param y     target y coordinate for {@link FacingKind#POINT}, otherwise zero
     */
    record Face(String name, FacingKind kind, float angle, float x, float y) {
    }

    /**
     * Parsed valid arguments of {@code /npc move}.
     *
     * @param name validated citizen name
     * @param gait preferred movement gait
     */
    record Move(String name, Gait gait) {
    }

    /**
     * Parsed valid arguments of a boolean toggle command.
     *
     * @param name    validated citizen name
     * @param enabled whether the toggle is turned on
     */
    record Toggle(String name, boolean enabled) {
    }

    /**
     * Prevents instantiation of the utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private Arguments() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated.");
    }

    /**
     * Parses the arguments of {@code /npc create <name> <male|female> [options...]}.
     *
     * @param args full command arguments with {@code create} at index zero
     * @return parsed creation arguments with defaults applied for omitted options
     * @throws IllegalArgumentException if the command arguments are invalid
     */
    static Create parseCreate(String[] args) {
        if (args == null || args.length < 3 || !"create".equalsIgnoreCase(args[0])) {
            throw new IllegalArgumentException(CREATE_USAGE);
        }
        String name = validateName(args[1]);
        boolean female = parseGender(args[2]);

        List<String> clothing = DEFAULT_CLOTHING;
        String hand = "";
        boolean zombieVisible = false;
        boolean mortal = false;
        List<String> loot = List.of();
        boolean clothesSeen = false;
        boolean handSeen = false;
        boolean zombiesSeen = false;
        boolean mortalSeen = false;
        boolean lootSeen = false;
        for (int index = 3; index < args.length; index++) {
            String token = args[index];
            if (token == null) {
                throw new IllegalArgumentException(CREATE_USAGE);
            }
            int separator = token.indexOf('=');
            if (separator <= 0) {
                throw new IllegalArgumentException(
                        "Invalid option '" + token + "'. Options use key=value syntax.");
            }
            String key = token.substring(0, separator).toLowerCase(Locale.ROOT);
            String value = token.substring(separator + 1);
            if (value.isEmpty()) {
                throw new IllegalArgumentException("Option '" + key + "' requires a value.");
            }
            switch (key) {
                case "clothes" -> {
                    if (clothesSeen) {
                        throw new IllegalArgumentException("Duplicate option: clothes.");
                    }
                    clothesSeen = true;
                    clothing = parseClothing(value);
                }
                case "hand", "weapon" -> {
                    if (handSeen) {
                        throw new IllegalArgumentException(
                                "Duplicate hand option. Use either hand= or weapon= once.");
                    }
                    handSeen = true;
                    hand = validateItemId(value, "hand item");
                }
                case "zombies" -> {
                    if (zombiesSeen) {
                        throw new IllegalArgumentException("Duplicate option: zombies.");
                    }
                    zombiesSeen = true;
                    zombieVisible = parseBooleanOption(value, "zombies");
                }
                case "mortal" -> {
                    if (mortalSeen) {
                        throw new IllegalArgumentException("Duplicate option: mortal.");
                    }
                    mortalSeen = true;
                    mortal = parseBooleanOption(value, "mortal");
                }
                case "loot" -> {
                    if (lootSeen) {
                        throw new IllegalArgumentException("Duplicate option: loot.");
                    }
                    lootSeen = true;
                    loot = parseLoot(value);
                }
                default -> throw new IllegalArgumentException(
                        "Unknown option '" + key + "'. Supported options are clothes=, hand=, "
                                + "weapon=, zombies=, mortal= and loot=.");
            }
        }
        return new Create(name, female, clothing, hand, zombieVisible, mortal, loot);
    }

    /**
     * Parses the arguments of {@code /npc info <name>}.
     *
     * @param args full command arguments with {@code info} at index zero
     * @return validated citizen name
     * @throws IllegalArgumentException if the argument count or name is invalid
     */
    static String parseInfo(String[] args) {
        return parseName(args, "info");
    }

    /**
     * Parses the arguments of {@code /npc come <name>}.
     *
     * @param args full command arguments with {@code come} at index zero
     * @return validated citizen name
     * @throws IllegalArgumentException if the argument count or name is invalid
     */
    static String parseCome(String[] args) {
        return parseName(args, "come");
    }

    /**
     * Parses the arguments of {@code /npc remove <name>}.
     *
     * @param args full command arguments with {@code remove} at index zero
     * @return validated citizen name
     * @throws IllegalArgumentException if the argument count or name is invalid
     */
    static String parseRemove(String[] args) {
        return parseName(args, "remove");
    }

    /**
     * Parses the arguments of {@code /npc stop <name>}.
     *
     * @param args full command arguments with {@code stop} at index zero
     * @return validated citizen name
     * @throws IllegalArgumentException if the argument count or name is invalid
     */
    static String parseStop(String[] args) {
        return parseName(args, "stop");
    }

    /**
     * Parses the arguments of {@code /npc zombies <name> <on|off>}.
     *
     * @param args full command arguments with {@code zombies} at index zero
     * @return validated citizen name and zombie visibility flag
     * @throws IllegalArgumentException if the argument count, name, or toggle value is invalid
     */
    static Toggle parseZombies(String[] args) {
        return parseToggle(args, "zombies");
    }

    /**
     * Parses the arguments of {@code /npc mortal <name> <on|off>}.
     *
     * @param args full command arguments with {@code mortal} at index zero
     * @return validated citizen name and mortality flag
     * @throws IllegalArgumentException if the argument count, name, or toggle value is invalid
     */
    static Toggle parseMortal(String[] args) {
        return parseToggle(args, "mortal");
    }

    /**
     * Parses a boolean toggle command of the form {@code /npc <subcommand> <name> <on|off>}.
     *
     * @param args       full command arguments with the subcommand at index zero
     * @param subcommand expected subcommand name matched case-insensitively
     * @return validated citizen name and toggle value
     * @throws IllegalArgumentException if the argument count, name, or toggle value is invalid
     */
    static Toggle parseToggle(String[] args, String subcommand) {
        if (args == null || args.length != 3 || !subcommand.equalsIgnoreCase(args[0])) {
            throw new IllegalArgumentException("Usage: /npc " + subcommand + " <name> <on|off>");
        }
        String name = validateName(args[1]);
        String token = args[2];
        if ("on".equalsIgnoreCase(token)) {
            return new Toggle(name, true);
        }
        if ("off".equalsIgnoreCase(token)) {
            return new Toggle(name, false);
        }
        throw new IllegalArgumentException("Expected on or off for /npc " + subcommand + ": " + token);
    }

    /**
     * Parses the arguments of {@code /npc move <name> <walk|run|sneak|auto>}.
     *
     * @param args full command arguments with {@code move} at index zero
     * @return parsed citizen name and preferred movement gait
     * @throws IllegalArgumentException if the argument count, name, or gait is invalid
     */
    static Move parseMove(String[] args) {
        if (args == null || args.length != 3 || !"move".equalsIgnoreCase(args[0])) {
            throw new IllegalArgumentException(MOVE_USAGE);
        }
        String name = validateName(args[1]);
        String token = args[2];
        if (token == null) {
            throw new IllegalArgumentException("Gait must be walk, run, sneak or auto.");
        }
        Gait gait = switch (token.toLowerCase(Locale.ROOT)) {
            case "walk" -> Gait.WALK;
            case "run" -> Gait.RUN;
            case "sneak" -> Gait.SNEAK;
            case "auto" -> Gait.AUTO;
            default -> throw new IllegalArgumentException(
                    "Gait must be walk, run, sneak or auto: " + token);
        };
        return new Move(name, gait);
    }

    /**
     * Parses the arguments of {@code /npc list [page]} and resolves the one-based page number.
     *
     * @param args full command arguments with {@code list} at index zero
     * @return one-based page number, defaulting to {@code 1} when omitted
     * @throws IllegalArgumentException if the argument count or page number is invalid
     */
    static int parseList(String[] args) {
        if (args == null || args.length < 1 || args.length > 2 || !"list".equalsIgnoreCase(args[0])) {
            throw new IllegalArgumentException(LIST_USAGE);
        }
        if (args.length == 1) {
            return 1;
        }
        String token = args[1];
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException(PAGE_ERROR);
        }
        for (int index = 0; index < token.length(); index++) {
            char character = token.charAt(index);
            if (character < '0' || character > '9') {
                throw new IllegalArgumentException(PAGE_ERROR);
            }
        }
        try {
            int page = Integer.parseInt(token);
            if (page < 1) {
                throw new IllegalArgumentException(PAGE_ERROR);
            }
            return page;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(PAGE_ERROR, e);
        }
    }

    /**
     * Parses the arguments of {@code /npc face <name> <direction|me|x y>}.
     *
     * @param args full command arguments with {@code face} at index zero
     * @return parsed facing request
     * @throws IllegalArgumentException if the command arguments are invalid
     */
    static Face parseFace(String[] args) {
        if (args == null || args.length < 3 || args.length > 4 || !"face".equalsIgnoreCase(args[0])) {
            throw new IllegalArgumentException(FACE_USAGE);
        }
        String name = validateName(args[1]);
        if (args.length == 4) {
            float x = parseCoordinate(args[2], "x");
            float y = parseCoordinate(args[3], "y");
            return new Face(name, FacingKind.POINT, 0.0f, x, y);
        }
        String target = args[2];
        if (target == null) {
            throw new IllegalArgumentException(FACE_USAGE);
        }
        if ("me".equalsIgnoreCase(target)) {
            return new Face(name, FacingKind.ME, 0.0f, 0.0f, 0.0f);
        }
        return new Face(name, FacingKind.DIRECTION, directionAngle(target), 0.0f, 0.0f);
    }

    /**
     * Parses the arguments of {@code /npc help} and rejects extra arguments.
     *
     * @param args full command arguments with {@code help} at index zero
     * @throws IllegalArgumentException if the command has extra or missing arguments
     */
    static void parseHelp(String[] args) {
        if (args == null || args.length != 1 || !"help".equalsIgnoreCase(args[0])) {
            throw new IllegalArgumentException(HELP_USAGE);
        }
    }

    /**
     * Computes the facing angle in radians from one world point to another.
     * <p>
     * North is {@code -pi/2}, east is {@code 0}, south is {@code pi/2}, and west is {@code pi}.
     *
     * @param fromX x coordinate of the citizen
     * @param fromY y coordinate of the citizen
     * @param toX   x coordinate of the facing target
     * @param toY   y coordinate of the facing target
     * @return facing angle in radians in the range {@code [-pi, pi]}
     * @throws IllegalArgumentException if any coordinate is not finite or both points are equal
     */
    static float angleTo(float fromX, float fromY, float toX, float toY) {
        if (!Float.isFinite(fromX) || !Float.isFinite(fromY)
                || !Float.isFinite(toX) || !Float.isFinite(toY)) {
            throw new IllegalArgumentException("Facing coordinates must be finite.");
        }
        double deltaX = (double) toX - fromX;
        double deltaY = (double) toY - fromY;
        if (deltaX == 0.0 && deltaY == 0.0) {
            throw new IllegalArgumentException("The facing point must differ from the citizen's position.");
        }
        return (float) Math.atan2(deltaY, deltaX);
    }

    private static String parseName(String[] args, String subcommand) {
        if (args == null || args.length != 2 || !subcommand.equalsIgnoreCase(args[0])) {
            throw new IllegalArgumentException("Usage: /npc " + subcommand + " <name>");
        }
        return validateName(args[1]);
    }

    private static String validateName(String name) {
        if (!Citizen.validName(name)) {
            throw new IllegalArgumentException(
                    "Invalid citizen name '" + name
                            + "'. Use 1-24 Unicode letters, digits, underscores or hyphens.");
        }
        return name;
    }

    private static boolean parseGender(String token) {
        if ("male".equalsIgnoreCase(token)) {
            return false;
        }
        if ("female".equalsIgnoreCase(token)) {
            return true;
        }
        throw new IllegalArgumentException("Gender must be 'male' or 'female'.");
    }

    private static boolean parseBooleanOption(String value, String option) {
        if ("true".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value)) {
            return false;
        }
        throw new IllegalArgumentException("Option '" + option + "' must be true or false: " + value);
    }

    private static List<String> parseClothing(String value) {
        String[] items = value.split(",", -1);
        if (items.length > MAX_CLOTHING_ITEMS) {
            throw new IllegalArgumentException(
                    "At most " + MAX_CLOTHING_ITEMS + " clothing items are allowed.");
        }
        List<String> clothing = new ArrayList<>(items.length);
        Set<String> seen = new HashSet<>();
        for (String item : items) {
            String validated = validateItemId(item, "clothing item");
            if (!seen.add(validated)) {
                throw new IllegalArgumentException("Duplicate clothing item: " + validated);
            }
            clothing.add(validated);
        }
        return clothing;
    }

    private static List<String> parseLoot(String value) {
        String[] items = value.split(",", -1);
        if (items.length > Citizen.MAX_LOOT) {
            throw new IllegalArgumentException(
                    "At most " + Citizen.MAX_LOOT + " loot items are allowed.");
        }
        List<String> loot = new ArrayList<>(items.length);
        for (String item : items) {
            loot.add(validateItemId(item, "loot item"));
        }
        return loot;
    }

    private static String validateItemId(String item, String label) {
        if (item == null || !ITEM_ID.matcher(item).matches()) {
            throw new IllegalArgumentException(
                    "Invalid " + label + " '" + item
                            + "'. Item IDs must start with 'Base.' followed by letters, digits, '_' or '-'.");
        }
        return item;
    }

    private static float parseCoordinate(String token, String axis) {
        if (token == null || !COORDINATE.matcher(token).matches()) {
            throw new IllegalArgumentException("Invalid " + axis + " coordinate: " + token);
        }
        try {
            float value = Float.parseFloat(token);
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException("Coordinate " + axis + " must be finite: " + token);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid " + axis + " coordinate: " + token, e);
        }
    }

    private static float directionAngle(String token) {
        return switch (token.toLowerCase(Locale.ROOT)) {
            case "n", "north" -> NORTH;
            case "ne", "northeast" -> NORTH_EAST;
            case "e", "east" -> EAST;
            case "se", "southeast" -> SOUTH_EAST;
            case "s", "south" -> SOUTH;
            case "sw", "southwest" -> SOUTH_WEST;
            case "w", "west" -> WEST;
            case "nw", "northwest" -> NORTH_WEST;
            default -> throw new IllegalArgumentException(
                    "Unknown facing target '" + token
                            + "'. Use n, ne, e, se, s, sw, w, nw, me, or x y.");
        };
    }
}
