package io.github.brov3r.survivex.access;

import com.avrix.api.permissions.ExtendedRole;
import com.avrix.api.permissions.PermissionsManager;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.core.Color;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Role registry helpers shared by the {@code /role} command.
 * <p>
 * The helpers keep lookup, inheritance validation, default-role protection and value formatting
 * independent of a running server so the rules can be tested in isolation. Roles are matched by
 * name without regard to case, and missing or {@code null} entries never widen access.
 */
final class RoleGraph {

    /**
     * Vanilla role names that always count as protected system roles.
     */
    private static final Set<String> SYSTEM_ROLES = Set.of(
            "animal", "banned", "user", "priority", "observer", "gm", "overseer", "moderator", "admin");

    /**
     * Name of the plain fallback role that may be used for resets and as an inheritable parent.
     */
    static final String USER_ROLE = "user";

    /**
     * Maximum length accepted by the vanilla {@link Role} name setter.
     */
    static final int MAX_NAME_LENGTH = 64;

    /**
     * Lower and upper bound of a single color channel.
     */
    private static final int MAX_CHANNEL = 255;

    /**
     * Number of seconds in one week, day, hour and minute used by {@link #describeDuration(Duration)}.
     */
    private static final long SECONDS_PER_WEEK = 604800L;
    private static final long SECONDS_PER_DAY = 86400L;
    private static final long SECONDS_PER_HOUR = 3600L;
    private static final long SECONDS_PER_MINUTE = 60L;

    /**
     * Prevents instantiation of the utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private RoleGraph() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Finds a registered role by name without regard to case.
     *
     * @param roles registered roles, may be {@code null}
     * @param name  role name to resolve, may be {@code null}
     * @return the matching role, or {@code null} when the name is blank or no role matches
     */
    static Role find(Collection<? extends Role> roles, String name) {
        String key = key(name);
        if (roles == null || key == null) {
            return null;
        }
        for (Role role : roles) {
            if (role != null && key.equals(key(role.getName()))) {
                return role;
            }
        }
        return null;
    }

    /**
     * Collects the server default roles installed by vanilla and by YAML.
     *
     * @return immutable list of the nine default role references, without duplicates
     */
    static List<Role> defaultRoles() {
        List<Role> defaults = new ArrayList<>();
        addDefault(defaults, Roles.getDefaultForBanned());
        addDefault(defaults, Roles.getDefaultForNewUser());
        addDefault(defaults, Roles.getDefaultForUser());
        addDefault(defaults, Roles.getDefaultForPriorityUser());
        addDefault(defaults, Roles.getDefaultForObserver());
        addDefault(defaults, Roles.getDefaultForGM());
        addDefaultsForExtendedSlots(defaults);
        return List.copyOf(defaults);
    }

    /**
     * Adds the defaults of the remaining vanilla slots.
     *
     * @param defaults mutable list of collected defaults
     */
    private static void addDefaultsForExtendedSlots(List<Role> defaults) {
        addDefault(defaults, Roles.getDefaultForOverseer());
        addDefault(defaults, Roles.getDefaultForModerator());
        addDefault(defaults, Roles.getDefaultForAdmin());
    }

    /**
     * Checks whether a name belongs to a protected vanilla system role.
     *
     * @param name role name, may be {@code null}
     * @return {@code true} for names such as {@code admin}, {@code banned} or {@code animal}
     */
    static boolean isSystemRole(String name) {
        String key = key(name);
        return key != null && SYSTEM_ROLES.contains(key);
    }

    /**
     * Checks whether the role is one of the supplied default role references.
     *
     * @param role     role to check, may be {@code null}
     * @param defaults default role references, may be {@code null}
     * @return {@code true} when the role is a default role by identity
     */
    static boolean isDefaultRole(Role role, Collection<? extends Role> defaults) {
        if (role == null || defaults == null) {
            return false;
        }
        for (Role candidate : defaults) {
            if (candidate == role) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether player senders may edit or inherit from a role.
     * <p>
     * System names, immutable and read-only roles, default roles and plain vanilla roles are not
     * writable. The predicate protects role mutations and parent selection for players only;
     * console and RCON senders rely on the real Avrix immutability checks instead.
     *
     * @param role     role to check, may be {@code null}
     * @param defaults default role references, may be {@code null}
     * @return {@code true} only for an editable custom extended role that is not a default
     */
    static boolean isWritableCustom(Role role, Collection<? extends Role> defaults) {
        return role instanceof ExtendedRole
                && !role.isReadOnly()
                && !PermissionsManager.isImmutableRole(role.getName())
                && !SYSTEM_ROLES.contains(key(role.getName()))
                && !isDefaultRole(role, defaults);
    }

    /**
     * Checks whether a role may be inherited as a parent role.
     * <p>
     * Only the plain {@code user} role and writable custom roles are accepted. Protected system
     * roles, immutable roles and the privileged server default slots are rejected, so a custom role
     * cannot gain inheritance from {@code admin} or another elevated system role.
     *
     * @param parent   candidate parent role, may be {@code null}
     * @param defaults default role references, may be {@code null}
     * @return {@code true} when the role may be added as a parent
     */
    static boolean isUsableParent(Role parent, Collection<? extends Role> defaults) {
        if (parent == null) {
            return false;
        }
        String name = key(parent.getName());
        if (name == null) {
            return false;
        }
        return USER_ROLE.equals(name) || isWritableCustom(parent, defaults);
    }

    /**
     * Lists the roles that directly inherit from the requested role.
     *
     * @param roleName role name to inspect
     * @param roles    registered roles, may be {@code null}
     * @return immutable names of referencing roles in registry order, excluding the role itself
     */
    static List<String> referrers(String roleName, Collection<? extends Role> roles) {
        String key = key(roleName);
        List<String> referrers = new ArrayList<>();
        if (roles == null || key == null) {
            return List.of();
        }
        for (Role role : roles) {
            if (role == null || key.equals(key(role.getName())) || !(role instanceof ExtendedRole extended)) {
                continue;
            }
            for (String parent : extended.getParents()) {
                if (key.equals(key(parent))) {
                    referrers.add(role.getName());
                    break;
                }
            }
        }
        return List.copyOf(referrers);
    }

    /**
     * Checks whether making {@code parent} a parent of {@code child} would create a cycle.
     * <p>
     * The check walks the complete parent tree of the requested parent, so indirect cycles through
     * several intermediate roles are rejected as well as direct and self references.
     *
     * @param child  role that would receive the new parent
     * @param parent role that would become the parent
     * @param roles  registered roles used to resolve parent names
     * @return {@code true} when the assignment must be rejected
     */
    static boolean createsCycle(Role child, Role parent, Collection<? extends Role> roles) {
        String childKey = child == null ? null : key(child.getName());
        if (childKey == null || parent == null || key(parent.getName()) == null) {
            return true;
        }

        Deque<Role> pending = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        pending.add(parent);
        while (!pending.isEmpty()) {
            Role current = pending.removeFirst();
            String currentKey = key(current.getName());
            if (currentKey == null || !visited.add(currentKey)) {
                continue;
            }
            if (childKey.equals(currentKey)) {
                return true;
            }
            if (!(current instanceof ExtendedRole extended)) {
                continue;
            }
            for (String parentName : extended.getParents()) {
                Role resolved = find(roles, parentName);
                if (resolved != null) {
                    pending.addLast(resolved);
                }
            }
        }
        return false;
    }

    /**
     * Checks whether a role name is acceptable for the vanilla name limit.
     *
     * @param name candidate role name
     * @return {@code true} when the name is nonblank, short enough and free of control characters
     */
    static boolean isValidRoleName(String name) {
        if (name == null || name.isBlank() || name.length() > MAX_NAME_LENGTH) {
            return false;
        }
        for (int index = 0; index < name.length(); index++) {
            if (Character.isISOControl(name.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks whether a permission node may be granted to or revoked from a role.
     * <p>
     * Blank nodes, a lone negation marker and nodes containing whitespace are rejected. A leading
     * {@code -} negation and {@code *} wildcards are accepted.
     *
     * @param node permission node, may be {@code null}
     * @return {@code true} when the node has a usable positive or negated pattern
     */
    static boolean isValidPermissionNode(String node) {
        if (node == null || node.isEmpty()) {
            return false;
        }
        for (int index = 0; index < node.length(); index++) {
            if (Character.isWhitespace(node.charAt(index))) {
                return false;
            }
        }
        String pattern = node.startsWith("-") ? node.substring(1) : node;
        return !pattern.isEmpty() && !pattern.startsWith("-");
    }

    /**
     * Formats a color as the {@code R,G,B,A} text used by {@code permissions.yml}.
     *
     * @param color color to format, may be {@code null}
     * @return channel text between 0 and 255, or {@code 255,255,255,255} for a missing color
     */
    static String formatColor(Color color) {
        if (color == null) {
            return "255,255,255,255";
        }
        return channel(color.r) + "," + channel(color.g) + "," + channel(color.b) + "," + channel(color.a);
    }

    /**
     * Parses an {@code R,G,B} or {@code R,G,B,A} color definition.
     *
     * @param value color text, may be {@code null}
     * @return parsed color, or empty when the text is not three or four channels in the 0-255 range
     */
    static Optional<Color> parseColor(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String[] parts = value.strip().split(",", -1);
        if (parts.length != 3 && parts.length != 4) {
            return Optional.empty();
        }
        int[] channels = new int[parts.length];
        for (int index = 0; index < parts.length; index++) {
            int channel = parseChannel(parts[index]);
            if (channel < 0) {
                return Optional.empty();
            }
            channels[index] = channel;
        }
        return Optional.of(channels.length == 4
                ? new Color(channels[0], channels[1], channels[2], channels[3])
                : new Color(channels[0], channels[1], channels[2]));
    }

    /**
     * Describes a duration with its largest whole unit.
     *
     * @param duration duration to describe, may be {@code null}
     * @return compact text such as {@code 2w}, {@code 3d}, {@code 2h}, {@code 90m} or {@code 45s}
     */
    static String describeDuration(Duration duration) {
        long seconds = duration == null ? 0L : duration.getSeconds();
        if (seconds <= 0L) {
            return "0s";
        }
        if (seconds % SECONDS_PER_WEEK == 0L) {
            return seconds / SECONDS_PER_WEEK + "w";
        }
        if (seconds % SECONDS_PER_DAY == 0L) {
            return seconds / SECONDS_PER_DAY + "d";
        }
        if (seconds % SECONDS_PER_HOUR == 0L) {
            return seconds / SECONDS_PER_HOUR + "h";
        }
        if (seconds % SECONDS_PER_MINUTE == 0L) {
            return seconds / SECONDS_PER_MINUTE + "m";
        }
        return seconds + "s";
    }

    /**
     * Parses one color channel from its decimal text.
     *
     * @param text channel text
     * @return parsed channel, or {@code -1} when it is not an integer in the accepted range
     */
    private static int parseChannel(String text) {
        try {
            int value = Integer.parseInt(text.strip());
            return value < 0 || value > MAX_CHANNEL ? -1 : value;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    /**
     * Converts a float channel into the round-trip integer channel.
     *
     * @param value float channel between 0 and 1
     * @return integer channel between 0 and 255
     */
    private static int channel(float value) {
        float clamped = Math.max(0.0f, Math.min(1.0f, value));
        return Math.round(clamped * MAX_CHANNEL);
    }

    /**
     * Builds a case-insensitive key from a role name.
     *
     * @param name role name, may be {@code null}
     * @return lowercase stripped name, or {@code null} when the name is blank
     */
    private static String key(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return name.strip().toLowerCase(Locale.ROOT);
    }

    /**
     * Adds a non-null default reference when it is not present yet.
     *
     * @param defaults mutable list of collected defaults
     * @param role     candidate default role
     */
    private static void addDefault(List<Role> defaults, Role role) {
        if (role != null && !isDefaultRole(role, defaults)) {
            defaults.add(role);
        }
    }
}
