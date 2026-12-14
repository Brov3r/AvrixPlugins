package io.github.brov3r.citizens.api;

import java.util.List;
import java.util.Objects;

/**
 * Immutable selectable option displayed on a dialogue page.
 *
 * @param label non-blank text shown to the player
 * @param key opaque non-blank key reported back to the dialogue provider when selected
 * @param aliases immutable list of approximate phrase aliases matched against player input
 * @param exactOnly whether the option requires a numeric confirmation input instead of a phrase
 */
public record DialogueOption(String label, String key, List<String> aliases, boolean exactOnly) {

    private static final int MAX_ALIASES = 32;

    /**
     * Creates a validated dialogue option.
     *
     * @param label non-blank text shown to the player
     * @param key opaque non-blank key reported back to the dialogue provider
     * @param aliases list of approximate phrase aliases, copied into an immutable list
     * @param exactOnly whether the option requires a numeric confirmation input
     * @throws NullPointerException if label, key, aliases, or any alias is null
     * @throws IllegalArgumentException if label or key is blank, more than 32 aliases are given,
     *                                  or any alias is blank
     */
    public DialogueOption {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(aliases, "aliases");
        if (label.isBlank()) {
            throw new IllegalArgumentException("Dialogue option label must not be blank");
        }
        if (key.isBlank()) {
            throw new IllegalArgumentException("Dialogue option key must not be blank");
        }
        List<String> copied = List.copyOf(aliases);
        if (copied.size() > MAX_ALIASES) {
            throw new IllegalArgumentException(
                    "Dialogue option must contain at most " + MAX_ALIASES + " aliases: "
                            + copied.size());
        }
        for (String alias : copied) {
            if (alias.isBlank()) {
                throw new IllegalArgumentException(
                        "Dialogue option alias must not be blank: '" + alias + "'");
            }
        }
        aliases = copied;
    }

    /**
     * Creates a dialogue option without aliases that does not require a numeric confirmation.
     *
     * @param label non-blank text shown to the player
     * @param key opaque non-blank key reported back to the dialogue provider
     * @throws NullPointerException if label or key is null
     * @throws IllegalArgumentException if label or key is blank
     */
    public DialogueOption(String label, String key) {
        this(label, key, List.of(), false);
    }

    /**
     * Creates a dialogue option with approximate phrase aliases that does not require a numeric
     * confirmation.
     *
     * @param label non-blank text shown to the player
     * @param key opaque non-blank key reported back to the dialogue provider
     * @param aliases list of approximate phrase aliases, copied into an immutable list
     * @throws NullPointerException if label, key, aliases, or any alias is null
     * @throws IllegalArgumentException if label or key is blank, more than 32 aliases are given,
     *                                  or any alias is blank
     */
    public DialogueOption(String label, String key, List<String> aliases) {
        this(label, key, aliases, false);
    }
}
