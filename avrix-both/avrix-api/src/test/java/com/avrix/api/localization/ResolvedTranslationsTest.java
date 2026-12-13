package com.avrix.api.localization;

import com.avrix.api.placeholders.PlaceholderContext;
import com.avrix.api.placeholders.Placeholders;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.Marker;
import zombie.core.Core;
import zombie.core.Language;
import zombie.core.Translator;
import zombie.debug.DebugOptions;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Isolated
class ResolvedTranslationsTest {
    private Map<String, Map<String, Map<String, String>>> catalogs;
    private Map<String, Map<String, Map<String, String>>> previousCatalogs;
    private Field languagesField;
    private Field messagesField;
    private Object previousLanguages;
    private Object previousMessages;
    private ThreadLocal<Boolean> publishingUpdate;
    private Boolean previousPublishingUpdate;
    private Language previousLanguage;
    private Map<String, String> previousUi;
    private boolean previousDebug;
    private boolean previousTranslationPrefix;
    private final List<PluginData> placeholderOwners = new ArrayList<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void isolateTranslations() throws ReflectiveOperationException {
        languagesField = translationField("activeLanguages");
        messagesField = translationField("activeMessages");
        previousLanguages = languagesField.get(null);
        previousMessages = messagesField.get(null);
        publishingUpdate = (ThreadLocal<Boolean>) translationField("PUBLISHING_UPDATE").get(null);
        previousPublishingUpdate = publishingUpdate.get();
        previousLanguage = Translator.language;
        previousUi = new HashMap<>(Translator.getUI());
        previousDebug = Core.debug;
        previousTranslationPrefix = DebugOptions.instance.translationPrefix.getValue();

        var currentCatalogs = (Map<String, Map<String, Map<String, String>>>) translationField("CATALOGS").get(null);
        // Keep the original inner maps intact while the test uses an empty registry.
        previousCatalogs = new HashMap<>(currentCatalogs);
        catalogs = currentCatalogs;
        catalogs.clear();
        languagesField.set(null, List.of());
        messagesField.set(null, Map.of());
        publishingUpdate.remove();
        Translator.getUI().clear();
        Translator.setLanguage(Translator.getDefaultLanguage());
        Core.debug = false;
        DebugOptions.instance.translationPrefix.setValue(false);
    }

    @AfterEach
    void restoreTranslations() throws IllegalAccessException {
        try {
            placeholderOwners.forEach(Placeholders::unregisterAll);
            placeholderOwners.clear();
            if (catalogs == null) {
                return;
            }
            catalogs.clear();
            catalogs.putAll(previousCatalogs);
            languagesField.set(null, previousLanguages);
            messagesField.set(null, previousMessages);
        } finally {
            if (catalogs != null) {
                if (previousPublishingUpdate == null) {
                    publishingUpdate.remove();
                } else {
                    publishingUpdate.set(previousPublishingUpdate);
                }
                Translator.language = previousLanguage;
                Translator.getUI().clear();
                Translator.getUI().putAll(previousUi);
            }
            Core.debug = previousDebug;
            DebugOptions.instance.translationPrefix.setValue(previousTranslationPrefix);
        }
    }

    @Test
    void resolvesNamedPositionalAndAdjacentPlaceholders(@TempDir Path temp) throws IOException {
        PluginTranslations messages = load(temp, "resolved-format", """
                {"line":"Hi %resolved_name%, %1 %2 %9; %resolved_a%%resolved_b%/%1%2"}
                """);
        PlaceholderContext context = PlaceholderContext.empty()
                .with("resolved_name", "Ada")
                .with("resolved_a", "A")
                .with("resolved_b", "B");

        assertThat(messages.getResolved("line", context,
                "first", 2.0, "third", 4.0, 5.0, 6.0, 7.0, 8.0, "ninth"))
                .isEqualTo("Hi Ada, first 2 ninth; AB/first2");
    }

    @Test
    void switchesTheSourceLanguageForTheSameHandleAfterApply(@TempDir Path temp) throws IOException {
        String pluginId = "resolved-language";
        String english = Translator.getDefaultLanguage().name();
        Files.writeString(temp.resolve(english + ".json"), """
                {"line":"English %1"}
                """);
        Files.writeString(temp.resolve("RU.json"), """
                {"line":"Русский %1"}
                """);
        PluginTranslations messages = PluginTranslations.load(plugin(pluginId), temp);
        PluginTranslations.onTranslationsLoaded();
        assertThat(messages.getResolved("line", PlaceholderContext.empty(), "one")).isEqualTo("English one");

        Map<String, String> ui = new HashMap<>();
        PluginTranslations.apply(ui, List.of("RU"));
        assertThat(messages.getResolved("line", PlaceholderContext.empty(), "one")).isEqualTo("Русский one");
        assertThat(ui.get(PluginTranslations.key(pluginId, "line"))).isEqualTo("Русский %1$s");
    }

    @Test
    void addsTheDebugPrefixOnlyWithoutRawBreaksAndMarksMissingKeys(@TempDir Path temp) throws IOException {
        String pluginId = "resolved-debug";
        PluginTranslations messages = load(temp, pluginId, """
                {"plain":"Hi %1","broken":"A<br>B"}
                """);
        boolean previousDebug = Core.debug;
        boolean previousPrefix = DebugOptions.instance.translationPrefix.getValue();
        try {
            Core.debug = true;
            DebugOptions.instance.translationPrefix.setValue(true);
            assertThat(messages.getResolved("plain", PlaceholderContext.empty(), "Ann"))
                    .isEqualTo(Marker.ANY_MARKER + "Hi Ann");
            assertThat(messages.getResolved("broken", PlaceholderContext.empty())).isEqualTo("A\nB");
            assertThat(messages.getResolved("missing", PlaceholderContext.empty()))
                    .isEqualTo("!" + PluginTranslations.key(pluginId, "missing"));
        } finally {
            Core.debug = previousDebug;
            DebugOptions.instance.translationPrefix.setValue(previousPrefix);
        }
    }

    @Test
    void keepsEscapesAndUnknownNamesLiteral(@TempDir Path temp) throws IOException {
        PluginTranslations messages = load(temp, "resolved-escape", """
                {"line":"%%resolved_a%% | %resolved_a% | %resolved_unknown% | %1"}
                """);

        assertThat(messages.getResolved("line", PlaceholderContext.empty().with("resolved_a", "A"), "one"))
                .isEqualTo("%resolved_a% | A | %resolved_unknown% | one");
    }

    @Test
    void leavesInsertedTextInertAndConvertsBreaksOnlyInTemplate(@TempDir Path temp) throws IOException {
        PluginTranslations messages = load(temp, "resolved-inert", """
                {"line":"%1|%2|%resolved_inert%<br>%3<BR>%4|%5"}
                """);
        PlaceholderContext context = PlaceholderContext.empty().with("resolved_inert", "%resolved_b%<BR>");

        assertThat(messages.getResolved("line", context, "%1", "<BR>", 15.0, 15.5, ""))
                .isEqualTo("%1|<BR>|%resolved_b%<BR>\n15\n15.5|");
    }

    @Test
    void substitutesNullAndEmptyValuesButKeepsMissingArgumentsLiteral(@TempDir Path temp) throws IOException {
        PluginTranslations messages = load(temp, "resolved-missing", """
                {"line":"[%1][%2][%3]","names":"[%resolved_null%][%resolved_empty%]"}
                """);

        assertThat(messages.getResolved("line", PlaceholderContext.empty(), null, ""))
                .isEqualTo("[][][%3]");
        assertThat(messages.getResolved("line", PlaceholderContext.empty()))
                .isEqualTo("[%1][%2][%3]");
        assertThat(messages.getResolved("names",
                PlaceholderContext.empty().with("resolved_null", null).with("resolved_empty", "")))
                .isEqualTo("[%resolved_null%][]");
    }

    @Test
    void contextOverridesStayImmutable(@TempDir Path temp) throws IOException {
        PluginTranslations messages = load(temp, "resolved-context", """
                {"line":"%resolved_x%-%resolved_y%"}
                """);
        PlaceholderContext empty = PlaceholderContext.empty();
        PlaceholderContext first = empty.with("resolved_x", 1);
        PlaceholderContext second = first.with("resolved_x", 2);

        assertThat(messages.getResolved("line", empty)).isEqualTo("%resolved_x%-%resolved_y%");
        assertThat(messages.getResolved("line", first)).isEqualTo("1-%resolved_y%");
        assertThat(messages.getResolved("line", second)).isEqualTo("2-%resolved_y%");
        assertThat(messages.getResolved("line", first)).isEqualTo("1-%resolved_y%");
    }

    @Test
    void resolversAreScopedToTheRegisteringOwner(@TempDir Path temp) throws IOException {
        PluginTranslations messages = load(temp, "resolved-owners", """
                {"line":"%resolved_owner_a%-%resolved_owner_b%"}
                """);
        PluginData first = owner("resolved-owner-a");
        PluginData second = owner("resolved-owner-b");
        Placeholders.register(first, "resolved_owner_a", context -> "A");
        Placeholders.register(second, "resolved_owner_b", context -> "B");

        assertThat(messages.getResolved("line", PlaceholderContext.empty())).isEqualTo("A-B");

        Placeholders.unregisterAll(first);
        assertThat(messages.getResolved("line", PlaceholderContext.empty()))
                .isEqualTo("%resolved_owner_a%-B");
    }

    @Test
    void resolversAreEvaluatedOnEveryRenderAndContextWins(@TempDir Path temp) throws IOException {
        PluginTranslations messages = load(temp, "resolved-dynamic", """
                {"line":"%resolved_count%:%resolved_who%"}
                """);
        PluginData owner = owner("resolved-dynamic-owner");
        AtomicInteger count = new AtomicInteger(1);
        Placeholders.register(owner, "resolved_count", context -> Integer.toString(count.get()));
        Placeholders.register(owner, "resolved_who", context -> "global");

        assertThat(messages.getResolved("line", PlaceholderContext.empty())).isEqualTo("1:global");
        count.set(2);
        assertThat(messages.getResolved("line", PlaceholderContext.empty())).isEqualTo("2:global");
        assertThat(messages.getResolved("line", PlaceholderContext.empty().with("resolved_who", "local")))
                .isEqualTo("2:local");
    }

    @Test
    void replaceKeyRefreshesTheSameHandleAndKeepsNativeLookupIntact(@TempDir Path temp) throws IOException {
        String pluginId = "resolved-replace";
        String language = Translator.getDefaultLanguage().name();
        PluginTranslations messages = load(temp, pluginId, """
                {"line":"Hi %1"}
                """);
        String key = PluginTranslations.key(pluginId, "line");
        assertThat(Translator.getUI().get(key)).isEqualTo("Hi %1$s");
        assertThat(messages.getResolved("line", PlaceholderContext.empty(), "Ann")).isEqualTo("Hi Ann");

        PluginTranslations.replaceKey(pluginId, language, "line", "Hello %resolved_name%");
        assertThat(messages.getResolved("line", PlaceholderContext.empty().with("resolved_name", "Bob")))
                .isEqualTo("Hello Bob");

        PluginTranslations.replaceKey(pluginId, language, "line", "Hello %1");
        PluginTranslations.onTranslationsLoaded();
        assertThat(messages.getResolved("line", PlaceholderContext.empty(), "Bob")).isEqualTo("Hello Bob");
        assertThat(messages.get("line", "Bob")).isEqualTo("Hello Bob");
        assertThat(Translator.getUI().get(key)).isEqualTo("Hello %1$s");
        assertThat(messages.get("missing")).endsWith(PluginTranslations.key(pluginId, "missing"));
        assertThat(messages.getResolved("missing", PlaceholderContext.empty()))
                .endsWith(PluginTranslations.key(pluginId, "missing"));
    }

    private static PluginTranslations load(Path directory, String pluginId, String catalog) throws IOException {
        Files.writeString(directory.resolve(Translator.getDefaultLanguage().name() + ".json"), catalog);
        PluginTranslations messages = PluginTranslations.load(plugin(pluginId), directory);
        PluginTranslations.onTranslationsLoaded();
        return messages;
    }

    private PluginData owner(String id) {
        PluginData data = plugin(id);
        placeholderOwners.add(data);
        return data;
    }

    private static PluginData plugin(String id) {
        PluginData data = mock(PluginData.class);
        when(data.id()).thenReturn(id);
        return data;
    }

    private static Field translationField(String name) throws NoSuchFieldException {
        Field field = PluginTranslations.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
