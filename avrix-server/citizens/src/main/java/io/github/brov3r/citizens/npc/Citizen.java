package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.movement.Gait;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Immutable profile and world position of a citizen NPC.
 * <p>
 * Coordinates are expressed in world units, {@code z} is the vertical level, {@code angle}
 * is the facing direction in radians, {@code gait} is the movement mode,
 * {@code zombieVisible} controls whether zombies can target the citizen, {@code mortal} marks
 * whether the citizen can die, {@code health} is its current hit points, and {@code loot} lists
 * item identifiers dropped by the citizen. The clothing and loot lists are copied defensively and
 * cannot be modified. {@code personalityId} holds an optional lowercase namespaced personality
 * identifier and is empty when no explicit personality is assigned, while {@code appearanceSeed}
 * is a nonnegative seed that deterministically selects the citizen appearance.
 *
 * @param id unique citizen identifier
 * @param name display name accepted by {@link #validName(String)}
 * @param female whether the citizen uses the female body model
 * @param clothing immutable list of clothing identifiers
 * @param hand item identifier held in hand, or an empty string when no item is held
 * @param x world x coordinate
 * @param y world y coordinate
 * @param z world z level
 * @param angle facing direction in radians
 * @param gait movement gait of the citizen
 * @param zombieVisible whether zombies can target the citizen
 * @param mortal whether the citizen can die
 * @param health current hit points between 1 and {@link #MAX_HEALTH}
 * @param loot immutable list of loot item identifiers
 * @param personalityId empty string or a lowercase namespaced personality identifier
 * @param appearanceSeed nonnegative seed used to derive the citizen appearance
 */
public record Citizen(UUID id, String name, boolean female, List<String> clothing, String hand,
                      float x, float y, int z, float angle, Gait gait, boolean zombieVisible,
                      boolean mortal, int health, List<String> loot, String personalityId,
                      int appearanceSeed) {

    /**
     * Maximum hit points a citizen can have.
     */
    public static final int MAX_HEALTH = 100;

    /**
     * Maximum number of loot items a citizen can carry.
     */
    public static final int MAX_LOOT = 32;

    private static final int MIN_NAME_LENGTH = 1;
    private static final int MAX_NAME_LENGTH = 24;
    private static final int MAX_PERSONALITY_ID_LENGTH = 96;
    private static final Pattern PERSONALITY_ID_PATTERN =
            Pattern.compile("[a-z0-9][a-z0-9._-]*:[a-z0-9][a-z0-9._-]*");

    /**
     * Creates an immutable citizen and validates all profile, position and survival fields.
     *
     * @param id unique citizen identifier
     * @param name display name accepted by {@link #validName(String)}
     * @param female whether the citizen uses the female body model
     * @param clothing list of clothing identifiers, copied into an immutable list
     * @param hand item identifier held in hand, or an empty string when no item is held
     * @param x world x coordinate
     * @param y world y coordinate
     * @param z world z level
     * @param angle facing direction in radians
     * @param gait movement gait of the citizen
     * @param zombieVisible whether zombies can target the citizen
     * @param mortal whether the citizen can die
     * @param health current hit points between 1 and {@link #MAX_HEALTH}
     * @param loot list of loot item identifiers, copied into an immutable list
     * @param personalityId empty string or a lowercase namespaced personality identifier
     * @param appearanceSeed nonnegative seed used to derive the citizen appearance
     * @throws NullPointerException if id, name, clothing, hand, gait, loot, personalityId, or
     *                              any clothing or loot element is null
     * @throws IllegalArgumentException if the name is invalid, x, y, or angle is not finite,
     *                                  health is outside 1..{@link #MAX_HEALTH}, loot holds more
     *                                  than {@link #MAX_LOOT} items, a loot item is blank or
     *                                  contains a line break, personalityId is non-empty and
     *                                  not a valid namespaced identifier, or appearanceSeed is
     *                                  negative
     */
    public Citizen {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        if (!validName(name)) {
            throw new IllegalArgumentException(
                    "Name must contain 1-24 Unicode letters, digits, underscores or hyphens: " + name);
        }
        Objects.requireNonNull(clothing, "clothing");
        Objects.requireNonNull(hand, "hand");
        Objects.requireNonNull(gait, "gait");
        Objects.requireNonNull(loot, "loot");
        clothing = List.copyOf(clothing);
        if (!Float.isFinite(x)) {
            throw new IllegalArgumentException("x must be finite: " + x);
        }
        if (!Float.isFinite(y)) {
            throw new IllegalArgumentException("y must be finite: " + y);
        }
        if (!Float.isFinite(angle)) {
            throw new IllegalArgumentException("angle must be finite: " + angle);
        }
        if (health < 1 || health > MAX_HEALTH) {
            throw new IllegalArgumentException(
                    "Health must be between 1 and " + MAX_HEALTH + ": " + health);
        }
        if (loot.size() > MAX_LOOT) {
            throw new IllegalArgumentException(
                    "Loot must contain at most " + MAX_LOOT + " items: " + loot.size());
        }
        for (String item : loot) {
            Objects.requireNonNull(item, "loot item");
            if (item.isBlank()) {
                throw new IllegalArgumentException("Loot item must not be blank: '" + item + "'");
            }
            if (item.indexOf('\n') >= 0 || item.indexOf('\r') >= 0) {
                throw new IllegalArgumentException(
                        "Loot item must not contain a line break: " + item);
            }
        }
        loot = List.copyOf(loot);
        Objects.requireNonNull(personalityId, "personalityId");
        if (!personalityId.isEmpty() && !validPersonalityId(personalityId)) {
            throw new IllegalArgumentException(
                    "Personality id must be empty or a lowercase namespaced identifier: "
                            + personalityId);
        }
        if (appearanceSeed < 0) {
            throw new IllegalArgumentException(
                    "Appearance seed must be nonnegative: " + appearanceSeed);
        }
    }

    /**
     * Creates an immutable citizen from a legacy profile without an explicit personality
     * assignment, using the deterministic appearance seed derived from the citizen identifier.
     *
     * @param id unique citizen identifier
     * @param name display name accepted by {@link #validName(String)}
     * @param female whether the citizen uses the female body model
     * @param clothing list of clothing identifiers, copied into an immutable list
     * @param hand item identifier held in hand, or an empty string when no item is held
     * @param x world x coordinate
     * @param y world y coordinate
     * @param z world z level
     * @param angle facing direction in radians
     * @param gait movement gait of the citizen
     * @param zombieVisible whether zombies can target the citizen
     * @param mortal whether the citizen can die
     * @param health current hit points between 1 and {@link #MAX_HEALTH}
     * @param loot list of loot item identifiers, copied into an immutable list
     * @throws NullPointerException if id, name, clothing, hand, gait, loot, or any clothing or
     *                              loot element is null
     * @throws IllegalArgumentException if the name is invalid, x, y, or angle is not finite,
     *                                  health is outside 1..{@link #MAX_HEALTH}, loot holds more
     *                                  than {@link #MAX_LOOT} items, or a loot item is blank or
     *                                  contains a line break
     */
    public Citizen(UUID id, String name, boolean female, List<String> clothing, String hand,
                   float x, float y, int z, float angle, Gait gait, boolean zombieVisible,
                   boolean mortal, int health, List<String> loot) {
        this(id, name, female, clothing, hand, x, y, z, angle, gait, zombieVisible, mortal, health,
                loot, "", defaultAppearanceSeed(id));
    }

    /**
     * Creates an immutable citizen with the default {@link Gait#WALK} gait.
     *
     * @param id unique citizen identifier
     * @param name display name accepted by {@link #validName(String)}
     * @param female whether the citizen uses the female body model
     * @param clothing list of clothing identifiers, copied into an immutable list
     * @param hand item identifier held in hand, or an empty string when no item is held
     * @param x world x coordinate
     * @param y world y coordinate
     * @param z world z level
     * @param angle facing direction in radians
     * @throws NullPointerException if id, name, clothing, hand, or any clothing element is null
     * @throws IllegalArgumentException if the name is invalid or x, y, or angle is not finite
     */
    public Citizen(UUID id, String name, boolean female, List<String> clothing, String hand,
                   float x, float y, int z, float angle) {
        this(id, name, female, clothing, hand, x, y, z, angle, Gait.WALK);
    }

    /**
     * Creates an immutable citizen with default {@code zombieVisible} {@code false},
     * {@code mortal} {@code false}, health {@link #MAX_HEALTH} and empty loot.
     *
     * @param id unique citizen identifier
     * @param name display name accepted by {@link #validName(String)}
     * @param female whether the citizen uses the female body model
     * @param clothing list of clothing identifiers, copied into an immutable list
     * @param hand item identifier held in hand, or an empty string when no item is held
     * @param x world x coordinate
     * @param y world y coordinate
     * @param z world z level
     * @param angle facing direction in radians
     * @param gait movement gait of the citizen
     * @throws NullPointerException if id, name, clothing, hand, gait, or any clothing element is
     *                              null
     * @throws IllegalArgumentException if the name is invalid or x, y, or angle is not finite
     */
    public Citizen(UUID id, String name, boolean female, List<String> clothing, String hand,
                   float x, float y, int z, float angle, Gait gait) {
        this(id, name, female, clothing, hand, x, y, z, angle, gait, false);
    }

    /**
     * Creates an immutable citizen with default {@code mortal} {@code false}, health
     * {@link #MAX_HEALTH} and empty loot.
     *
     * @param id unique citizen identifier
     * @param name display name accepted by {@link #validName(String)}
     * @param female whether the citizen uses the female body model
     * @param clothing list of clothing identifiers, copied into an immutable list
     * @param hand item identifier held in hand, or an empty string when no item is held
     * @param x world x coordinate
     * @param y world y coordinate
     * @param z world z level
     * @param angle facing direction in radians
     * @param gait movement gait of the citizen
     * @param zombieVisible whether zombies can target the citizen
     * @throws NullPointerException if id, name, clothing, hand, gait, or any clothing element is
     *                              null
     * @throws IllegalArgumentException if the name is invalid or x, y, or angle is not finite
     */
    public Citizen(UUID id, String name, boolean female, List<String> clothing, String hand,
                   float x, float y, int z, float angle, Gait gait, boolean zombieVisible) {
        this(id, name, female, clothing, hand, x, y, z, angle, gait, zombieVisible,
                false, MAX_HEALTH, List.of());
    }

    /**
     * Checks whether a name is a valid citizen name.
     * <p>
     * A valid name contains 1 to 24 Unicode code points, and every character is a Unicode letter,
     * a Unicode digit, an underscore, or a hyphen.
     *
     * @param name name to validate, may be null
     * @return true if the name is valid, false otherwise
     */
    public static boolean validName(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        int length = 0;
        for (int index = 0; index < name.length(); ) {
            int codePoint = name.codePointAt(index);
            if (!Character.isLetterOrDigit(codePoint) && codePoint != '_' && codePoint != '-') {
                return false;
            }
            length++;
            if (length > MAX_NAME_LENGTH) {
                return false;
            }
            index += Character.charCount(codePoint);
        }
        return length >= MIN_NAME_LENGTH;
    }

    /**
     * Checks whether a personality identifier is a valid lowercase namespaced identifier.
     * <p>
     * A valid identifier is non-empty, at most 96 characters long, and consists of two segments
     * separated by a single colon. Each segment starts with a lowercase ASCII letter or digit and
     * continues with lowercase ASCII letters, digits, dots, underscores, or hyphens. The empty
     * string is not considered a valid explicit identifier.
     *
     * @param personalityId personality identifier to validate, may be null
     * @return true if the identifier is non-empty and valid, false otherwise
     */
    static boolean validPersonalityId(String personalityId) {
        if (personalityId == null || personalityId.isEmpty()
                || personalityId.length() > MAX_PERSONALITY_ID_LENGTH) {
            return false;
        }
        return PERSONALITY_ID_PATTERN.matcher(personalityId).matches();
    }

    /**
     * Computes the deterministic default appearance seed for a citizen identifier.
     *
     * @param id unique citizen identifier
     * @return nonnegative seed derived from the identifier hash code
     * @throws NullPointerException if id is null
     */
    static int defaultAppearanceSeed(UUID id) {
        Objects.requireNonNull(id, "id");
        return Math.floorMod(id.hashCode(), Integer.MAX_VALUE);
    }

    /**
     * Returns a copy of this citizen with the same profile, gait, visibility, mortality, health,
     * loot, personality and appearance seed at the given position and angle.
     *
     * @param x world x coordinate of the new position
     * @param y world y coordinate of the new position
     * @param z world z level of the new position
     * @param angle facing direction in radians at the new position
     * @return a new citizen with the same profile and state at the requested position
     * @throws IllegalArgumentException if x, y, or angle is not finite
     */
    public Citizen at(float x, float y, int z, float angle) {
        return new Citizen(id, name, female, clothing, hand, x, y, z, angle, gait, zombieVisible,
                mortal, health, loot, personalityId, appearanceSeed);
    }

    /**
     * Returns a copy of this citizen with the same profile, position, angle, state, personality
     * and appearance seed at the given gait.
     *
     * @param gait movement gait of the new citizen
     * @return a new citizen with the requested gait
     * @throws NullPointerException if gait is null
     */
    public Citizen withGait(Gait gait) {
        Objects.requireNonNull(gait, "gait");
        return new Citizen(id, name, female, clothing, hand, x, y, z, angle, gait, zombieVisible,
                mortal, health, loot, personalityId, appearanceSeed);
    }

    /**
     * Returns a copy of this citizen with the same profile, position, angle, gait, personality
     * and appearance seed and the requested zombie visibility. All other survival state is
     * preserved.
     *
     * @param zombieVisible whether zombies can target the new citizen
     * @return a new citizen with the requested zombie visibility
     */
    public Citizen withZombieVisible(boolean zombieVisible) {
        return new Citizen(id, name, female, clothing, hand, x, y, z, angle, gait, zombieVisible,
                mortal, health, loot, personalityId, appearanceSeed);
    }

    /**
     * Returns a copy of this citizen with the same profile, position, angle, gait, visibility,
     * health, loot, personality and appearance seed and the requested mortality flag.
     *
     * @param mortal whether the new citizen can die
     * @return a new citizen with the requested mortality flag
     */
    public Citizen withMortal(boolean mortal) {
        return new Citizen(id, name, female, clothing, hand, x, y, z, angle, gait, zombieVisible,
                mortal, health, loot, personalityId, appearanceSeed);
    }

    /**
     * Returns a copy of this citizen with the same profile, position, angle, gait, visibility,
     * mortality, loot, personality and appearance seed and the requested health.
     *
     * @param health current hit points between 1 and {@link #MAX_HEALTH}
     * @return a new citizen with the requested health
     * @throws IllegalArgumentException if health is outside 1..{@link #MAX_HEALTH}
     */
    public Citizen withHealth(int health) {
        return new Citizen(id, name, female, clothing, hand, x, y, z, angle, gait, zombieVisible,
                mortal, health, loot, personalityId, appearanceSeed);
    }

    /**
     * Returns a copy of this citizen with the same profile, position, angle, state, appearance
     * seed and clothing and the requested personality identifier.
     *
     * @param personalityId empty string to clear the explicit assignment, or a lowercase
     *                      namespaced personality identifier such as {@code citizens:default}
     * @return a new citizen with the requested personality identifier
     * @throws NullPointerException if personalityId is null
     * @throws IllegalArgumentException if personalityId is non-empty and not a valid namespaced
     *                                  identifier
     */
    public Citizen withPersonalityId(String personalityId) {
        Objects.requireNonNull(personalityId, "personalityId");
        return new Citizen(id, name, female, clothing, hand, x, y, z, angle, gait, zombieVisible,
                mortal, health, loot, personalityId, appearanceSeed);
    }

    /**
     * Returns a copy of this citizen with the same identity, position, angle, gait, state,
     * loot and personality and the requested appearance seed, clothing and held item.
     *
     * @param seed nonnegative appearance seed
     * @param clothing list of clothing identifiers, copied into an immutable list
     * @param hand item identifier held in hand, or an empty string when no item is held
     * @return a new citizen with the requested appearance seed, clothing and held item
     * @throws NullPointerException if clothing, hand, or any clothing element is null
     * @throws IllegalArgumentException if seed is negative
     */
    public Citizen withAppearance(int seed, List<String> clothing, String hand) {
        return new Citizen(id, name, female, clothing, hand, x, y, z, angle, gait, zombieVisible,
                mortal, health, loot, personalityId, seed);
    }

    /**
     * Returns the unique citizen identifier.
     *
     * @return unique identifier of this citizen
     */
    public UUID id() {
        return id;
    }

    /**
     * Returns the display name.
     *
     * @return valid display name of this citizen
     */
    public String name() {
        return name;
    }

    /**
     * Returns whether the citizen uses the female body model.
     *
     * @return true if the citizen is female, false otherwise
     */
    public boolean female() {
        return female;
    }

    /**
     * Returns the immutable clothing identifiers.
     *
     * @return immutable list of clothing identifiers
     */
    public List<String> clothing() {
        return clothing;
    }

    /**
     * Returns the held item identifier.
     *
     * @return held item identifier, or an empty string when no item is held
     */
    public String hand() {
        return hand;
    }

    /**
     * Returns the world x coordinate.
     *
     * @return world x coordinate
     */
    public float x() {
        return x;
    }

    /**
     * Returns the world y coordinate.
     *
     * @return world y coordinate
     */
    public float y() {
        return y;
    }

    /**
     * Returns the world z level.
     *
     * @return world z level
     */
    public int z() {
        return z;
    }

    /**
     * Returns the facing direction.
     *
     * @return facing direction in radians
     */
    public float angle() {
        return angle;
    }

    /**
     * Returns the movement gait.
     *
     * @return movement gait of this citizen
     */
    public Gait gait() {
        return gait;
    }

    /**
     * Returns whether zombies can target this citizen.
     *
     * @return true if the citizen is visible to zombies, false otherwise
     */
    public boolean zombieVisible() {
        return zombieVisible;
    }

    /**
     * Returns whether the citizen can die.
     *
     * @return true if the citizen is mortal, false otherwise
     */
    public boolean mortal() {
        return mortal;
    }

    /**
     * Returns the current hit points.
     *
     * @return current hit points between 1 and {@link #MAX_HEALTH}
     */
    public int health() {
        return health;
    }

    /**
     * Returns the immutable loot item identifiers.
     *
     * @return immutable list of loot item identifiers
     */
    public List<String> loot() {
        return loot;
    }

    /**
     * Returns the optional personality identifier.
     *
     * @return lowercase namespaced personality identifier, or an empty string when no explicit
     *         personality is assigned
     */
    public String personalityId() {
        return personalityId;
    }

    /**
     * Returns the appearance seed.
     *
     * @return nonnegative seed used to derive the citizen appearance
     */
    public int appearanceSeed() {
        return appearanceSeed;
    }
}
