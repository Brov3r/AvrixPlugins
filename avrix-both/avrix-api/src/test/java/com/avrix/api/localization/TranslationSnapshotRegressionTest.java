package com.avrix.api.localization;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import zombie.core.Language;
import zombie.core.Translator;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Isolated
class TranslationSnapshotRegressionTest {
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
    }

    @AfterEach
    void restoreTranslations() throws IllegalAccessException {
        if (catalogs == null) {
            return;
        }
        try {
            catalogs.clear();
            catalogs.putAll(previousCatalogs);
            languagesField.set(null, previousLanguages);
            messagesField.set(null, previousMessages);
        } finally {
            if (previousPublishingUpdate == null) {
                publishingUpdate.remove();
            } else {
                publishingUpdate.set(previousPublishingUpdate);
            }
            Translator.language = previousLanguage;
            Translator.getUI().clear();
            Translator.getUI().putAll(previousUi);
        }
    }

    @Test
    void renderLookupKeepsThePreviousSnapshotUntilNativeReloadCompletes(@TempDir Path temp) throws Exception {
        String pluginId = "snapshot-render";
        String language = Translator.getDefaultLanguage().name();
        Path catalog = Files.writeString(temp.resolve(language + ".json"), """
                {"line":"Old %2 / %1%%<br>%3"}
                """);
        try (var renderer = Executors.newSingleThreadExecutor()) {
            PluginTranslations messages = PluginTranslations.load(plugin(pluginId), temp);
            PluginTranslations.onTranslationsLoaded();
            Translator.getUI().clear();
            Object[] arguments = {15.0, "%1", null};
            assertThat(renderer.submit(() -> messages.get("line", arguments)).get(5, TimeUnit.SECONDS))
                    .isEqualTo("Old %1 / 15%\n");
            assertThat(arguments).containsExactly(15.0, "%1", null);

            Files.writeString(catalog, "{\"line\":\"New %1\"}");
            PluginTranslations.replace(pluginId, language, catalog.toUri().toURL());
            PluginTranslations.onTranslationsLoaded();
            assertThat(renderer.submit(() -> messages.get("line", "text")).get(5, TimeUnit.SECONDS))
                    .isEqualTo("New text");
        }
    }

    @Test
    void rejectsMalformedUtf8AndIncompleteOrNonStandardJsonWithoutReplacingTheCatalog(@TempDir Path temp)
            throws IOException {
        String pluginId = "snapshot-invalid";
        String language = Translator.getDefaultLanguage().name();
        Path catalog = Files.writeString(temp.resolve(language + ".json"), "{\"line\":\"Keep\"}");
        PluginTranslations messages = PluginTranslations.load(plugin(pluginId), temp);
        PluginTranslations.onTranslationsLoaded();
        for (String invalid : List.of("{\"line\":\"Other\"} {}", "{\"line\":\"Other\"}\0",
                "{\"line\":\"Other\",}", "{\"line\":\"\\'\"}", "{\"line\":\"A\tB\"}")) {
            Files.writeString(catalog, invalid);
            assertThatThrownBy(() -> PluginTranslations.replace(pluginId, language, catalog.toUri().toURL()))
                    .isInstanceOf(IOException.class);
            assertThat(messages.get("line")).isEqualTo("Keep");
        }
        Files.write(catalog, new byte[] {'{', '"', 'x', '"', ':', '"', (byte) 0xc3, '(', '"', '}'});
        assertThatThrownBy(() -> PluginTranslations.replace(pluginId, language, catalog.toUri().toURL()))
                .isInstanceOf(IOException.class);
        assertThat(messages.get("line")).isEqualTo("Keep");

        Files.writeString(catalog, "{\"line\":\"Réparé \\u2713\"}");
        PluginTranslations.replace(pluginId, language, catalog.toUri().toURL());
        assertThat(messages.get("line")).isEqualTo("Réparé ✓");
    }

    @Test
    void publishesOneCompleteUpdateAndDoesNotReenterListeners(@TempDir Path temp) throws IOException {
        String pluginId = "snapshot-notification";
        String language = Translator.getDefaultLanguage().name();
        Path catalog = Files.writeString(temp.resolve(language + ".json"), "{\"line\":\"Old\",\"other\":\"Old\"}");
        PluginTranslations messages = PluginTranslations.load(plugin(pluginId), temp);
        List<String> notifications = new ArrayList<>();
        Thread caller = Thread.currentThread();
        Object listener = new Object() {
            @SubscribeEvent(AvrixEvents.TRANSLATIONS_UPDATED)
            void updated(String code) {
                if (Thread.currentThread() == caller) {
                    notifications.add(code + ":" + messages.get("line") + ":"
                            + Translator.getUI().get(PluginTranslations.key(pluginId, "other")));
                    if ("New".equals(messages.get("line"))) {
                        PluginTranslations.replaceKey(pluginId, code, "listener", "Applied");
                    }
                }
            }
        };
        EventManager.register(listener);
        try {
            PluginTranslations.onTranslationsLoaded();
            Files.writeString(catalog, "{\"line\":\"New\",\"other\":\"Also new\"}");
            PluginTranslations.replaceDirectory(pluginId, temp);
            PluginTranslations.replaceKey(pluginId, language, "line", "New");
            PluginTranslations.replaceKey(pluginId, "AVRIX_INACTIVE", "line", "Ignored for now");
            assertThat(notifications).containsExactly(
                    language + ":Old:Old", language + ":New:Also new");
            assertThat(messages.get("listener")).isEqualTo("Applied");
        } finally {
            EventManager.unregister(listener);
        }
    }

    private static Field translationField(String name) throws NoSuchFieldException {
        Field field = PluginTranslations.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static PluginData plugin(String id) {
        PluginData data = mock(PluginData.class);
        when(data.id()).thenReturn(id);
        return data;
    }
}
