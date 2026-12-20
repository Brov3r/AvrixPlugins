package com.avrix.api.localization;

import com.avrix.api.commands.Command;
import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandDescriptor;
import com.avrix.api.commands.CommandInfo;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.plugins.Plugin;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import zombie.core.Language;
import zombie.core.Translator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Isolated
class PluginTranslationsTest {
    private Map<String, Map<String, String>> catalogs;
    private Map<String, Map<String, String>> previousCatalogs;
    private Field languagesField;
    private Object previousLanguages;
    private Map<String, String> previousUi;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void isolateGameSession() throws ReflectiveOperationException {
        // The registries normally live for the lifetime of one game process.
        Field catalogsField = PluginTranslations.class.getDeclaredField("CATALOGS");
        catalogsField.setAccessible(true);
        catalogs = (Map<String, Map<String, String>>) catalogsField.get(null);
        previousCatalogs = new HashMap<>(catalogs);
        catalogs.clear();
        languagesField = PluginTranslations.class.getDeclaredField("activeLanguages");
        languagesField.setAccessible(true);
        previousLanguages = languagesField.get(null);
        languagesField.set(null, List.of());
        previousUi = new HashMap<>(Translator.getUI());
    }

    @AfterEach
    void restoreGameSession() throws IllegalAccessException {
        catalogs.clear();
        catalogs.putAll(previousCatalogs);
        languagesField.set(null, previousLanguages);
        Translator.getUI().clear();
        Translator.getUI().putAll(previousUi);
    }

    @Test
    void loadsPluginJarAndLooksUpLocalKey(@TempDir Path temp) throws IOException {
        PluginData data = pluginJar(temp, "jar-example", """
                {"hello":"Привет, %1!"}
                """);
        PluginTranslations messages = PluginTranslations.load(data);
        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN"));
        String key = PluginTranslations.key(data.id(), "hello");
        assertThat(ui.get(key)).isEqualTo("Hello, %1$s!");
        PluginTranslations.apply(ui, List.of("EN", "RU"));
        Translator.getUI().put(key, ui.get(key));
        try {
            assertThat(messages.get("hello", "Анна")).isEqualTo("Привет, Анна!");
        } finally {
            Translator.getUI().remove(key);
        }
    }

    @Test
    void loadsAllTranslationsFromCustomDirectory(@TempDir Path temp) throws IOException {
        Path directory = Files.createDirectories(temp.resolve("lang"));
        Files.writeString(directory.resolve("EN.json"), "{\"hello\":\"Hello, %1!\"}");
        Files.writeString(directory.resolve("ru.json"), "{\"hello\":\"Privet, %1!\"}");
        Files.writeString(directory.resolve("notes.txt"), "ignored");
        Files.createDirectories(directory.resolve("nested"));
        Files.writeString(directory.resolve("nested/FR.json"), "{\"hello\":\"Bonjour\"}");

        PluginData data = pluginData("directory-example", null);
        PluginTranslations messages = PluginTranslations.load(data, directory);

        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN"));
        assertThat(ui.get(PluginTranslations.key("directory-example", "hello"))).isEqualTo("Hello, %1$s!");

        PluginTranslations.apply(ui, List.of("EN", "RU"));
        assertThat(ui.get(PluginTranslations.key("directory-example", "hello"))).isEqualTo("Privet, %1$s!");

        Translator.getUI().put(PluginTranslations.key("directory-example", "hello"), "Privet, %1$s!");
        try {
            assertThat(messages.get("hello", "Alex")).isEqualTo("Privet, Alex!");
        } finally {
            Translator.getUI().remove(PluginTranslations.key("directory-example", "hello"));
        }
    }

    @Test
    void invalidCustomDirectoryDoesNotPublishAnyLanguage(@TempDir Path temp) throws IOException {
        Path directory = Files.createDirectories(temp.resolve("lang"));
        Files.writeString(directory.resolve("EN.json"), "{\"hello\":\"Hello\"}");
        Files.writeString(directory.resolve("RU.json"), "{");

        PluginData data = pluginData("directory-broken", null);
        assertThatThrownBy(() -> PluginTranslations.load(data, directory))
                .isInstanceOf(UncheckedIOException.class).hasMessageContaining("RU.json");

        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN"));
        assertThat(ui).doesNotContainKey(PluginTranslations.key("directory-broken", "hello"));
    }

    @Test
    void rejectsMissingOrEmptyCustomDirectory(@TempDir Path temp) throws IOException {
        PluginData data = pluginData("directory-edge", null);
        Path missing = temp.resolve("missing");
        assertThatThrownBy(() -> PluginTranslations.load(data, missing))
                .isInstanceOf(UncheckedIOException.class).hasMessageContaining("not found");

        Path empty = Files.createDirectories(temp.resolve("empty"));
        assertThatThrownBy(() -> PluginTranslations.load(data, empty))
                .isInstanceOf(UncheckedIOException.class).hasMessageContaining("No <language>.json");

        Path blankLanguage = Files.createDirectories(temp.resolve("blank"));
        Files.writeString(blankLanguage.resolve(".json"), "{\"hello\":\"Hello\"}");
        assertThatThrownBy(() -> PluginTranslations.load(data, blankLanguage))
                .isInstanceOf(UncheckedIOException.class).hasMessageContaining("Blank language");
    }

    @Test
    void registerDirectoryOverlaysPackagedMessages(@TempDir Path temp) throws IOException {
        PluginData data = pluginJar(temp, "directory-overlay", "{\"hello\":\"Privet\"}");
        PluginTranslations.load(data);

        Path directory = Files.createDirectories(temp.resolve("custom"));
        Files.writeString(directory.resolve("EN.json"), "{\"hello\":\"Custom\"}");
        PluginTranslations.registerDirectory(data.id(), directory);

        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN"));
        assertThat(ui.get(PluginTranslations.key("directory-overlay", "hello"))).isEqualTo("Custom");
    }

    @Test
    void fallsBackToEnglishWhenTargetLanguageCatalogIsMissing(@TempDir Path temp) throws IOException {
        PluginData data = pluginJar(temp, "fallback-target", Map.of(
                "lang/EN.json", "{\"hello\":\"Hello\"}"
        ));
        PluginTranslations messages = PluginTranslations.load(data);
        Language previous = Translator.getLanguage();
        Language target = mock(Language.class);
        when(target.name()).thenReturn("DE");
        try {
            Translator.getUI().clear();
            Translator.setLanguage(target);
            PluginTranslations.onTranslationsLoaded();
            assertThat(messages.get("hello")).isEqualTo("Hello");
        } finally {
            Translator.setLanguage(previous);
        }
    }

    @Test
    void returnsQualifiedKeyWhenTargetAndEnglishCatalogsAreMissing(@TempDir Path temp) throws IOException {
        Path directory = Files.createDirectories(temp.resolve("lang"));
        Files.writeString(directory.resolve("RU.json"), "{\"hello\":\"Privet\"}");

        PluginTranslations messages = PluginTranslations.load(pluginData("fallback-key", null), directory);
        Language previous = Translator.getLanguage();
        Language target = mock(Language.class);
        when(target.name()).thenReturn("DE");
        try {
            Translator.getUI().clear();
            Translator.setLanguage(target);
            PluginTranslations.onTranslationsLoaded();
            assertThat(messages.get("hello")).isEqualTo(PluginTranslations.key("fallback-key", "hello"));
        } finally {
            Translator.setLanguage(previous);
        }
    }

    @Test
    void replacesExistingCatalogAndRemovesStaleKeys(@TempDir Path temp) throws IOException {
        Path catalog = Files.writeString(temp.resolve("EN.json"), """
                {"hello":"Old", "stale":"Old"}
                """);
        PluginTranslations.register("replace-example", "EN", catalog.toUri().toURL());

        Files.writeString(catalog, "{\"hello\":\"New\"}");
        PluginTranslations.replace("replace-example", "EN", catalog.toUri().toURL());

        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN"));
        assertThat(ui.get(PluginTranslations.key("replace-example", "hello"))).isEqualTo("New");
        assertThat(ui).doesNotContainKey(PluginTranslations.key("replace-example", "stale"));
    }

    @Test
    void replacesSingleKeyAndKeepsOtherKeys(@TempDir Path temp) throws IOException {
        Path catalog = Files.writeString(temp.resolve("EN.json"), """
                {"hello":"Old", "other":"Keep"}
                """);
        PluginTranslations.register("replace-key", "EN", catalog.toUri().toURL());

        PluginTranslations.replaceKey("replace-key", "EN", "hello", "New %1");

        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN"));
        assertThat(ui.get(PluginTranslations.key("replace-key", "hello"))).isEqualTo("New %1$s");
        assertThat(ui.get(PluginTranslations.key("replace-key", "other"))).isEqualTo("Keep");
    }

    @Test
    void replaceKeyUpdatesActiveUi(@TempDir Path temp) throws IOException {
        Path catalog = Files.writeString(temp.resolve("EN.json"), "{\"hello\":\"Old\"}");
        PluginTranslations.register("replace-live", "EN", catalog.toUri().toURL());

        Language previous = Translator.getLanguage();
        try {
            Translator.setLanguage(Translator.getDefaultLanguage());
            PluginTranslations.onTranslationsLoaded();
            String key = PluginTranslations.key("replace-live", "hello");
            assertThat(Translator.getUI().get(key)).isEqualTo("Old");

            PluginTranslations.replaceKey("replace-live", "EN", "hello", "New");
            assertThat(Translator.getUI().get(key)).isEqualTo("New");
        } finally {
            Translator.setLanguage(previous);
        }
    }

    @Test
    void replaceDirectoryRemovesStalePluginLanguagesAndKeepsOtherPlugins(@TempDir Path temp) throws IOException {
        Path oldEnglish = Files.writeString(temp.resolve("old-en.json"), "{\"hello\":\"Old\"}");
        Path oldRussian = Files.writeString(temp.resolve("old-ru.json"), "{\"ruonly\":\"R\"}");
        Path otherEnglish = Files.writeString(temp.resolve("other-en.json"), "{\"hello\":\"Other\"}");
        PluginTranslations.register("replace-dir", "EN", oldEnglish.toUri().toURL());
        PluginTranslations.register("replace-dir", "RU", oldRussian.toUri().toURL());
        PluginTranslations.register("other-plugin", "EN", otherEnglish.toUri().toURL());

        Path directory = Files.createDirectories(temp.resolve("replacement"));
        Files.writeString(directory.resolve("EN.json"), "{\"hello\":\"New\"}");
        PluginTranslations.replaceDirectory("replace-dir", directory);

        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN", "RU"));
        assertThat(ui.get(PluginTranslations.key("replace-dir", "hello"))).isEqualTo("New");
        assertThat(ui).doesNotContainKey(PluginTranslations.key("replace-dir", "ruonly"));
        assertThat(ui.get(PluginTranslations.key("other-plugin", "hello"))).isEqualTo("Other");
    }

    @Test
    void loadPackagedCatalogReplacesStalePluginKeys(@TempDir Path temp) throws IOException {
        Path stale = Files.writeString(temp.resolve("stale.json"), "{\"stale\":\"Old\"}");
        PluginTranslations.register("load-replace", "EN", stale.toUri().toURL());

        PluginData data = pluginJar(temp, "load-replace", Map.of(
                "lang/EN.json", "{\"hello\":\"Jar\"}"
        ));
        PluginTranslations.load(data);

        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN"));
        assertThat(ui.get(PluginTranslations.key("load-replace", "hello"))).isEqualTo("Jar");
        assertThat(ui).doesNotContainKey(PluginTranslations.key("load-replace", "stale"));
    }

    @Test
    void invalidReplacementKeepsPreviousCatalog(@TempDir Path temp) throws IOException {
        Path catalog = Files.writeString(temp.resolve("EN.json"), "{\"hello\":\"Old\"}");
        PluginTranslations.register("replace-invalid", "EN", catalog.toUri().toURL());
        Files.writeString(catalog, "{\"hello\":123}");

        assertThatThrownBy(() -> PluginTranslations.replace(
                "replace-invalid", "EN", catalog.toUri().toURL())).isInstanceOf(IOException.class);

        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN"));
        assertThat(ui.get(PluginTranslations.key("replace-invalid", "hello"))).isEqualTo("Old");
    }

    @Test
    void malformedSecondLanguageDoesNotPublishFirst(@TempDir Path temp) throws IOException {
        PluginData data = pluginJar(temp, "broken-jar", "{");
        assertThatThrownBy(() -> PluginTranslations.load(data))
                .isInstanceOf(UncheckedIOException.class).hasMessageContaining("lang/RU.json");
        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN"));
        assertThat(ui).doesNotContainKey(PluginTranslations.key(data.id(), "hello"));
    }

    private PluginData pluginJar(Path temp, String id, String russian) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("lang/EN.json", "{\"hello\":\"Hello, %1!\"}");
        entries.put("lang/RU.json", russian);
        return pluginJar(temp, id, entries);
    }

    private PluginData pluginJar(Path temp, String id, Map<String, String> entries) throws IOException {
        Path archive = temp.resolve(id + ".jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(archive))) {
            for (var entry : entries.entrySet()) {
                jar.putNextEntry(new JarEntry(entry.getKey()));
                jar.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
        return pluginData(id, archive);
    }

    private PluginData pluginData(String id, Path archive) {
        PluginData data = mock(PluginData.class);
        when(data.id()).thenReturn(id);
        when(data.getPluginFile()).thenReturn(Optional.ofNullable(archive).map(Path::toFile));
        return data;
    }

    @Test
    void overlaysLanguagesPerKeyAndFormatsNativePlaceholders(@TempDir Path temp) throws IOException {
        Path en = Files.writeString(temp.resolve("EN.json"), """
                {"welcome":"Welcome", "progress":"%2: %1%%", "bye":"Bye"}
                """);
        Path ru = Files.writeString(temp.resolve("RU.json"), """
                {"welcome":"Привет", "bye":""}
                """);
        PluginTranslations.register("example", "ru", ru.toUri().toURL());
        PluginTranslations.register("example", "EN", en.toUri().toURL());
        PluginTranslations.register("other", "EN", en.toUri().toURL());

        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN", "RU"));
        assertThat(ui.get(PluginTranslations.key("example", "welcome"))).isEqualTo("Привет");
        assertThat(ui.get(PluginTranslations.key("other", "welcome"))).isEqualTo("Welcome");
        assertThat(ui.get(PluginTranslations.key("example", "bye"))).isEqualTo("Bye");
        assertThat(ui.get(PluginTranslations.key("example", "progress")).formatted(25, "XP")).isEqualTo("XP: 25%");

        ui.clear();
        PluginTranslations.apply(ui, List.of("EN"));
        assertThat(ui.get(PluginTranslations.key("example", "welcome"))).isEqualTo("Welcome");
    }

    @Test
    void rejectsInvalidCatalogWithoutPublishingEntries(@TempDir Path temp) throws IOException {
        Path invalid = Files.writeString(temp.resolve("invalid.json"), """
                {"valid":"value", "invalid":123}
                """);
        assertThatThrownBy(() -> PluginTranslations.register("broken", "EN", invalid.toUri().toURL()))
                .isInstanceOf(IOException.class);
        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN"));
        assertThat(ui).doesNotContainKey(PluginTranslations.key("broken", "valid"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" \t ", "two:ids"})
    void rejectsInvalidNamespaceAtEveryEntryPoint(String id) {
        assertThatThrownBy(() -> PluginTranslations.key(id, "ok")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PluginTranslations.register(id, "EN", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PluginTranslations.load(pluginData(id, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" \t "})
    void rejectsBlankKeysAndLanguageCodes(String blank, @TempDir Path temp) throws IOException {
        PluginTranslations messages = PluginTranslations.load(pluginJar(temp, "valid", "{}"));
        assertThatThrownBy(() -> messages.get(blank)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PluginTranslations.register("valid", blank, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reportsMissingOrUnreadableSources(@TempDir Path temp) throws IOException {
        Path missing = temp.resolve("missing.jar");
        Path corrupt = Files.writeString(temp.resolve("corrupt.jar"), "not a zip file");
        for (PluginData data : List.of(pluginData("absent", null), pluginData("missing", missing),
                pluginData("corrupt", corrupt))) {
            assertThatThrownBy(() -> PluginTranslations.load(data))
                    .isInstanceOf(UncheckedIOException.class).hasMessageContaining(data.id());
        }
        assertThatThrownBy(() -> PluginTranslations.register("valid", "EN", null))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> PluginTranslations.register("valid", "EN", missing.toUri().toURL()))
                .isInstanceOf(IOException.class);
    }

    @Test
    void discoversOnlyDirectJsonCatalogs(@TempDir Path temp) throws IOException {
        Map<String, String> entries = new HashMap<>(Map.of(
                "lang/", "", "lang/nested/EN.json", "{", "lang/readme.txt", "{", "EN.json", "{"));
        PluginData empty = pluginJar(temp, "empty", entries);
        assertThatThrownBy(() -> PluginTranslations.load(empty)).isInstanceOf(UncheckedIOException.class);
        entries.put("lang/eN.json", "{}");
        PluginTranslations messages = PluginTranslations.load(pluginJar(temp, "empty-catalog", entries));
        assertThat(messages.get("missing")).isEqualTo("UI_Avrix:empty-catalog:missing");
    }

    @ParameterizedTest
    @ValueSource(strings = {"lang/ .json", "lang/en.json"})
    void rejectsBlankOrCaseEquivalentLanguage(String conflicting, @TempDir Path temp) throws IOException {
        PluginData data = pluginJar(temp, "collision", Map.of(
                "lang/EN.json", "{\"marker\":\"ok\"}", conflicting, "{}"));
        assertThatThrownBy(() -> PluginTranslations.load(data)).isInstanceOf(UncheckedIOException.class);
        assertThat(catalogs).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "", "{\" \":\"value\"}", "{\"x\":null}", "{\"x\":true}",
            "{\"x\":{}}", "{\"x\":[]}", "{\"x\":1}"})
    void invalidUpdateKeepsPreviouslyRegisteredMessages(String invalid, @TempDir Path temp) throws IOException {
        Path file = temp.resolve("en.json");
        Files.writeString(file, "{\"x\":\"original\"}");
        PluginTranslations.register("update", "en", file.toUri().toURL());
        Files.writeString(file, invalid);
        assertThatThrownBy(() -> PluginTranslations.register("update", "EN", file.toUri().toURL()))
                .isInstanceOf(IOException.class).hasMessageContaining("en.json");
        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("EN"));
        assertThat(ui).containsExactlyEntriesOf(Map.of("UI_Avrix:update:x", "original"));
    }

    @Test
    void appliesThreeLanguageFallbackPerKeyAndMergesUpdates(@TempDir Path temp) throws IOException {
        PluginTranslations.load(pluginJar(temp, "fallback", Map.of(
                "lang/EN.json", "{\"default\":\"English\",\"empty\":\"\",\"base\":\"English\"}",
                "lang/FR.json", "{\"base\":\"Français\",\"regional\":\"France\"}",
                "lang/FR_CA.json", "{\"base\":\"\",\"regional\":\"Québec\"}")));
        Path patch = Files.writeString(temp.resolve("patch.json"), "{\"default\":\"Updated\"}");
        PluginTranslations.register("fallback", "EN", patch.toUri().toURL());
        Map<String, String> ui = new HashMap<>(Map.of("UI_native", "untouched"));
        PluginTranslations.apply(ui, List.of("EN", "FR", "FR_CA"));
        assertThat(ui).containsExactlyInAnyOrderEntriesOf(Map.of("UI_native", "untouched",
                "UI_Avrix:fallback:default", "Updated", "UI_Avrix:fallback:empty", "",
                "UI_Avrix:fallback:base", "Français", "UI_Avrix:fallback:regional", "Québec"));
    }

    @Test
    void formatsTypedArgumentArraysWithoutChangingTheirContents(@TempDir Path temp) throws IOException {
        PluginTranslations messages = PluginTranslations.load(pluginJar(temp, "numbers", Map.of("lang/EN.json", """
                {"summary":"%1 / %2 / %3"}
                """)));
        PluginTranslations.apply(Translator.getUI(), List.of("EN"));
        Object[] values = new Double[]{3.0, null, 2.5};

        assertThat(messages.get("summary", values)).isEqualTo("3 /  / 2.5");
        assertThat(values).containsExactly(3.0, null, 2.5);
    }

    @Test
    void formatsBoundaryPlaceholdersAndPreservesLiteralArguments(@TempDir Path temp) throws IOException {
        PluginTranslations messages = PluginTranslations.load(pluginJar(temp, "format", Map.of("lang/EN.json", """
                {"ui:label":"%9 / %1 / %9 / %%1<br>%2<BR>%3"}
                """)));
        PluginTranslations.apply(Translator.getUI(), List.of("EN"));
        assertThat(messages.get("ui:label", "%9", null, 2.0, 4, 5, 6, 7, 8, "💬"))
                .isEqualTo("💬 / %9 / 💬 / %1\n\n2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void javaPluginCommandAndEventFollowNativeReload(boolean loadBeforeGame, @TempDir Path temp) throws IOException {
        PluginData data = pluginJar(temp, "callbacks", Map.of(
                "lang/EN.json", """
                        {"hello":"Hello, %1!", "command.desc":"Greet a player"}
                        """,
                "lang/RU.json", """
                        {"hello":"Привет, %1!", "command.desc":"Поприветствовать игрока",
                         "command.usage":"/localizedgreet <имя>"}
                        """));
        Language previous = Translator.getLanguage();
        Language russian = mock(Language.class);
        when(russian.name()).thenReturn("RU");
        GreetingPlugin plugin = new GreetingPlugin();
        try {
            Translator.setLanguage(Translator.getDefaultLanguage());
            if (loadBeforeGame) {
                plugin.onInitialize(data);
                PluginTranslations.onTranslationsLoaded();
            } else {
                PluginTranslations.onTranslationsLoaded();
                plugin.onInitialize(data);
            }
            assertThat(CommandManager.handleCommand("/localizedgreet \"Player One\"", null))
                    .isEqualTo("Hello, Player One!");
            EventManager.publish("LocalizationTest_Join", "Анна");
            assertThat(plugin.lastGreeting).isEqualTo("Hello, Анна!");
            CommandDescriptor english = CommandManager.getDescriptor("lgreet");
            assertThat(english.description()).isEqualTo("Greet a player");
            assertThat(english.usage()).isEqualTo("UI_Avrix:callbacks:command.usage");

            Translator.getUI().clear();
            Translator.setLanguage(russian);
            PluginTranslations.onTranslationsLoaded();
            assertThat(CommandManager.handleCommand("/localizedgreet \"Player One\"", null))
                    .isEqualTo("Привет, Player One!");
            EventManager.publish("LocalizationTest_Join", "Анна");
            assertThat(plugin.lastGreeting).isEqualTo("Привет, Анна!");
            CommandDescriptor russianDescriptor = CommandManager.getDescriptors().get("localizedgreet");
            assertThat(russianDescriptor.description()).isEqualTo("Поприветствовать игрока");
            assertThat(russianDescriptor.usage()).isEqualTo("/localizedgreet <имя>");
            assertThat(CommandManager.getDescriptor("lgreet")).isEqualTo(russianDescriptor);
            assertThat(english.description()).isEqualTo("Greet a player");
        } finally {
            plugin.onShutdown();
            Translator.setLanguage(previous);
        }
    }

    @CommandInfo(name = "localizedgreet", aliases = "lgreet", description = "UI_Avrix:callbacks:command.desc",
            usage = "UI_Avrix:callbacks:command.usage")
    private static final class GreetingPlugin implements Plugin, Command {
        private PluginTranslations messages;
        private String lastGreeting;

        @Override
        public void onInitialize(PluginData data) {
            messages = PluginTranslations.load(data);
            CommandManager.register(this);
            EventManager.register(this);
        }

        @Override
        public String execute(CommandContext context) {
            return messages.get("hello", context.getString(0, "guest"));
        }

        @SubscribeEvent("LocalizationTest_Join")
        void onJoin(String name) {
            lastGreeting = messages.get("hello", name);
        }

        @Override
        public void onShutdown() {
            CommandManager.unregister("localizedgreet");
            EventManager.unregister(this);
        }
    }
}
