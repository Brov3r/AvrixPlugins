package io.github.brov3r.chatx.ui.message;

import com.avrix.api.config.Config;
import com.lixui.graphics.Color;
import com.lixui.text.TextDecoration;
import com.lixui.widget.control.RichLabel;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChatLinkLineTest {
    private static final Color LINK = Color.hex("#70C4FF");
    private static final Color HOVER = Color.hex("#B4E5FF");

    @Test
    void detectsEveryOccurrenceAndKeepsPunctuationOutsideLinks(@TempDir Path temp) {
        String text = "see https://a.test/one, then https://b.test/two! again https://a.test/one.";
        ChatMessageLine line = line(temp, text);

        assertThat(line.linkCount()).isEqualTo(3);
        assertThat(line.linkTarget(0)).isEqualTo(URI.create("https://a.test/one"));
        assertThat(line.linkTarget(1)).isEqualTo(URI.create("https://b.test/two"));
        assertThat(line.linkTarget(2)).isEqualTo(URI.create("https://a.test/one"));
        assertThat(linkTexts(line)).containsExactly(
                "https://a.test/one", "https://b.test/two", "https://a.test/one");
        assertThat(line.plainText()).isEqualTo(text);
        assertThat(line.authorSpanIndex()).isGreaterThanOrEqualTo(0);
        assertThat(line.linkAtSpan(line.authorSpanIndex())).isEqualTo(-1);

        List<RichLabel.Span> spans = line.widget().spans();
        assertThat(spans)
                .filteredOn(span -> span.text().equals(",") || span.text().equals("!")
                        || span.text().equals("."))
                .isNotEmpty()
                .allMatch(span -> span.decoration() == TextDecoration.NONE);
    }

    @Test
    void hoveringOneLinkBrightensOnlyThatLinkWithoutReparsing(@TempDir Path temp) {
        ChatMessageLine line = line(temp, "https://a.test/one and https://b.test/two");
        int parsed = line.parseCount();

        line.setHoveredLink(0);

        List<RichLabel.Span> spans = line.widget().spans();
        for (int i = 0; i < spans.size(); i++) {
            if (line.linkAtSpan(i) >= 0) {
                assertThat(spans.get(i).decoration()).isEqualTo(TextDecoration.UNDERLINE);
            }
        }
        assertLinkColors(line, HOVER, LINK);
        assertThat(line.parseCount()).isEqualTo(parsed);

        line.refresh(null);

        assertThat(line.parseCount()).isEqualTo(parsed + 1);
        assertThat(line.linkCount()).isEqualTo(2);
        assertLinkColors(line, HOVER, LINK);

        line.setHoveredLink(-1);

        assertLinkColors(line, LINK, LINK);
        assertThat(line.parseCount()).isEqualTo(parsed + 1);
    }

    @Test
    void attachReusesParsedRunsUntilTheDefaultColorChanges(@TempDir Path temp) {
        ChatDisplaySettings settings = settings(temp);
        ChatMessageLine line = new ChatMessageLine(new ChatEntry(ChatEntry.Role.PLAYER, "12:00",
                ChatEntry.Level.SAY, "", "", "Alice", "see https://a.test/one now"), settings);
        int parsed = line.parseCount();
        URI target = line.linkTarget(0);

        line.attach(null);

        assertThat(line.parseCount()).isEqualTo(parsed);
        assertThat(line.plainText()).isEqualTo("see https://a.test/one now");
        assertThat(line.linkCount()).isEqualTo(1);
        assertThat(line.linkTarget(0)).isEqualTo(target);
        assertThat(line.widget().spans())
                .filteredOn(span -> span.text().equals("see "))
                .extracting(RichLabel.Span::color)
                .containsExactly(settings.textColor());

        Color updated = Color.hex("#00FF00");
        settings.setTextColor(updated);
        line.attach(null);

        assertThat(line.parseCount()).isEqualTo(parsed + 1);
        assertThat(line.widget().spans())
                .filteredOn(span -> span.text().equals("see "))
                .extracting(RichLabel.Span::color)
                .containsExactly(updated);
    }

    @Test
    void groupingKeepsLinksClickableWithTheirOriginalIndices(@TempDir Path temp) {
        ChatMessageLine line = line(temp, "https://a.test/one then https://b.test/two");
        int parsed = line.parseCount();

        line.setGrouped(true);

        assertThat(line.parseCount()).isEqualTo(parsed);
        assertThat(line.authorSpanIndex()).isEqualTo(-1);
        assertThat(line.linkCount()).isEqualTo(2);
        assertThat(line.linkTarget(0)).isEqualTo(URI.create("https://a.test/one"));
        assertThat(line.linkTarget(1)).isEqualTo(URI.create("https://b.test/two"));
        assertThat(linkTexts(line)).containsExactly("https://a.test/one", "https://b.test/two");
        assertLinkColors(line, LINK, LINK);

        line.setGrouped(false);

        assertThat(line.parseCount()).isEqualTo(parsed);
        assertThat(linkTexts(line)).containsExactly("https://a.test/one", "https://b.test/two");
    }

    @Test
    void longMarkupLinkKeepsItsTextAndWrapsInSmallChunks(@TempDir Path temp) {
        String url = "https://example.com/abcdefghijklmnopqrstuvwxyz0123456789";
        String markup = "<SIZE:large><RGB:1,0,0>" + url.substring(0, 30)
                + "<RGB:0,1,0>" + url.substring(30) + "<TEXT> tail";
        ChatMessageLine line = line(temp, markup);

        assertThat(line.plainText()).isEqualTo(url + " tail");
        assertThat(line.linkCount()).isEqualTo(1);
        assertThat(line.linkTarget(0)).isEqualTo(URI.create(url));
        assertThat(linkTexts(line)).containsExactly(url);

        List<RichLabel.Span> spans = line.widget().spans();
        int chunks = 0;
        for (int i = 0; i < spans.size(); i++) {
            RichLabel.Span span = spans.get(i);
            if (line.linkAtSpan(i) < 0) {
                continue;
            }
            chunks++;
            assertThat(span.text().codePointCount(0, span.text().length()))
                    .isLessThanOrEqualTo(12);
            assertThat(span.text()).doesNotContain(" ").doesNotContain("\n");
            assertThat(span.color()).isEqualTo(LINK);
            assertThat(span.decoration()).isEqualTo(TextDecoration.UNDERLINE);
        }
        assertThat(chunks).isGreaterThan(1);
        assertThat(spans.getLast().text()).isEqualTo(" tail");
        assertThat(spans.getLast().decoration()).isEqualTo(TextDecoration.NONE);
    }

    private static void assertLinkColors(ChatMessageLine line, Color first, Color second) {
        List<RichLabel.Span> spans = line.widget().spans();
        for (int i = 0; i < spans.size(); i++) {
            int linkIndex = line.linkAtSpan(i);
            if (linkIndex == 0) {
                assertThat(spans.get(i).color()).isEqualTo(first);
            } else if (linkIndex == 1) {
                assertThat(spans.get(i).color()).isEqualTo(second);
            } else {
                assertThat(spans.get(i).decoration()).isEqualTo(TextDecoration.NONE);
            }
        }
    }

    private static List<String> linkTexts(ChatMessageLine line) {
        StringBuilder[] builders = new StringBuilder[line.linkCount()];
        for (int i = 0; i < builders.length; i++) {
            builders[i] = new StringBuilder();
        }
        List<RichLabel.Span> spans = line.widget().spans();
        for (int i = 0; i < spans.size(); i++) {
            int linkIndex = line.linkAtSpan(i);
            if (linkIndex >= 0) {
                builders[linkIndex].append(spans.get(i).text());
            }
        }
        List<String> texts = new ArrayList<>(builders.length);
        for (StringBuilder builder : builders) {
            texts.add(builder.toString());
        }
        return texts;
    }

    private static ChatMessageLine line(Path temp, String text) {
        return new ChatMessageLine(new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.SAY,
                "", "", "Alice", text), settings(temp));
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
