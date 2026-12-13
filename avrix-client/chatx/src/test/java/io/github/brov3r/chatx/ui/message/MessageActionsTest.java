package io.github.brov3r.chatx.ui.message;

import com.lixui.widget.Widget;
import com.lixui.widget.overlay.ContextMenu;
import io.github.brov3r.chatx.i18n.ChatLocale;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class MessageActionsTest {

    @Test
    void replyTargetUsesTheAuthorForPlayerAndAdminMessages() {
        assertThat(MessageActions.replyTarget(player("Alice"))).isEqualTo("Alice");
        assertThat(MessageActions.replyTarget(admin("Bob"))).isEqualTo("Bob");
    }

    @Test
    void replyTargetIsEmptyForSystemRadioAndMissingAuthors() {
        assertThat(MessageActions.replyTarget(server())).isEmpty();
        assertThat(MessageActions.replyTarget(radio())).isEmpty();
        assertThat(MessageActions.replyTarget(player("   "))).isEmpty();
        assertThat(MessageActions.replyTarget(admin(""))).isEmpty();
    }

    @Test
    void replyTargetUsesTheRecipientOnlyForOutgoingWhispers() {
        ChatEntry outgoing = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.WHISPER,
                "", "", "Alice", "hello", "Bob");
        ChatEntry incoming = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.WHISPER,
                "", "", "Carol", "hello");

        assertThat(MessageActions.replyTarget(outgoing)).isEqualTo("Bob");
        assertThat(MessageActions.replyTarget(incoming)).isEqualTo("Carol");
    }

    @Test
    void replyToInvokesTheReplyConsumerExactlyOnce() {
        List<String> targets = new ArrayList<>();
        MessageActions actions = new MessageActions(targets::add, () -> true);

        assertThat(actions.replyTo(player("Alice"))).isTrue();
        assertThat(targets).containsExactly("Alice");
    }

    @Test
    void replyToSkipsUnavailableRepliesAndMessagesWithoutATarget() {
        List<String> targets = new ArrayList<>();
        MessageActions disabled = new MessageActions(targets::add, () -> false);
        MessageActions enabled = new MessageActions(targets::add, () -> true);

        assertThat(disabled.replyTo(player("Alice"))).isFalse();
        assertThat(enabled.replyTo(server())).isFalse();
        assertThat(enabled.replyTo(radio())).isFalse();
        assertThat(enabled.replyTo(player(""))).isFalse();
        assertThat(targets).isEmpty();
    }

    @Test
    void missingReplyCallbackDisablesRepliesAndTheReplyAction() {
        MessageActions actions = new MessageActions(null, () -> true);
        ContextMenu menu = actions.menu(new TestWidget(), player("Alice"), "hello");

        assertThat(item(menu, "action.reply").isEnabled()).isFalse();
        assertThat(actions.replyTo(player("Alice"))).isFalse();
    }

    @Test
    void menuOmitsReplyAndUsernameCopyForSystemMessages() {
        MessageActions actions = new MessageActions(target -> {
        }, () -> true);
        List<String> copyActions = List.of(
                ChatLocale.tr("action.copyText"),
                ChatLocale.tr("action.copyLine"));

        assertThat(labels(actions.menu(new TestWidget(), server(), "server text")))
                .containsExactlyElementsOf(copyActions);
        assertThat(labels(actions.menu(new TestWidget(), radio(), "radio text")))
                .containsExactlyElementsOf(copyActions);
    }

    @Test
    void menuOffersUsernameCopyForPlayerAndAdminAuthors() {
        MessageActions actions = new MessageActions(target -> {
        }, () -> true);

        assertThat(labels(actions.menu(new TestWidget(), player("Alice"), "hello")))
                .contains(ChatLocale.tr("action.copyAuthor"));
        assertThat(labels(actions.menu(new TestWidget(), admin("Bob"), "hello")))
                .contains(ChatLocale.tr("action.copyAuthor"));
        assertThat(labels(actions.menu(new TestWidget(), player(""), "hello")))
                .doesNotContain(ChatLocale.tr("action.copyAuthor"));
    }

    @Test
    void menuDisablesTheReplyActionWhenRepliesAreUnavailable() {
        AtomicBoolean allowed = new AtomicBoolean(false);
        MessageActions actions = new MessageActions(target -> {
        }, allowed::get);
        ContextMenu menu = actions.menu(new TestWidget(), player("Alice"), "hello");

        assertThat(item(menu, "action.reply").isEnabled()).isFalse();
    }

    @Test
    void replyActionRechecksAvailabilityBeforeInvokingTheConsumer() {
        AtomicBoolean allowed = new AtomicBoolean(true);
        List<String> targets = new ArrayList<>();
        MessageActions actions = new MessageActions(targets::add, allowed::get);
        ContextMenu menu = actions.menu(new TestWidget(), player("Alice"), "hello");
        ContextMenu.Item reply = item(menu, "action.reply");

        assertThat(reply.isEnabled()).isTrue();

        allowed.set(false);
        reply.action().run();
        assertThat(targets).isEmpty();

        allowed.set(true);
        reply.action().run();
        assertThat(targets).containsExactly("Alice");
    }

    @Test
    void replyActionUsesTheRecipientForOutgoingWhispers() {
        List<String> targets = new ArrayList<>();
        MessageActions actions = new MessageActions(targets::add, () -> true);
        ChatEntry outgoing = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.WHISPER,
                "", "", "Alice", "hello", "Bob");
        ContextMenu menu = actions.menu(new TestWidget(), outgoing, "hello");

        item(menu, "action.reply").action().run();

        assertThat(targets).containsExactly("Bob");
    }

    @Test
    void fullLineCombinesMetadataWithThePlainBody() {
        ChatEntry message = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.SAY,
                "[P]", "!", "Alice", "<RGB:1,0,0>hello", "");

        String line = MessageActions.fullLine(message, "hello");

        assertThat(line).isEqualTo("12:00 (" + message.level().label() + ") [P] Alice !: hello");
        assertThat(line).doesNotContain("<", ">");
    }

    @Test
    void fullLineKeepsOriginalMetadataForAGroupedContinuation() {
        ChatEntry whisper = new ChatEntry(ChatEntry.Role.PLAYER, "09:15", ChatEntry.Level.WHISPER,
                "", "", "Alice", "<b>tag</b>", "Bob");

        String line = MessageActions.fullLine(whisper, "continuation");

        assertThat(line).isEqualTo("09:15 (" + whisper.level().label() + " • Bob) Alice: continuation");
        assertThat(line).doesNotContain("<b>", "</b>");
    }

    @Test
    void fullLineSkipsBlankOptionalFieldsWithoutExtraDelimiters() {
        ChatEntry message = new ChatEntry(ChatEntry.Role.PLAYER, "", ChatEntry.Level.SAY,
                "", "", "Alice", "hello");

        assertThat(MessageActions.fullLine(message, "hello"))
                .isEqualTo("(" + message.level().label() + ") Alice: hello");
    }

    @Test
    void fullLineSeparatesTheBodyFromMetadataWithoutAnAuthor() {
        ChatEntry message = new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.SAY,
                "", "", "", "hello");
        String body = "  hello  ";

        assertThat(MessageActions.fullLine(message, body))
                .isEqualTo("12:00 (" + message.level().label() + ") " + body);
    }

    private static List<String> labels(ContextMenu menu) {
        return menu.items().stream().map(ContextMenu.Item::label).toList();
    }

    private static ContextMenu.Item item(ContextMenu menu, String key) {
        String label = ChatLocale.tr(key);
        return menu.items().stream()
                .filter(item -> item.label().equals(label))
                .findFirst()
                .orElseThrow();
    }

    private static ChatEntry player(String author) {
        return new ChatEntry(ChatEntry.Role.PLAYER, "12:00", ChatEntry.Level.SAY,
                "", "", author, "hello");
    }

    private static ChatEntry admin(String author) {
        return new ChatEntry(ChatEntry.Role.ADMIN, "12:00", ChatEntry.Level.ADMIN,
                "", "", author, "hello");
    }

    private static ChatEntry server() {
        return new ChatEntry(ChatEntry.Role.SERVER, "12:00", ChatEntry.Level.ALL,
                "", "", "Server", "server text");
    }

    private static ChatEntry radio() {
        return new ChatEntry(ChatEntry.Role.RADIO, "12:00", ChatEntry.Level.SAY,
                "", "", "Dispatch", "radio text");
    }

    private static final class TestWidget extends Widget {
    }
}
