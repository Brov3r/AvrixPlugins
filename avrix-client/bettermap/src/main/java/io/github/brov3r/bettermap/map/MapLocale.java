package io.github.brov3r.bettermap.map;

import com.avrix.api.localization.PluginTranslations;
import zombie.core.Translator;

/**
 * Resolves BetterMap UI strings in the active game language.
 */
final class MapLocale {
    private MapLocale() {
        throw new UnsupportedOperationException("MapLocale is a utility class and cannot be instantiated.");
    }

    static String tr(String key, Object... args) {
        return Translator.getText(PluginTranslations.key("bettermap", key), args);
    }
}
