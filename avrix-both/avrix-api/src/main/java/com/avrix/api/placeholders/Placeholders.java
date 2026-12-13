package com.avrix.api.placeholders;

import com.avrix.api.utils.PlayerLookupUtils;
import com.avrix.plugins.PluginData;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * Registry of named text placeholders and entry point for template compilation.
 * <p>
 * Placeholders are referenced in text as {@code %name%}, where {@code name} matches
 * {@code [A-Za-z_][A-Za-z0-9_]*}. Registration is serialized, while resolution
 * reads an immutable snapshot without locking. Every plugin registration belongs
 * to the {@link PluginData} owner that registered it and is removed by identity.
 * <p>
 * Builtin placeholders are grouped by domain and resolved lazily, when a template is rendered:
 * player placeholders ({@code PlayerPlaceholders}, for example {@code player_name}), world
 * placeholders ({@code WorldPlaceholders}, covering the server name and player limit, the world
 * name, the game time and date, and the weather) and {@code server_online} with the current
 * player count. Player and world resolvers read live game objects, so templates that use them
 * must be rendered on the game thread.
 */
public final class Placeholders {

    private static final ReentrantLock LOCK = new ReentrantLock();
    private static final Map<String, Function<PlaceholderContext, String>> BUILTINS = createBuiltins();
    private static final Map<String, Registration> REGISTRATIONS = new HashMap<>();
    private static volatile Map<String, Function<PlaceholderContext, String>> resolvers = BUILTINS;

    private Placeholders() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers a plugin placeholder.
     * <p>
     * Names are case-sensitive and follow {@code [A-Za-z_][A-Za-z0-9_]*}; percent
     * signs are not part of the name. Duplicate names, including builtin names,
     * are rejected.
     *
     * @param owner    plugin that owns the registration and may remove it
     * @param name     placeholder name without percent signs
     * @param resolver function producing the replacement text, or returning
     *                 {@code null} to leave the placeholder unresolved
     * @throws NullPointerException     if {@code owner}, {@code name} or {@code resolver} is {@code null}
     * @throws IllegalArgumentException if the name does not match the allowed pattern
     * @throws IllegalStateException    if the name is already registered, including builtins
     */
    public static void register(PluginData owner, String name, Function<PlaceholderContext, String> resolver) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(resolver, "resolver");
        requireValidName(name);
        LOCK.lock();
        try {
            if (resolvers.containsKey(name)) {
                throw new IllegalStateException("Placeholder '%" + name + "%' is already registered");
            }
            REGISTRATIONS.put(name, new Registration(owner, resolver));
            publishSnapshot();
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * Removes a placeholder registered by the given owner.
     *
     * @param owner plugin that registered the placeholder
     * @param name  placeholder name without percent signs
     * @return {@code true} when the registration existed and belonged to the owner; {@code false} otherwise
     * @throws NullPointerException if {@code owner} or {@code name} is {@code null}
     */
    public static boolean unregister(PluginData owner, String name) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(name, "name");
        LOCK.lock();
        try {
            Registration registration = REGISTRATIONS.get(name);
            if (registration == null || registration.owner() != owner) {
                return false;
            }
            REGISTRATIONS.remove(name);
            publishSnapshot();
            return true;
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * Removes all placeholders registered by the given owner.
     *
     * @param owner plugin whose registrations are removed
     * @return number of removed registrations
     * @throws NullPointerException if {@code owner} is {@code null}
     */
    public static int unregisterAll(PluginData owner) {
        Objects.requireNonNull(owner, "owner");
        LOCK.lock();
        try {
            int sizeBefore = REGISTRATIONS.size();
            REGISTRATIONS.values().removeIf(registration -> registration.owner() == owner);
            int removed = sizeBefore - REGISTRATIONS.size();
            if (removed > 0) {
                publishSnapshot();
            }
            return removed;
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * Removes every plugin registration and restores the builtin placeholders only.
     */
    public static void shutdown() {
        LOCK.lock();
        try {
            boolean hadRegistrations = !REGISTRATIONS.isEmpty();
            REGISTRATIONS.clear();
            if (hadRegistrations) {
                publishSnapshot();
            }
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * Compiles a text template that resolves {@code %name%} placeholders.
     *
     * @param text template text
     * @return compiled template
     * @throws NullPointerException if {@code text} is {@code null}
     */
    public static PlaceholderTemplate compile(String text) {
        return new PlaceholderTemplate(text);
    }

    /**
     * Resolves placeholders in the given text for a single call.
     *
     * @param text    template text
     * @param context values and player available to resolvers
     * @param args    positional arguments supplied to
     *                {@link PlaceholderTemplate#resolve(PlaceholderContext, Object...)}
     * @return resolved text
     * @throws NullPointerException if {@code text} or {@code context} is {@code null}
     */
    public static String resolve(String text, PlaceholderContext context, Object... args) {
        return compile(text).resolve(context, args);
    }

    /**
     * Returns the current immutable snapshot of named resolvers, including builtins.
     *
     * @return snapshot read by resolvers without locking
     */
    static Map<String, Function<PlaceholderContext, String>> snapshot() {
        return resolvers;
    }

    /**
     * Checks whether the character may start a placeholder name.
     *
     * @param c character to check
     * @return {@code true} for an ASCII letter or underscore
     */
    static boolean isNameStart(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '_';
    }

    /**
     * Checks whether the character may continue a placeholder name.
     *
     * @param c character to check
     * @return {@code true} for an ASCII letter, digit or underscore
     */
    static boolean isNamePart(char c) {
        return isNameStart(c) || (c >= '0' && c <= '9');
    }

    private static void requireValidName(String name) {
        Objects.requireNonNull(name, "name");
        if (name.isEmpty() || !isNameStart(name.charAt(0))) {
            throw new IllegalArgumentException("Invalid placeholder name: '" + name + "'");
        }
        for (int i = 1; i < name.length(); i++) {
            if (!isNamePart(name.charAt(i))) {
                throw new IllegalArgumentException("Invalid placeholder name: '" + name + "'");
            }
        }
    }

    private static void publishSnapshot() {
        Map<String, Function<PlaceholderContext, String>> updated = new HashMap<>(BUILTINS);
        REGISTRATIONS.forEach((name, registration) -> updated.put(name, registration.resolver()));
        resolvers = Collections.unmodifiableMap(updated);
    }

    private static Map<String, Function<PlaceholderContext, String>> createBuiltins() {
        Map<String, Function<PlaceholderContext, String>> builtins = new LinkedHashMap<>();
        PlayerPlaceholders.addTo(builtins);
        WorldPlaceholders.addTo(builtins);
        builtins.put("server_online", context -> Integer.toString(PlayerLookupUtils.getOnlinePlayerCount()));
        return Collections.unmodifiableMap(builtins);
    }

    private record Registration(PluginData owner, Function<PlaceholderContext, String> resolver) {
    }
}
