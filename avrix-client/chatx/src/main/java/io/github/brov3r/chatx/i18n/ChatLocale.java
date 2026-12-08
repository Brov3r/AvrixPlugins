package io.github.brov3r.chatx.i18n;

import com.avrix.api.localization.PluginTranslations;
import zombie.core.Translator;

/**
 * Looks up ChatX interface strings in the game's active UI catalog.
 */
public final class ChatLocale {

    /**
     * Prevents instantiation of the localization utility.
     *
     * @throws UnsupportedOperationException always
     */
    private ChatLocale() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated.");
    }

    /**
     * Resolves a ChatX translation key for the active game language.
     *
     * @param key catalog key without the plugin prefix
     * @return localized text, or the prefixed key when no translation exists
     */
    public static String tr(String key) {
        return Translator.getText(PluginTranslations.key("chatx", key));
    }
}
