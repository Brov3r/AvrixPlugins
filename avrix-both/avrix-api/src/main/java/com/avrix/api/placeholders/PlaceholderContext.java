package com.avrix.api.placeholders;

import zombie.characters.IsoPlayer;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable set of values available while resolving placeholders in a single call.
 * <p>
 * A context optionally carries the player the text is resolved for and a set of
 * per-call overrides. Overrides take precedence over registered resolvers,
 * including builtins, and are matched by exact, case-sensitive name.
 */
public final class PlaceholderContext {

    private static final PlaceholderContext EMPTY = new PlaceholderContext(null, Collections.emptyMap());

    private final IsoPlayer player;
    private final Map<String, String> overrides;

    private PlaceholderContext(IsoPlayer player, Map<String, String> overrides) {
        this.player = player;
        this.overrides = overrides;
    }

    /**
     * Returns the shared context without a player and without overrides.
     *
     * @return empty context
     */
    public static PlaceholderContext empty() {
        return EMPTY;
    }

    /**
     * Creates a context bound to the given player.
     *
     * @param player player the text is resolved for, or {@code null}
     * @return context bound to the player, or the shared empty context when {@code player} is {@code null}
     */
    public static PlaceholderContext of(IsoPlayer player) {
        return player == null ? EMPTY : new PlaceholderContext(player, Collections.emptyMap());
    }

    /**
     * Returns the player bound to this context.
     *
     * @return bound player, or {@code null} when the context is not bound to one
     */
    public IsoPlayer player() {
        return player;
    }

    /**
     * Returns a new context with an additional override for the current call.
     * <p>
     * The value is converted with {@link String#valueOf(Object)}, so the override
     * may shadow builtin and plugin-registered placeholders. This context is not
     * modified.
     *
     * @param name  placeholder name without percent signs
     * @param value value converted to text, or {@code null} to keep this context unchanged
     * @return new context with the override, or this context when {@code value} is {@code null}
     * @throws NullPointerException if {@code name} is {@code null}
     */
    public PlaceholderContext with(String name, Object value) {
        Objects.requireNonNull(name, "name");
        if (value == null) {
            return this;
        }
        Map<String, String> copy = new HashMap<>(overrides);
        copy.put(name, String.valueOf(value));
        return new PlaceholderContext(player, Collections.unmodifiableMap(copy));
    }

    /**
     * Returns the override stored for the given name.
     *
     * @param name placeholder name without percent signs
     * @return override text, or {@code null} when no override exists for the exact name
     */
    public String value(String name) {
        return overrides.get(name);
    }
}
