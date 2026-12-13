package io.github.brov3r.chatx.ui.message;

import com.avrix.api.config.Config;
import io.github.brov3r.chatx.config.ChatXConfig;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LinkActionsTest {
    private static final URI LINK = URI.create("https://example.com/forum/thread?id=42#post-7");

    @Test
    void linksOpenEvenWhenWhispersAreUnavailable() {
        List<URI> opened = new ArrayList<>();
        MessageActions actions = new MessageActions(null, () -> false, opened::add);

        assertThat(actions.canOpenLinks()).isTrue();
        assertThat(actions.canReplyTo(player())).isFalse();
        assertThat(actions.openLink(LINK)).isTrue();
        assertThat(opened).containsExactly(LINK);
    }

    @Test
    void linkOpensOnlyAfterItsRenderedSpanIsClicked(@TempDir Path temp) {
        List<URI> opened = new ArrayList<>();
        List<String> replies = new ArrayList<>();
        MessageActions actions = new MessageActions(replies::add, () -> true, opened::add);
        ChatMessageLine line = new ChatMessageLine(player("Alice",
                "one.com and https://example.com/forum/thread?id=42#post-7"), settings(temp));
        int spanIndex = line.widget().spans().size() - 1;
        assertThat(spanIndex).isGreaterThanOrEqualTo(0);

        int linkIndex = line.linkAtSpan(spanIndex);
        assertThat(linkIndex).isEqualTo(1);

        line.setHoveredLink(linkIndex);
        assertThat(opened).isEmpty();
        assertThat(replies).isEmpty();

        assertThat(actions.openLink(line.linkTarget(linkIndex))).isTrue();
        assertThat(opened).containsExactly(LINK);
        assertThat(replies).isEmpty();
    }

    @Test
    void openLinkRejectsNonWebAndOpaqueTargets() {
        List<URI> opened = new ArrayList<>();
        MessageActions actions = new MessageActions(null, () -> false, opened::add);

        assertThat(actions.openLink(URI.create("ftp://example.com/file"))).isFalse();
        assertThat(actions.openLink(URI.create("mailto:user@example.com"))).isFalse();
        assertThat(actions.openLink(URI.create("javascript:alert(1)"))).isFalse();
        assertThat(actions.openLink(URI.create("file:///C:/secret.txt"))).isFalse();
        assertThat(opened).isEmpty();
    }

    @Test
    void openLinkRejectsMissingTargetsHostsAndUserInfo() {
        List<URI> opened = new ArrayList<>();
        MessageActions actions = new MessageActions(null, () -> false, opened::add);

        assertThat(actions.openLink(null)).isFalse();
        assertThat(actions.openLink(URI.create("https:///missing-host"))).isFalse();
        assertThat(actions.openLink(URI.create("https://user:secret@example.com/path"))).isFalse();
        assertThat(opened).isEmpty();
    }

    @Test
    void absentLinkConsumerDisablesLinkOpeningInBothConstructors() {
        MessageActions disabled = new MessageActions(null, () -> false, null);
        MessageActions legacy = new MessageActions(null, () -> true);

        assertThat(disabled.canOpenLinks()).isFalse();
        assertThat(disabled.openLink(LINK)).isFalse();
        assertThat(legacy.canOpenLinks()).isFalse();
        assertThat(legacy.openLink(LINK)).isFalse();
    }

    private static ChatEntry player() {
        return player("Alice", "hello");
    }

    private static ChatEntry player(String author, String text) {
        return new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.SAY,
                "", "", author, text);
    }

    private static ChatDisplaySettings settings(Path temp) {
        return new ChatDisplaySettings(new Config<>(temp.resolve("chat.yml"), ChatXConfig.class).load());
    }
}
