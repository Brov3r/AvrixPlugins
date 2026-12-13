package io.github.brov3r.survivex.command;

/**
 * Removes SurviveX hex color wrappers from rendered messages so console text can be compared.
 */
public final class PlainMessages {

    private static final String COLOR_TAG = "<color:#[0-9A-Fa-f]{6}>|</color>";

    /**
     * Prevents instantiation of the static test helper.
     *
     * @throws UnsupportedOperationException always
     */
    private PlainMessages() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Removes only {@code <color:#RRGGBB>} and {@code </color>} tags from a rendered message.
     *
     * @param template rendered message that may contain hex color wrappers
     * @return the same message without SurviveX hex color tags, with every other tag preserved
     */
    public static String plain(String template) {
        return template.replaceAll(COLOR_TAG, "");
    }
}
