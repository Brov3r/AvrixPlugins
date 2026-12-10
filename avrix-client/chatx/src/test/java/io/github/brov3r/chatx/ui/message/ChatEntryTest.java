package io.github.brov3r.chatx.ui.message;

import com.avrix.api.localization.PluginTranslations;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import zombie.core.Translator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatEntryTest {
    @Test
    void optionalPrefixAndSuffixAreNormalizedToEmptyStrings() {
        ChatEntry message = new ChatEntry(ChatEntry.Role.PLAYER, "12:30",
                ChatEntry.Level.SAY, null, null, "Bob", "hello");

        assertThat(message.prefix()).isEmpty();
        assertThat(message.suffix()).isEmpty();
    }

    @Test
    void allFieldsAreExposedUnchanged() {
        ChatEntry message = new ChatEntry(ChatEntry.Role.ADMIN, "09:05",
                ChatEntry.Level.ADMIN, "[Staff]", "!", "Alice", "hi there");

        assertThat(message.role()).isEqualTo(ChatEntry.Role.ADMIN);
        assertThat(message.time()).isEqualTo("09:05");
        assertThat(message.level()).isEqualTo(ChatEntry.Level.ADMIN);
        assertThat(message.prefix()).isEqualTo("[Staff]");
        assertThat(message.suffix()).isEqualTo("!");
        assertThat(message.author()).isEqualTo("Alice");
        assertThat(message.text()).isEqualTo("hi there");
    }

    @Test
    void requiredFieldsRejectNull() {
        assertThatThrownBy(() -> new ChatEntry(null, "12:00", ChatEntry.Level.SAY,
                "", "", "Bob", "text")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ChatEntry(ChatEntry.Role.PLAYER, null,
                ChatEntry.Level.SAY, "", "", "Bob", "text")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ChatEntry(ChatEntry.Role.PLAYER, "12:00", null,
                "", "", "Bob", "text")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ChatEntry(ChatEntry.Role.PLAYER, "12:00",
                ChatEntry.Level.SAY, "", "", null, "text")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ChatEntry(ChatEntry.Role.PLAYER, "12:00",
                ChatEntry.Level.SAY, "", "", "Bob", null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void levelLabelsMatchTheComposerStrings() throws IOException {
        Map<String, String> ui = Translator.getUI();
        Map<String, String> previous = new HashMap<>(ui);
        try (var stream = getClass().getResourceAsStream("/lang/en.json")) {
            assertThat(stream).isNotNull();
            JSONObject catalog = new JSONObject(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            catalog.keySet().forEach(key -> ui.put(PluginTranslations.key("chatx", key), catalog.getString(key)));
            assertEnglishLabels();
        } finally {
            ui.clear();
            ui.putAll(previous);
        }
    }

    private static void assertEnglishLabels() {
        assertThat(ChatEntry.Level.values()).hasSize(7);
        assertThat(ChatEntry.Level.ALL.label()).isEqualTo("ALL");
        assertThat(ChatEntry.Level.SAY.label()).isEqualTo("Say");
        assertThat(ChatEntry.Level.ADMIN.label()).isEqualTo("Admin");
        assertThat(ChatEntry.Level.SAFEHOUSE.label()).isEqualTo("Safehouse");
        assertThat(ChatEntry.Level.FACTION.label()).isEqualTo("Faction");
        assertThat(ChatEntry.Level.WHISPER.label()).isEqualTo("Whisper");
        assertThat(ChatEntry.Level.YELL.label()).isEqualTo("Yell");
    }

    @Test
    void rolesExposeDistinctColorsAndIcons() {
        assertThat(ChatEntry.Role.values()).allSatisfy(role -> {
            assertThat(role.iconName()).isNotBlank();
            assertThat(role.color()).isNotNull();
        });
        assertThat(Arrays.stream(ChatEntry.Role.values()).map(ChatEntry.Role::iconName).toList())
                .doesNotHaveDuplicates();
        assertThat(Arrays.stream(ChatEntry.Role.values()).map(role -> role.color().toRgba()).toList())
                .doesNotHaveDuplicates();
    }
}
