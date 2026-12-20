package com.avrix.api.localization;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.placeholders.PlaceholderContext;
import com.avrix.api.placeholders.PlaceholderTemplate;
import com.avrix.api.placeholders.Placeholders;
import com.avrix.plugins.PluginData;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONParserConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import zombie.core.Core;
import zombie.core.Translator;
import zombie.debug.DebugOptions;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingFormatArgumentException;
import java.util.Objects;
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
    private static final Logger LOGGER = LoggerFactory.getLogger(PluginTranslations.class);
    private static final Map<String, Map<String, Map<String, String>>> CATALOGS = new HashMap<>();
    private static final ThreadLocal<Boolean> PUBLISHING_UPDATE = new ThreadLocal<>();
    private static final Pattern FORMAT_TOKEN = Pattern.compile("%%|%([1-9])");
    private static final Pattern LANGUAGE_FILE = Pattern.compile("lang/([^/]+)\\.json");
    // The game's strict JSON parser still accepts raw control characters and non-JSON escapes.
    private static final Pattern CATALOG_TOKEN = Pattern.compile(
            "[ \\t\\r\\n]*+(?:\"(?:[^\"\\\\\\x00-\\x1f]++|\\\\(?:[\"\\\\/bfnrt]|u[0-9a-fA-F]{4}))*+\"|[{}:,]|\\z)");
    private static final JSONParserConfiguration STRICT_JSON = new JSONParserConfiguration().withStrictMode(true);
    private static List<String> activeLanguages = List.of();
    private static volatile Map<String, Map<String, Message>> activeMessages = Map.of();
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
        updateCatalogs(pluginId, catalogs, CatalogUpdate.REPLACE_ALL, null);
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
        updateCatalogs(pluginId, readDirectory(pluginId, directory), CatalogUpdate.OVERLAY, null);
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
        updateCatalogs(pluginId, Map.of(normalizedLanguage, entries), CatalogUpdate.REPLACE_LANGUAGE, null);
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
        updateCatalogs(pluginId, readDirectory(pluginId, directory), CatalogUpdate.REPLACE_ALL, null);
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

        updateCatalogs(pluginId, Map.of(normalizedLanguage, Map.of(fullKey, value)),
                CatalogUpdate.OVERLAY, fullKey);
    }

    /**
     * Resolves a local message against the last complete translation snapshot. This
     * method can be called while the game thread is rebuilding its translation tables.
     * Native placeholders are rewritten for the game's {@code %1$s} syntax.
     *
     * @param localKey key inside the plugin catalog
     * @param args values for numbered placeholders in the message
     * @return translated text, or the native missing-key result
     * @throws IllegalArgumentException if the local key is blank
     */
    public String get(String localKey, Object... args) {
        String fullKey = key(pluginId, localKey);
        Message message = activeMessages.getOrDefault(pluginId, Map.of()).get(fullKey);
        if (message == null) {
            return hasDebugPrefix() ? "!" + fullKey : fullKey;
        }
        String value = message.nativeText;
        if (message.hasBreak) {
            return formatMessage(fullKey, value.replace("<br>", "\n").replace("<BR>", "\n"), args);
        }
        String text = hasDebugPrefix() ? Marker.ANY_MARKER + value : value;
        return formatMessage(fullKey, text, args);
    }

    /**
     * Resolves a local message with {@code %name%}, {@code %%}, and {@code %1} through {@code %9}
     * placeholders in one pass against the untouched catalog text.
     * <p>
     * Named values are taken from the supplied context, and positional values are taken from the
     * arguments. Arguments and rendered text are never scanned again for placeholders.
     * <p>
     * Raw {@code <br>} and {@code <BR>} literals become line breaks inside the template before
     * placeholders are resolved, and the debug prefix is added to the rendered text only when the
     * raw text has no break.
     *
     * @param localKey key inside the plugin catalog
     * @param context  values for named placeholders in the message
     * @param args     values for numbered placeholders in the message
     * @return resolved text, or the native missing-key result
     * @throws IllegalArgumentException if the local key is blank
     * @throws NullPointerException     if the context is null
     */
    public String getResolved(String localKey, PlaceholderContext context, Object... args) {
        Objects.requireNonNull(context, "context");
        String fullKey = key(pluginId, localKey);
        Message message = activeMessages.getOrDefault(pluginId, Map.of()).get(fullKey);
        if (message == null) {
            return hasDebugPrefix() ? "!" + fullKey : fullKey;
        }
        return message.resolve(context, args, hasDebugPrefix());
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
        updateCatalogs(pluginId, Map.of(normalizedLanguage, entries), CatalogUpdate.OVERLAY, null);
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
            String content = StandardCharsets.UTF_8.newDecoder()
                    .decode(ByteBuffer.wrap(stream.readAllBytes())).toString();
            Matcher token = CATALOG_TOKEN.matcher(content);
            for (int position = 0; position < content.length(); position = token.end()) {
                if (!token.region(position, content.length()).lookingAt()) {
                    throw new JSONException("Invalid JSON token at offset " + position);
                }
            }
            JSONObject json = new JSONObject(content, STRICT_JSON);
            for (String localKey : json.keySet()) {
                if (localKey.isBlank()) {
                    throw new IOException("Blank translation key in " + resource);
                }
                String value = json.getString(localKey);
                entries.put(prefix + localKey, value);
            }
        } catch (JSONException | IOException ex) {
            throw new IOException("Invalid translation catalog: " + resource, ex);
        }
        return entries;
    }

    private static String formatValue(String value) {
        return FORMAT_TOKEN.matcher(value).replaceAll(
                token -> token.group(1) == null ? "%%" : "%" + token.group(1) + "\\$s");
    }

    private static boolean hasDebugPrefix() {
        return Core.debug && DebugOptions.instance.translationPrefix.getValue();
    }

    private static String formatMessage(String key, String text, Object[] args) {
        if (text.indexOf('%') < 0) {
            return text;
        }
        // A caller can pass a typed array such as Double[], but formatting also writes strings.
        Object[] values = args == null ? new Object[0] : Arrays.copyOf(args, args.length, Object[].class);
        for (int i = 0; i < values.length; i++) {
            if (values[i] == null) {
                values[i] = "";
            } else if (values[i] instanceof Double number && number == (double) number.longValue()) {
                values[i] = Long.toString(number.longValue());
            }
        }
        try {
            return text.formatted(values);
        } catch (MissingFormatArgumentException ex) {
            LOGGER.warn("Missing arguments for translation '{}'", key, ex);
            return text;
        } catch (IllegalFormatException ex) {
            LOGGER.warn("Invalid format for translation '{}'", key, ex);
            if (Core.IS_DEV) {
                throw ex;
            }
            try {
                return text.replaceAll("%(?=[^ds.]|$)", "%%").replaceAll("%%(\\d+)", "%$1\\$s").formatted(values);
            } catch (IllegalFormatException fallback) {
                LOGGER.debug("Could not format translation '{}' with legacy placeholders", key, fallback);
                return text;
            }
        }
    }

    private static String normalizeLanguage(String language) {
        if (language == null || language.isBlank()) {
            throw new IllegalArgumentException("Expected a game language name");
        }
        return language.toUpperCase(Locale.ROOT);
    }

    private static void updateCatalogs(
            String pluginId, Map<String, Map<String, String>> updates, CatalogUpdate update, String singleKey
    ) {
        String language;
        synchronized (CATALOGS) {
            Map<String, Map<String, String>> catalogs = CATALOGS.computeIfAbsent(pluginId, ignored -> new HashMap<>());
            if (update == CatalogUpdate.REPLACE_ALL) {
                catalogs.clear();
            }
            updates.forEach((code, entries) -> {
                if (update == CatalogUpdate.OVERLAY) {
                    catalogs.computeIfAbsent(code, ignored -> new HashMap<>()).putAll(entries);
                } else {
                    catalogs.put(code, new HashMap<>(entries));
                }
            });
            if (activeLanguages.isEmpty() || (update != CatalogUpdate.REPLACE_ALL
                    && activeLanguages.stream().noneMatch(updates::containsKey))) {
                return;
            }

            Map<String, Message> previous = activeMessages.getOrDefault(pluginId, Map.of());
            Map<String, Message> next;
            Map<String, String> ui = Translator.getUI();
            if (singleKey == null) {
                next = toMessages(resolve(catalogs, activeLanguages), previous);
                if (previous.equals(next)) {
                    return;
                }
                previous.keySet().stream().filter(key -> !next.containsKey(key)).forEach(ui::remove);
                next.forEach((key, message) -> {
                    Message old = previous.get(key);
                    if (old == null || !old.raw.equals(message.raw)) {
                        ui.put(key, message.nativeText);
                    }
                });
            } else {
                String raw = resolveKey(catalogs, singleKey);
                Message existing = previous.get(singleKey);
                if (raw == null ? existing == null : existing != null && existing.raw.equals(raw)) {
                    return;
                }
                next = new HashMap<>(previous);
                if (raw == null) {
                    next.remove(singleKey);
                    ui.remove(singleKey);
                } else {
                    Message message = new Message(raw);
                    next.put(singleKey, message);
                    ui.put(singleKey, message.nativeText);
                }
            }
            Map<String, Map<String, Message>> snapshot = new HashMap<>(activeMessages);
            snapshot.put(pluginId, Collections.unmodifiableMap(next));
            activeMessages = Collections.unmodifiableMap(snapshot);
            language = activeLanguages.getLast();
        }
        publishUpdate(language);
    }

    private static String resolveKey(Map<String, Map<String, String>> catalogs, String key) {
        String resolved = null;
        for (String language : activeLanguages) {
            String value = catalogs.getOrDefault(language, Map.of()).get(key);
            if (value != null && (!value.isEmpty() || resolved == null)) {
                resolved = value;
            }
        }
        return resolved;
    }

    private static void publishUpdate(String language) {
        if (PUBLISHING_UPDATE.get() != null) {
            return;
        }
        PUBLISHING_UPDATE.set(true);
        try {
            EventManager.publish(AvrixEvents.TRANSLATIONS_UPDATED, language);
        } finally {
            PUBLISHING_UPDATE.remove();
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
        Translator.forLanguageStack(language -> languages.add(normalizeLanguage(language.name())));
        synchronized (CATALOGS) {
            apply(Translator.getUI(), languages);
            activeLanguages = List.copyOf(languages);
        }
        publishUpdate(languages.getLast());
    }

    static void apply(Map<String, String> ui, List<String> languages) {
        synchronized (CATALOGS) {
            Map<String, Map<String, Message>> snapshot = new HashMap<>();
            CATALOGS.forEach((pluginId, catalogs) -> {
                Map<String, Message> messages = toMessages(
                        resolve(catalogs, languages), activeMessages.getOrDefault(pluginId, Map.of()));
                messages.forEach((key, message) -> ui.put(key, message.nativeText));
                snapshot.put(pluginId, Collections.unmodifiableMap(messages));
            });
            activeMessages = Collections.unmodifiableMap(snapshot);
        }
    }

    private static Map<String, Message> toMessages(
            Map<String, String> values, Map<String, Message> previous
    ) {
        Map<String, Message> messages = new HashMap<>(values.size());
        values.forEach((key, raw) -> {
            Message old = previous.get(key);
            messages.put(key, old != null && old.raw.equals(raw) ? old : new Message(raw));
        });
        return messages;
    }

    private static Map<String, String> resolve(Map<String, Map<String, String>> catalogs, List<String> languages) {
        Map<String, String> resolved = new HashMap<>();
        for (String language : languages) {
            catalogs.getOrDefault(language, Map.of()).forEach((key, value) -> {
                if (!value.isEmpty() || !resolved.containsKey(key)) {
                    resolved.put(key, value);
                }
            });
        }
        return resolved;
    }

    /**
     * Immutable catalog entry that keeps the raw text, its native placeholder form, and its
     * precompiled placeholder template.
     */
    private static final class Message {
        private final String raw;
        private final String nativeText;
        private final PlaceholderTemplate template;
        private final boolean hasBreak;

        private Message(String raw) {
            this.raw = raw;
            this.nativeText = formatValue(raw);
            this.hasBreak = raw.contains("<br>") || raw.contains("<BR>");
            this.template = Placeholders.compile(raw);
        }

        /**
         * Renders this message and prepends the native debug prefix when requested and the raw
         * text has no break.
         *
         * @param context values for named placeholders
         * @param args    values for numbered placeholders
         * @param debug   whether the native debug prefix is enabled
         * @return rendered text
         */
        private String resolve(PlaceholderContext context, Object[] args, boolean debug) {
            String rendered = template.resolve(context, args);
            return debug && !hasBreak ? Marker.ANY_MARKER + rendered : rendered;
        }

        /**
         * Compares entries by raw text, so recompiled templates with identical text are equal.
         *
         * @param other object to compare with
         * @return true if the other object is a message with the same raw text
         */
        @Override
        public boolean equals(Object other) {
            return other instanceof Message message && raw.equals(message.raw);
        }

        /**
         * Returns a hash code consistent with raw-text equality.
         *
         * @return hash code of the raw text
         */
        @Override
        public int hashCode() {
            return raw.hashCode();
        }
    }

    private enum CatalogUpdate {
        /** Update only the supplied keys in each language catalog. */
        OVERLAY,
        /** Replace the full catalog for each supplied language. */
        REPLACE_LANGUAGE,
        /** Replace all language catalogs for the plugin. */
        REPLACE_ALL
    }
}
