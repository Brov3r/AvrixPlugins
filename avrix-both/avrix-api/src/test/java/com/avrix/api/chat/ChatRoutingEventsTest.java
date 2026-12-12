package com.avrix.api.chat;

import com.avrix.api.chat.ChatMessageRouted.Source;
import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.chat.ChatMessage;
import zombie.network.chat.ChatType;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatRoutingEventsTest {
    private final Object monitor = new Object();
    private final List<ChatMessageRouted> events = new ArrayList<>();
    private final List<Boolean> monitorStates = new ArrayList<>();
    private final List<Thread> listenerThreads = new ArrayList<>();

    @BeforeEach
    void registerListener() {
        EventManager.register(this);
    }

    @AfterEach
    void unregisterListener() {
        EventManager.unregister(this);
    }

    @Test
    void publishesOneProcessedSnapshotPerRouteOutsideTheChatMonitorOnTheCallersThread() {
        ChatMessage processed = message("Survivor", "A *** warning");
        ChatRoutingEvents.observePlayerPacket(monitor, () -> {
            synchronized (monitor) {
                ChatRoutingEvents.forwardPlayerMessage(processed, () -> {
                    ChatRoutingEvents.playerRouted(ChatType.shout, processed);
                    ChatRoutingEvents.playerRouted(ChatType.shout, processed);
                });
                when(processed.getText()).thenReturn("Mutated after routing");
                ChatRoutingEvents.announcementRouted(monitor, message("Moderator", "Restart soon"));
                assertThat(events).isEmpty();
            }
        });

        assertThat(events).containsExactly(
                new ChatMessageRouted("Survivor", ChatType.shout, Source.PLAYER, "A *** warning"),
                new ChatMessageRouted("Moderator", ChatType.server, Source.SERVER_ANNOUNCEMENT, "Restart soon"));
        assertThat(monitorStates).containsExactly(false, false);
        assertThat(listenerThreads).containsExactly(Thread.currentThread(), Thread.currentThread());
    }

    @Test
    void reportsRestrictedChannelRoutesWithoutReadingTheirAuthorOrText() {
        ChatMessage whisper = mock(ChatMessage.class);
        ChatRoutingEvents.observePlayerPacket(monitor, () -> {
            synchronized (monitor) {
                ChatRoutingEvents.forwardPlayerMessage(whisper,
                        () -> ChatRoutingEvents.playerRouted(ChatType.whisper, whisper));
                ChatRoutingEvents.forwardPlayerMessage(whisper,
                        () -> ChatRoutingEvents.playerRouted(ChatType.faction, whisper));
            }
        });

        assertThat(events).containsExactly(
                new ChatMessageRouted(null, ChatType.whisper, Source.PLAYER, null),
                new ChatMessageRouted(null, ChatType.faction, Source.PLAYER, null));
        verify(whisper, never()).getAuthor();
        verify(whisper, never()).getText();
    }

    @Test
    void ignoresUnroutedPacketsDiscordAndBroadcastCommandReplies() {
        ChatMessage discord = message("Bridge", "Discord");
        ChatMessage unrouted = message("Survivor", "No member routing");
        ChatRoutingEvents.observePlayerPacket(monitor, () -> {
            synchronized (monitor) {
                ChatRoutingEvents.forwardPlayerMessage(unrouted,
                        () -> ChatRoutingEvents.playerRouted(ChatType.general, discord));
            }
        });
        ChatRoutingEvents.playerRouted(ChatType.general, message("Survivor", "Outside a player packet"));
        ChatRoutingEvents.forwardCommandReply(
                () -> ChatRoutingEvents.announcementRouted(monitor, message("Server", "Rolled a 3")));
        assertThat(events).isEmpty();

        ChatMessage announcement = message("Server", "Restart in five minutes");
        when(announcement.isServerAuthor()).thenReturn(true);
        ChatRoutingEvents.announcementRouted(monitor, announcement);
        assertThat(events).containsExactly(
                new ChatMessageRouted(null, ChatType.server, Source.SERVER_ANNOUNCEMENT, "Restart in five minutes"));
    }

    @SubscribeEvent(AvrixEvents.CHAT_MESSAGE_ROUTED)
    void onRouted(ChatMessageRouted context) {
        events.add(context);
        monitorStates.add(Thread.holdsLock(monitor));
        listenerThreads.add(Thread.currentThread());
    }

    private static ChatMessage message(String author, String text) {
        ChatMessage message = mock(ChatMessage.class);
        when(message.getAuthor()).thenReturn(author);
        when(message.getText()).thenReturn(text);
        return message;
    }
}
