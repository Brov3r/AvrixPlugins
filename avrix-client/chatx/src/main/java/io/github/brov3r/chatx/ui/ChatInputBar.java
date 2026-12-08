package io.github.brov3r.chatx.ui;

import io.github.brov3r.chatx.ui.message.ChatEntry;
import io.github.brov3r.chatx.ui.widget.ChatLevelSelector;

import com.lixui.geometry.Rect;
import com.lixui.geometry.Size;
import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.Widget;
import com.lixui.widget.layout.LayoutContainer;

/**
 * Composer row with a level selector, text input, actions and a resize grip.
 */
final class ChatInputBar extends LayoutContainer {
    private static final float PADDING = 4;
    private static final float GAP = 4;
    private static final float BUTTON_SIZE = 28;
    private static final float LEVEL_WIDTH = 104;
    private static final float LEVEL_MIN_WIDTH = 92;
    private static final float GRIP_SIZE = 14;

    private final ChatLevelSelector level;
    private final Widget recipient;
    private final Widget composer;
    private final Widget send;
    private final Widget settings;
    private final Widget grip;

    /**
     * Creates the composer row.
     *
     * @param level    chat level selector
     * @param composer message input
     * @param send     send button
     * @param settings settings button
     * @param grip     resize grip
     */
    ChatInputBar(ChatLevelSelector level, Widget recipient, Widget composer, Widget send, Widget settings,
                 Widget grip) {
        this.level = level;
        this.recipient = recipient;
        this.composer = composer;
        this.send = send;
        this.settings = settings;
        this.grip = grip;
        add(level);
        add(recipient);
        add(composer);
        add(send);
        add(settings);
        add(grip);
    }

    /**
     * Reserves the button height plus row padding.
     *
     * @param constraints available and required dimensions
     * @return preferred row size
     */
    @Override
    protected Size onMeasure(LayoutConstraints constraints) {
        return new Size(constraints.maxWidth(), BUTTON_SIZE + PADDING * 2 + recipientHeight());
    }

    private float recipientHeight() {
        return level.isVisible() && level.selectedLevel() == ChatEntry.Level.WHISPER ? BUTTON_SIZE + GAP : 0;
    }

    /**
     * Places the controls so the settings button and resize grip always stay inside the window.
     */
    @Override
    protected void onLayout() {
        float height = bounds().height();
        float extra = recipientHeight();
        recipient.setVisible(extra > 0);
        if (extra > 0) {
            recipient.layout(new Rect(PADDING, PADDING, Math.max(0, bounds().width() - PADDING * 2), BUTTON_SIZE));
        }
        float buttonY = (height + extra - BUTTON_SIZE) / 2;
        float levelWidth = Math.clamp(bounds().width() * 0.3f, LEVEL_MIN_WIDTH, LEVEL_WIDTH);
        float gripX = Math.max(PADDING, bounds().width() - GRIP_SIZE - PADDING);
        float settingsX = Math.max(PADDING, gripX - GAP - BUTTON_SIZE);
        float sendX = Math.max(PADDING, settingsX - GAP - BUTTON_SIZE);
        float composerX = level.isVisible() ? PADDING + levelWidth + GAP : PADDING;
        float composerWidth = Math.max(0, sendX - GAP - composerX);

        level.layout(new Rect(PADDING, buttonY, levelWidth, BUTTON_SIZE));
        composer.layout(new Rect(composerX, buttonY, composerWidth, BUTTON_SIZE));
        send.layout(new Rect(sendX, buttonY, BUTTON_SIZE, BUTTON_SIZE));
        settings.layout(new Rect(settingsX, buttonY, BUTTON_SIZE, BUTTON_SIZE));
        grip.layout(new Rect(gripX, Math.max(0, height - GRIP_SIZE - PADDING), GRIP_SIZE, GRIP_SIZE));
    }
}
