package io.github.brov3r.chatx.event;

import io.github.brov3r.chatx.ui.message.ChatEntry;
import io.github.brov3r.chatx.ui.message.ChatMentions;
import org.junit.jupiter.api.Test;
import zombie.network.chat.ChatType;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MentionNotificationTest {
    @Test
    void duplicateMentionsStillNotify() {
        ChatEntry entry = entry(ChatEntry.Role.PLAYER, "alice", "look @bob @bob, here");

        assertThat(ChatEventHandler.shouldNotify(entry, "bob")).isTrue();
    }

    @Test
    void adminMessagesCanNotify() {
        ChatEntry entry = entry(ChatEntry.Role.ADMIN, "alice", "please check @bob");

        assertThat(ChatEventHandler.shouldNotify(entry, "bob")).isTrue();
    }

    @Test
    void ownMessagesDoNotNotify() {
        ChatEntry entry = entry(ChatEntry.Role.PLAYER, "Bob", "hello @bob");

        assertThat(ChatEventHandler.shouldNotify(entry, "bob")).isFalse();
    }

    @Test
    void radioMessagesDoNotNotify() {
        ChatEntry entry = entry(ChatEntry.Role.RADIO, "alice", "hello @bob");

        assertThat(ChatEventHandler.shouldNotify(entry, "bob")).isFalse();
    }

    @Test
    void serverMessagesDoNotNotify() {
        ChatEntry entry = entry(ChatEntry.Role.SERVER, "alice", "hello @bob");

        assertThat(ChatEventHandler.shouldNotify(entry, "bob")).isFalse();
    }

    @Test
    void messagesWithoutMentionDoNotNotify() {
        ChatEntry entry = entry(ChatEntry.Role.PLAYER, "alice", "hello there");

        assertThat(ChatEventHandler.shouldNotify(entry, "bob")).isFalse();
    }

    @Test
    void bareNameWithAnotherCaseAndTrailingCommaNotifies() {
        ChatEntry entry = entry(ChatEntry.Role.PLAYER, "alice", "Hi, Bob, are you there?");

        assertThat(ChatEventHandler.shouldNotify(entry, "bob")).isTrue();
    }

    @Test
    void nameSubstringDoesNotNotify() {
        ChatEntry entry = entry(ChatEntry.Role.PLAYER, "alice", "Bobby is here");

        assertThat(ChatEventHandler.shouldNotify(entry, "bob")).isFalse();
    }

    @Test
    void longerKnownNameTakesPriorityOverShortOne() {
        ChatEntry entry = entry(ChatEntry.Role.PLAYER, "alice", "Bob Smith, hi");
        ChatMentions mentions = ChatMentions.forPlayers(Set.of("Bob", "Bob Smith"));

        assertThat(ChatEventHandler.shouldNotify(entry, "Bob", mentions)).isFalse();
    }

    @Test
    void blankUsernameDoesNotNotify() {
        ChatEntry entry = entry(ChatEntry.Role.PLAYER, "alice", "hello @bob");

        assertThat(ChatEventHandler.shouldNotify(entry, " ")).isFalse();
    }

    @Test
    void realPlayerNamesAreNotReplacedByAliases() {
        assertThat(ChatEventHandler.authorFor(false, ChatType.general, "Server")).isEqualTo("Server");
        assertThat(ChatEventHandler.authorFor(false, ChatType.admin, "Radio")).isEqualTo("Radio");
        assertThat(ChatEventHandler.authorFor(false, ChatType.say, "System")).isEqualTo("System");
    }

    private static ChatEntry entry(ChatEntry.Role role, String author, String text) {
        return new ChatEntry(role, "12:00", ChatEntry.Level.ALL, "", "", author, text);
    }
}
