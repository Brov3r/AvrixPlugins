package com.avrix.api.localization;

import com.avrix.plugins.PluginData;
import org.json.JSONException;
import org.json.JSONObject;
import zombie.core.Translator;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Registers plugin messages for native Java and Lua text lookup on the local game instance.
 * Register resources on the game thread. Each UTF-8 JSON object maps local keys to strings
 * using Project Zomboid placeholders ({@code %1} through {@code %9}, and {@code %%}).
 */
public final class PluginTranslations {
    private static final Map<String, Map<String, String>> CATALOGS = new HashMap<>();
    private static final Pattern FORMAT_TOKEN = Pattern.compile("%%|%([1-9])");
    private static final Pattern LANGUAGE_FILE = Pattern.compile("lang/([^/]+)\\.json");
    private static List<String> activeLanguages = List.of();
    private final String pluginId;

    private PluginTranslations(String pluginId) {
        this.pluginId = pluginId;
    }

    /**
     * Registers all {@code lang/<language>.json} resources from this plugin's JAR on the game thread.
     * Previously registered catalogs for this plugin are replaced.
     * No catalog is registered if any of the resources fails to load.
     *
     * @param data plugin data supplied to the entrypoint
     * @return access to this plugin's messages by local key
     * @throws IllegalArgumentException if the plugin identifier is invalid
     * @throws UncheckedIOException if the archive is unavailable, has no catalogs, or contains invalid catalogs
     */
    public static PluginTranslations load(PluginData data) {
        String pluginId = data.id();
        String prefix = prefix(pluginId);
        Map<String, Map<String, String>> catalogs = new HashMap<>();
        try {
            File file = data.getPluginFile().orElseThrow(() -> new IOException("Missing plugin archive"));
            try (JarFile jar = new JarFile(file)) {
                var entries = jar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    Matcher match = LANGUAGE_FILE.matcher(entry.getName());
                    if (match.matches()) {
                        String language = match.group(1).toUpperCase(Locale.ROOT);
                        if (language.isBlank() || catalogs.containsKey(language)) {
                            throw new IOException("Blank or duplicate language in " + entry.getName());
                        }
                        try (InputStream stream = jar.getInputStream(entry)) {
                            catalogs.put(language, readCatalog(prefix, stream, entry.getName()));
                        }
                    }
                }
            }
            if (catalogs.isEmpty()) {
                throw new IOException("No lang/<language>.json resources in " + file);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot load translations for " + pluginId + ": " + ex.getMessage(), ex);
        }
        replaceCatalogs(pluginId, catalogs, true);
        return new PluginTranslations(pluginId);
    }

    /**
     * Registers all {@code <language>.json} files from a custom directory on the game thread.
     * Previously registered catalogs for this plugin are replaced.
     * <p>
     * The directory is not scanned recursively. Non-JSON files and nested directories are ignored.
     * All catalogs are validated before any of them is registered, so an invalid file does not
     * publish a partial set.
     *
     * @param data      plugin data supplied to the entrypoint
     * @param directory directory containing language catalogs, such as a plugin data directory
     * @return access to this plugin's messages by local key
     * @throws IllegalArgumentException if the plugin identifier is invalid
     * @throws UncheckedIOException if the directory is missing, contains no catalogs, or contains invalid catalogs
     */
    public static PluginTranslations load(PluginData data, Path directory) {
        String pluginId = data.id();
        try {
            replaceDirectory(pluginId, directory);
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot load translations for " + pluginId + ": " + ex.getMessage(), ex);
        }
        return new PluginTranslations(pluginId);
    }

    /**
     * Registers every {@code <language>.json} file from a directory without recursing into subdirectories.
     * Existing messages for the same keys are replaced.
     * <p>
     * All catalogs are validated before any of them is registered, so an invalid file does not
     * publish a partial set.
     *
     * @param pluginId plugin identifier used to qualify the resource's keys
     * @param directory directory containing language catalogs
     * @throws IOException if the directory is missing, contains no catalogs, or contains invalid catalogs
     * @throws IllegalArgumentException if the plugin identifier is invalid
     */
    public static void registerDirectory(String pluginId, Path directory) throws IOException {
        registerCatalogs(readDirectory(pluginId, directory));
    }

    /**
     * Replaces the catalog for one language with the contents of a JSON resource.
     * Previous messages of this plugin for that language are removed.
     * <p>
     * The resource is parsed before any existing catalog is removed, so an invalid resource
     * leaves the previous translations intact.
     *
     * @param pluginId plugin identifier used to qualify the resource's keys
     * @param language game language name, such as EN or RU
     * @param resource URL of a JSON file
     * @throws IOException if the resource cannot be read or contains invalid translations
     * @throws IllegalArgumentException if the plugin identifier or language is invalid
     */
    public static void replace(String pluginId, String language, URL resource) throws IOException {
        String prefix = prefix(pluginId);
        String normalizedLanguage = normalizeLanguage(language);
        if (resource == null) {
            throw new IOException("Missing translation resource for " + pluginId + ": " + language);
        }
        Map<String, String> entries;
        try (InputStream stream = resource.openStream()) {
            entries = readCatalog(prefix, stream, resource.toString());
        }
        replaceCatalogs(pluginId, Map.of(normalizedLanguage, entries), false);
    }

    /**
     * Replaces all translations of this plugin with every {@code <language>.json} file from a directory.
     * Catalogs for languages that are not present in the directory are removed.
     * <p>
     * All catalogs are validated before any existing catalog is removed, so an invalid directory
     * leaves the previous translations intact.
     *
     * @param pluginId plugin identifier used to qualify the resource's keys
     * @param directory directory containing language catalogs
     * @throws IOException if the directory is missing, contains no catalogs, or contains invalid catalogs
     * @throws IllegalArgumentException if the plugin identifier is invalid
     */
    public static void replaceDirectory(String pluginId, Path directory) throws IOException {
        replaceCatalogs(pluginId, readDirectory(pluginId, directory), true);
    }

    /**
     * Replaces one message of this plugin for one language.
     * <p>
     * Only the specified key is changed. Other keys and other plugins are untouched.
     * The value uses the same placeholder syntax as JSON catalogs.
     *
     * @param pluginId plugin identifier used to qualify the key
     * @param language game language name, such as EN or RU
     * @param localKey key inside the plugin catalog
     * @param value new message text; supports {@code %1} through {@code %9} and {@code %%}
     * @throws IllegalArgumentException if the plugin identifier, language, key, or value is invalid
     */
    public static void replaceKey(String pluginId, String language, String localKey, String value) {
        String fullKey = key(pluginId, localKey);
        String normalizedLanguage = normalizeLanguage(language);
        if (value == null) {
            throw new IllegalArgumentException("Expected a translation value");
        }

        CATALOGS.computeIfAbsent(normalizedLanguage, ignored -> new HashMap<>())
                .put(fullKey, formatValue(value));
        refreshUI(pluginId);
    }

    /**
     * Resolves a local message with the current game language and native placeholder formatting.
     *
     * @param localKey key inside the plugin catalog
     * @param args values for numbered placeholders in the message
     * @return translated text, or the native missing-key result
     * @throws IllegalArgumentException if the local key is blank
     */
    public String get(String localKey, Object... args) {
        return Translator.getText(key(pluginId, localKey), args);
    }

    /**
     * Adds messages for one game language, replacing previously registered values for the same keys.
     * Registrations survive native translation reloads. Missing keys inherit the game's base languages.
     *
     * @param pluginId plugin identifier used to qualify the resource's keys
     * @param language game language name, such as EN or RU
     * @param resource URL of a JSON file, for example from the plugin class's getResource method
     * @throws IOException if the resource cannot be read or contains invalid translations
     * @throws IllegalArgumentException if the plugin identifier or language is invalid
     */
    public static void register(String pluginId, String language, URL resource) throws IOException {
        String prefix = prefix(pluginId);
        String normalizedLanguage = normalizeLanguage(language);
        if (resource == null) {
            throw new IOException("Missing translation resource for " + pluginId + ": " + language);
        }
        Map<String, String> entries;
        try (InputStream stream = resource.openStream()) {
            entries = readCatalog(prefix, stream, resource.toString());
        }
        registerCatalogs(Map.of(normalizedLanguage, entries));
    }

    private static Map<String, Map<String, String>> readDirectory(String pluginId, Path directory)
            throws IOException {
        String prefix = prefix(pluginId);
        if (directory == null) {
            throw new IOException("Missing translation directory for " + pluginId);
        }
        if (!Files.isDirectory(directory)) {
            throw new IOException("Translation directory not found: " + directory);
        }

        Map<String, Map<String, String>> catalogs = new HashMap<>();
        try (var paths = Files.list(directory)) {
            for (Path path : paths.filter(Files::isRegularFile).sorted().toList()) {
                String fileName = path.getFileName().toString();
                if (!fileName.toLowerCase(Locale.ROOT).endsWith(".json")) {
                    continue;
                }

                String language = fileName.substring(0, fileName.length() - ".json".length())
                        .toUpperCase(Locale.ROOT);
                if (language.isBlank()) {
                    throw new IOException("Blank language in " + path);
                }
                if (catalogs.containsKey(language)) {
                    throw new IOException("Duplicate language in " + path);
                }

                try (InputStream stream = Files.newInputStream(path)) {
                    catalogs.put(language, readCatalog(prefix, stream, path.toString()));
                }
            }
        }

        if (catalogs.isEmpty()) {
            throw new IOException("No <language>.json resources in " + directory);
        }
        return catalogs;
    }

    private static Map<String, String> readCatalog(String prefix, InputStream stream, String resource)
            throws IOException {
        Map<String, String> entries = new HashMap<>();
        try {
            JSONObject json = new JSONObject(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            for (String localKey : json.keySet()) {
                if (localKey.isBlank()) {
                    throw new IOException("Blank translation key in " + resource);
                }
                String value = json.getString(localKey);
                entries.put(prefix + localKey, formatValue(value));
            }
        } catch (JSONException ex) {
            throw new IOException("Invalid translation catalog: " + resource, ex);
        }
        return entries;
    }

    private static String formatValue(String value) {
        return FORMAT_TOKEN.matcher(value).replaceAll(
                token -> token.group(1) == null ? "%%" : "%" + token.group(1) + "\\$s");
    }

    private static String normalizeLanguage(String language) {
        if (language == null || language.isBlank()) {
            throw new IllegalArgumentException("Expected a game language name");
        }
        return language.toUpperCase(Locale.ROOT);
    }

    private static void replaceCatalogs(
            String pluginId,
            Map<String, Map<String, String>> catalogs,
            boolean allLanguages
    ) {
        String prefix = prefix(pluginId);
        if (allLanguages) {
            CATALOGS.values().forEach(entries -> entries.keySet().removeIf(key -> key.startsWith(prefix)));
        } else {
            for (String language : catalogs.keySet()) {
                Map<String, String> entries = CATALOGS.get(language);
                if (entries != null) {
                    entries.keySet().removeIf(key -> key.startsWith(prefix));
                }
            }
        }
        refreshUI(pluginId);
        registerCatalogs(catalogs);
    }

    private static void refreshUI(String pluginId) {
        String prefix = prefix(pluginId);
        Translator.getUI().keySet().removeIf(key -> key.startsWith(prefix));
        if (!activeLanguages.isEmpty()) {
            apply(Translator.getUI(), activeLanguages);
        }
    }

    private static void registerCatalogs(Map<String, Map<String, String>> catalogs) {
        catalogs.forEach((language, entries) ->
                CATALOGS.computeIfAbsent(language, ignored -> new HashMap<>()).putAll(entries));
        if (!activeLanguages.isEmpty()) {
            apply(Translator.getUI(), activeLanguages);
        }
    }

    /**
     * Builds the translation key accepted by native getText and getTextOrNull.
     *
     * @param pluginId identifier used during registration
     * @param localKey key inside the plugin JSON object
     * @return the fully qualified UI key
     * @throws IllegalArgumentException if the identifier is blank or contains a colon, or the key is blank
     */
    public static String key(String pluginId, String localKey) {
        if (localKey == null || localKey.isBlank()) {
            throw new IllegalArgumentException("Expected a nonblank translation key");
        }
        return prefix(pluginId) + localKey;
    }

    private static String prefix(String pluginId) {
        if (pluginId == null || pluginId.isBlank() || pluginId.contains(":")) {
            throw new IllegalArgumentException("Expected a nonblank plugin identifier without ':'");
        }
        return "UI_Avrix:" + pluginId + ":";
    }

    /**
     * Reapplies registered messages to the newly loaded native UI table on the game thread.
     * Called by the translation loader after every successful native load.
     */
    public static void onTranslationsLoaded() {
        List<String> languages = new ArrayList<>();
        Translator.forLanguageStack(language -> languages.add(language.name().toUpperCase(Locale.ROOT)));
        activeLanguages = List.copyOf(languages);
        apply(Translator.getUI(), activeLanguages);
    }

    static void apply(Map<String, String> ui, List<String> languages) {
        Map<String, String> resolved = new HashMap<>();
        for (String language : languages) {
            CATALOGS.getOrDefault(language, Map.of()).forEach((key, value) -> {
                if (!value.isEmpty() || !resolved.containsKey(key)) {
                    resolved.put(key, value);
                }
            });
        }
        ui.putAll(resolved);
    }
}
