package io.github.brov3r.citizens.network;

import org.spongepowered.configurate.ConfigurationNode;

import java.util.Objects;

/**
 * Resolves and formats network-facing citizen names.
 */
public final class CitizenNames {

    /**
     * Default prefix used when no valid configured prefix is available.
     */
    public static final String DEFAULT_PREFIX = "NPC_";
    private static final int MAX_PREFIX_CODE_POINTS = 24;
    private static final String APPEARANCE_NODE = "appearance";
    private static final String NAME_PREFIX_NODE = "namePrefix";

    private CitizenNames() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Reads the configured network name prefix from {@code appearance.namePrefix}.
     *
     * <p>The prefix is returned unchanged, including an empty value, Unicode characters and
     * surrounding spaces. A missing, non-string, overlong, control-character or markup-bearing
     * value falls back to {@link #DEFAULT_PREFIX}.</p>
     *
     * @param root configuration root, may be null
     * @return configured prefix, an empty string when disabled, or the default prefix
     */
    public static String prefix(ConfigurationNode root) {
        if (root == null || !root.isMap()) {
            return DEFAULT_PREFIX;
        }
        ConfigurationNode appearance = root.node(APPEARANCE_NODE);
        if (!appearance.isMap()) {
            return DEFAULT_PREFIX;
        }
        Object raw = appearance.node(NAME_PREFIX_NODE).raw();
        if (!(raw instanceof String value) || !validPrefix(value)) {
            return DEFAULT_PREFIX;
        }
        return value;
    }

    /**
     * Formats the network username and display name of a citizen from a prefix and logical name.
     *
     * @param prefix configured prefix, or null to use the default prefix
     * @param name logical citizen name
     * @return formatted username and display name
     * @throws NullPointerException if name is null
     */
    public static String format(String prefix, String name) {
        Objects.requireNonNull(name, "name");
        return (prefix == null ? DEFAULT_PREFIX : prefix) + name;
    }

    /**
     * Checks whether a citizen username matches an online player username ignoring case.
     *
     * <p>Null values never match.</p>
     *
     * @param username formatted citizen username to check
     * @param online online player username to compare against
     * @return true if both are non-null and equal ignoring case, false otherwise
     */
    public static boolean matchesUsername(String username, String online) {
        return username != null && online != null && username.equalsIgnoreCase(online);
    }

    private static boolean validPrefix(String value) {
        int length = 0;
        for (int index = 0; index < value.length(); ) {
            int codePoint = value.codePointAt(index);
            if (Character.isISOControl(codePoint) || codePoint == '<' || codePoint == '>'
                    || (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)) {
                return false;
            }
            length++;
            if (length > MAX_PREFIX_CODE_POINTS) {
                return false;
            }
            index += Character.charCount(codePoint);
        }
        return true;
    }
}
