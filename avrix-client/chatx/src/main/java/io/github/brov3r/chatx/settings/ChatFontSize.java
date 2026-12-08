package io.github.brov3r.chatx.settings;

import io.github.brov3r.chatx.i18n.ChatLocale;

import java.util.Locale;

/**
 * Chat text sizes selectable in the settings panel.
 */
public enum ChatFontSize {
    /** Small UI font. */
    SMALL(16),
    /** Medium UI font. */
    MEDIUM(20),
    /** Large UI font. */
    LARGE(24);

    private final float pixels;

    ChatFontSize(float pixels) {
        this.pixels = pixels;
    }

    /**
     * Returns the localized label shown in the segmented button.
     *
     * @return display label
     */
    public String label() {
        return ChatLocale.tr("font." + name().toLowerCase(Locale.ROOT));
    }

    /**
     * Returns the font size in logical UI units.
     *
     * @return pixel size
     */
    public float pixels() {
        return pixels;
    }
}
