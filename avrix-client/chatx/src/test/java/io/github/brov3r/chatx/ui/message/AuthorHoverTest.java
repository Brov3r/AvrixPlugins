package io.github.brov3r.chatx.ui.message;

import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;

import com.avrix.api.config.Config;
import com.lixui.text.TextDecoration;
import com.lixui.widget.control.RichLabel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AuthorHoverTest {

    @Test
    void underlinesOnlyTheAuthorSpanAndRestoresWithoutReparsing(@TempDir Path temp) {
        ChatMessageLine line = new ChatMessageLine(player("alex", "alex says hi"), settings(temp));
        int parseCount = line.parseCount();

        line.setAuthorHovered(true);

        List<RichLabel.Span> spans = line.widget().spans();
        int authorIndex = line.authorSpanIndex();
        assertThat(authorIndex).isGreaterThanOrEqualTo(0);
        assertThat(spans.get(authorIndex).text()).isEqualTo("alex");
        assertThat(spans.get(authorIndex).decoration()).isEqualTo(TextDecoration.UNDERLINE);
        assertThat(spans.stream()
                .filter(span -> span.decoration() == TextDecoration.UNDERLINE)
                .toList()).hasSize(1);
        assertThat(spans.stream()
                .filter(span -> span.text().contains("alex"))
                .toList()).hasSizeGreaterThan(1);
        assertThat(line.parseCount()).isEqualTo(parseCount);

        line.setAuthorHovered(false);

        assertThat(line.widget().spans())
                .allMatch(span -> span.decoration() == TextDecoration.NONE);
        assertThat(line.parseCount()).isEqualTo(parseCount);
    }

    @Test
    void groupingClearsAuthorHoverWithoutReparsing(@TempDir Path temp) {
        ChatMessageLine line = new ChatMessageLine(player("alex", "hello"), settings(temp));
        int parseCount = line.parseCount();
        line.setAuthorHovered(true);
        assertThat(line.widget().spans().get(line.authorSpanIndex()).decoration())
                .isEqualTo(TextDecoration.UNDERLINE);

        line.setGrouped(true);

        assertThat(line.authorSpanIndex()).isEqualTo(-1);
        assertThat(line.widget().spans())
                .allMatch(span -> span.decoration() == TextDecoration.NONE);
        assertThat(line.parseCount()).isEqualTo(parseCount);

        line.setGrouped(false);

        assertThat(line.authorSpanIndex()).isGreaterThanOrEqualTo(0);
        assertThat(line.widget().spans())
                .allMatch(span -> span.decoration() == TextDecoration.NONE);
        assertThat(line.parseCount()).isEqualTo(parseCount);
    }

    private static ChatEntry player(String author, String text) {
        return new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.ALL,
                "", "", author, text);
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
