package io.github.brov3r.richmessages.text;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TemplateRendererTest {

    @Test
    void replacesKnownPlaceholdersCaseInsensitively() {
        String rendered = TemplateRenderer.render(
                "<player> killed <VICTIM> for <online> players",
                Map.of("PLAYER", "Alice", "VICTIM", "Bob", "ONLINE", "7"));

        assertThat(rendered).isEqualTo("Alice killed Bob for 7 players");
    }

    @Test
    void leavesUnknownNativeTagsIntact() {
        String rendered = TemplateRenderer.render(
                "<PLAYER><LINE><RGB:1,0,0>danger",
                Map.of("PLAYER", "Alice"));

        assertThat(rendered).isEqualTo("Alice<LINE><RGB:1,0,0>danger");
    }

    @Test
    void normalizesEscapedNewlines() {
        assertThat(TemplateRenderer.render("one\\ntwo", Map.of()))
                .isEqualTo("one\ntwo");
        assertThat(TemplateRenderer.render("one\ntwo", Map.of()))
                .isEqualTo("one\ntwo");
    }

    @Test
    void neutralisesMarkupInsidePlaceholderValues() {
        String rendered = TemplateRenderer.render(
                "<PLAYER> <LINE>",
                Map.of("PLAYER", "<LINE><COLOR:red>x"));

        assertThat(rendered).isEqualTo("\uFF1CLINE\uFF1E\uFF1CCOLOR:red\uFF1Ex <LINE>");
    }

    @Test
    void neutralisesLineBreaksAndControlCharactersInsideValues() {
        String rendered = TemplateRenderer.render("<PLAYER>", Map.of("PLAYER", "a\r\nb\tc"));

        assertThat(rendered).doesNotContain("\r", "\n", "\t");
        assertThat(rendered).isEqualTo("a  b c");
    }

    @Test
    void keepsLiteralBackslashNInsidePlaceholderValues() {
        assertThat(TemplateRenderer.render("one\\n<PLAYER>", Map.of("PLAYER", "A\\nB")))
                .isEqualTo("one\nA\\nB");
    }

    @Test
    void preservesDollarSignsAndBackslashesInPlaceholderValues() {
        assertThat(TemplateRenderer.render("<PLAYER>", Map.of("PLAYER", "$100 C:\\temp")))
                .isEqualTo("$100 C:\\temp");
    }

    @Test
    void returnsEmptyTextForMissingTemplates() {
        assertThat(TemplateRenderer.render(null, Map.of())).isEmpty();
        assertThat(TemplateRenderer.render("", Map.of())).isEmpty();
    }

    @Test
    void keepsUnknownPlaceholdersUnchanged() {
        assertThat(TemplateRenderer.render("<PLAYER> <UNKNOWN>", Map.of("PLAYER", "Alice")))
                .isEqualTo("Alice <UNKNOWN>");
    }
}
