package io.github.brov3r.citizens.api;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable dialogue page shown to a player.
 * <p>
 * A page either displays options, requests free-form input for a next action identifier, or is a
 * terminal message with neither options nor input. Options and input cannot be combined.
 *
 * @param text non-null message text displayed on the page
 * @param options immutable list of selectable options, empty when input or terminal
 * @param input next action identifier for free-form input, empty when none
 */
public record DialoguePage(String text, List<DialogueOption> options, String input) {

    private static final int MAX_OPTIONS = 9;

    /**
     * Creates a validated immutable dialogue page.
     *
     * @param text non-null message text displayed on the page
     * @param options list of selectable options, copied into an immutable list
     * @param input next action identifier for free-form input, or an empty string when none
     * @throws NullPointerException if text, options, input, or any option is null
     * @throws IllegalArgumentException if more than nine options are given, option keys are not
     *                                  unique, input and options are both present, or input is
     *                                  non-empty and blank
     */
    public DialoguePage {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(input, "input");
        List<DialogueOption> copied = List.copyOf(options);
        if (copied.size() > MAX_OPTIONS) {
            throw new IllegalArgumentException(
                    "Dialogue page must contain at most " + MAX_OPTIONS + " options: " + copied.size());
        }
        if (!input.isEmpty() && !copied.isEmpty()) {
            throw new IllegalArgumentException(
                    "Dialogue page cannot contain both options and free-form input");
        }
        if (!input.isEmpty() && input.isBlank()) {
            throw new IllegalArgumentException("Dialogue page input action must not be blank");
        }
        Set<String> keys = new HashSet<>();
        for (DialogueOption option : copied) {
            if (!keys.add(option.key())) {
                throw new IllegalArgumentException("Duplicate dialogue option key: " + option.key());
            }
        }
        options = copied;
    }

    /**
     * Creates a dialogue page that displays a list of selectable options.
     *
     * @param text non-null message text displayed on the page
     * @param options list of selectable options, copied into an immutable list
     * @return dialogue page with the given options
     * @throws NullPointerException if text, options, or any option is null
     * @throws IllegalArgumentException if more than nine options are given or option keys are not
     *                                  unique
     */
    public static DialoguePage withOptions(String text, List<DialogueOption> options) {
        return new DialoguePage(text, options, "");
    }

    /**
     * Creates a terminal dialogue page that displays only a message.
     *
     * @param text non-null message text displayed on the page
     * @return terminal dialogue page with no options and no input
     * @throws NullPointerException if text is null
     */
    public static DialoguePage terminal(String text) {
        return new DialoguePage(text, List.of(), "");
    }
}
