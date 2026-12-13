package io.github.brov3r.survivex.travel;

import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Resolves how many homes a player may store.
 * <p>
 * The default limit applies to everyone. A player receives the highest configured limit whose
 * permission node is granted, so a broad grant can never lower a more specific one. Limits are
 * bounded to {@code 1..64}, which keeps a malformed configuration harmless.
 */
final class HomeLimits {

    /**
     * Default number of homes used when the configuration does not override it.
     */
    static final int DEFAULT_LIMIT = 1;

    private static final int MAX_LIMIT = 64;

    private final int defaultLimit;
    private final Map<String, Integer> permissionLimits;

    private HomeLimits(int defaultLimit, Map<String, Integer> permissionLimits) {
        this.defaultLimit = defaultLimit;
        this.permissionLimits = Map.copyOf(permissionLimits);
    }

    /**
     * Loads the limit settings and fills missing values in the travel section.
     *
     * @param root raw plugin configuration root
     * @return immutable limit configuration
     * @throws NullPointerException if {@code root} is {@code null}
     */
    static HomeLimits load(CommentedConfigurationNode root) {
        Objects.requireNonNull(root, "Root node cannot be null");
        CommentedConfigurationNode section = root.node("travel", "homes");

        CommentedConfigurationNode defaults = section.node("default-limit");
        if (defaults.virtual()) {
            defaults.raw(DEFAULT_LIMIT);
        }
        int base = limit(defaults);

        CommentedConfigurationNode limits = section.node("permission-limits");
        if (limits.virtual()) {
            limits.raw(new LinkedHashMap<>());
        }
        Map<String, Integer> parsed = new LinkedHashMap<>();
        if (limits.isMap()) {
            for (Map.Entry<Object, CommentedConfigurationNode> entry : limits.childrenMap().entrySet()) {
                String permission = String.valueOf(entry.getKey()).strip();
                Object raw = entry.getValue().raw();
                if (permission.isEmpty() || !(raw instanceof Number number)) {
                    continue;
                }
                parsed.put(permission, clamp(number.longValue()));
            }
        }
        return new HomeLimits(base, parsed);
    }

    /**
     * Returns the limit of a player.
     *
     * @param granted permission check applied to every configured permission node
     * @return highest granted limit, or the default when no configured node is granted
     * @throws NullPointerException if {@code granted} is {@code null}
     */
    int resolve(Predicate<String> granted) {
        Objects.requireNonNull(granted, "Permission check cannot be null");
        int limit = defaultLimit;
        for (Map.Entry<String, Integer> entry : permissionLimits.entrySet()) {
            if (entry.getValue() > limit && granted.test(entry.getKey())) {
                limit = entry.getValue();
            }
        }
        return limit;
    }

    private static int limit(CommentedConfigurationNode node) {
        Object raw = node.raw();
        if (raw instanceof Number number) {
            return clamp(number.longValue());
        }
        return clamp(node.getInt(DEFAULT_LIMIT));
    }

    private static int clamp(long value) {
        return (int) Math.max(1L, Math.min(MAX_LIMIT, value));
    }
}
