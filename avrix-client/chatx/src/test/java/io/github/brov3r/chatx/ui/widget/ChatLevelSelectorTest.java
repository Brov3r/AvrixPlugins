package io.github.brov3r.chatx.ui.widget;

import io.github.brov3r.chatx.ui.message.ChatEntry;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChatLevelSelectorTest {
    private static final List<ChatEntry.Level> LEVELS = List.of(ChatEntry.Level.values());

    @Test
    void nextLevelFollowsTheDeclarationOrder() {
        assertThat(ChatLevelSelector.nextLevel(LEVELS, ChatEntry.Level.ALL))
                .isEqualTo(ChatEntry.Level.SAY);
        assertThat(ChatLevelSelector.nextLevel(LEVELS, ChatEntry.Level.SAY))
                .isEqualTo(ChatEntry.Level.ADMIN);
        assertThat(ChatLevelSelector.nextLevel(LEVELS, ChatEntry.Level.ADMIN))
                .isEqualTo(ChatEntry.Level.SAFEHOUSE);
        assertThat(ChatLevelSelector.nextLevel(LEVELS, ChatEntry.Level.SAFEHOUSE))
                .isEqualTo(ChatEntry.Level.FACTION);
        assertThat(ChatLevelSelector.nextLevel(LEVELS, ChatEntry.Level.FACTION))
                .isEqualTo(ChatEntry.Level.WHISPER);
    }

    @Test
    void lastLevelWrapsAroundToTheFirstOne() {
        assertThat(ChatLevelSelector.nextLevel(LEVELS, ChatEntry.Level.WHISPER))
                .isEqualTo(ChatEntry.Level.YELL);
        assertThat(ChatLevelSelector.nextLevel(LEVELS, ChatEntry.Level.YELL))
                .isEqualTo(ChatEntry.Level.ALL);
    }

    @Test
    void emptyLevelsKeepTheCurrentLevel() {
        assertThat(ChatLevelSelector.nextLevel(List.of(), ChatEntry.Level.SAY))
                .isEqualTo(ChatEntry.Level.SAY);
    }

    @Test
    void unknownCurrentLevelFallsBackToTheFirstAvailableOne() {
        assertThat(ChatLevelSelector.nextLevel(
                List.of(ChatEntry.Level.SAY, ChatEntry.Level.ADMIN), ChatEntry.Level.WHISPER))
                .isEqualTo(ChatEntry.Level.SAY);
    }
}
