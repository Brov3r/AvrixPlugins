package io.github.brov3r.chatx.ui;

import io.github.brov3r.chatx.i18n.ChatLocale;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import io.github.brov3r.chatx.ui.widget.ChatLevelSelector;

import com.lixui.geometry.Rect;
import com.lixui.geometry.Size;
import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.Widget;
import com.lixui.widget.control.Label;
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
    private static final float SLOW_MODE_HEIGHT = 18;
    private static final float MIN_COMPOSER_WIDTH = 80;

    static final float MINIMUM_WIDTH = 2 * PADDING + LEVEL_MIN_WIDTH + 4 * GAP + 2 * BUTTON_SIZE
            + GRIP_SIZE + MIN_COMPOSER_WIDTH;

    private final ChatLevelSelector level;
    private final Widget recipient;
    private final Label slowMode = new Label();
    private final Widget composer;
    private final Widget send;
    private final Widget settings;
    private final Widget grip;
    private long slowModeSeconds = -1;

    /**
     * Creates the composer row.
     *
     * @param level     chat level selector
     * @param recipient recipient selector shown for whispers
     * @param composer  message input
     * @param send      send button
     * @param settings  settings button
     * @param grip      resize grip
     */
    ChatInputBar(ChatLevelSelector level, Widget recipient, Widget composer, Widget send, Widget settings,
                 Widget grip) {
        this.level = level;
        this.recipient = recipient;
        this.composer = composer;
        this.send = send;
        this.settings = settings;
        this.grip = grip;
        slowMode.setAutoSize(false);
        slowMode.setWrap(false);
        slowMode.setVisible(false);
        add(level);
        add(recipient);
        add(slowMode);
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
        return new Size(constraints.maxWidth(),
                BUTTON_SIZE + PADDING * 2 + recipientHeight() + slowModeHeight());
    }

    private float recipientHeight() {
        return level.isVisible() && level.selectedLevel() == ChatEntry.Level.WHISPER ? BUTTON_SIZE + GAP : 0;
    }

    private float slowModeHeight() {
        return slowMode.isVisible() ? SLOW_MODE_HEIGHT + GAP : 0;
    }

    /**
     * Updates the countdown shown above the composer.
     * The label is only rewritten when the displayed second changes.
     *
     * @param nextMessageTime moment in milliseconds when the next message becomes available
     * @param now             current time in milliseconds
     */
    void updateSlowMode(long nextMessageTime, long now) {
        long seconds = nextMessageTime <= now ? 0 : Math.ceilDiv(nextMessageTime - now, 1000L);
        if (seconds == slowModeSeconds) {
            return;
        }
        slowModeSeconds = seconds;
        slowMode.setVisible(seconds > 0);
        if (seconds > 0) {
            slowMode.setText(ChatLocale.tr("composer.slowMode") + ": " + seconds);
        }
    }

    /**
     * Places the optional recipient and slow-mode rows above the controls so the settings button and
     * resize grip stay inside the window without overlapping the other widgets.
     */
    @Override
    protected void onLayout() {
        float width = bounds().width();
        float height = bounds().height();
        float recipientExtra = recipientHeight();
        float slowModeExtra = slowModeHeight();
        recipient.setVisible(recipientExtra > 0);
        if (recipientExtra > 0) {
            recipient.layout(new Rect(PADDING, PADDING, Math.max(0, width - PADDING * 2), BUTTON_SIZE));
        }
        float buttonY = (height + recipientExtra + slowModeExtra - BUTTON_SIZE) / 2;
        if (slowModeExtra > 0) {
            slowMode.layout(new Rect(PADDING, Math.max(PADDING, buttonY - GAP - SLOW_MODE_HEIGHT),
                    Math.max(0, width - PADDING * 2), SLOW_MODE_HEIGHT));
        } else {
            slowMode.setBounds(Rect.EMPTY);
        }
        float levelWidth = level.isVisible()
                ? Math.clamp(width * 0.3f, LEVEL_MIN_WIDTH, LEVEL_WIDTH) : 0;
        float gripX = Math.max(PADDING, width - GRIP_SIZE - PADDING);
        boolean gripVisible = gripX - GAP - BUTTON_SIZE >= PADDING;
        grip.setVisible(gripVisible);
        float settingsX = gripVisible
                ? gripX - GAP - BUTTON_SIZE
                : Math.max(PADDING, width - PADDING - BUTTON_SIZE);
        float sendX = Math.max(PADDING, settingsX - GAP - BUTTON_SIZE);
        float composerX = PADDING + levelWidth + (level.isVisible() ? GAP : 0);
        float composerWidth = Math.max(0, sendX - GAP - composerX);
        if (level.isVisible() && composerWidth <= 0) {
            levelWidth = Math.max(0, sendX - GAP - PADDING - GAP);
            composerX = PADDING + levelWidth + GAP;
            composerWidth = Math.max(0, sendX - GAP - composerX);
        }

        level.layout(new Rect(PADDING, buttonY, levelWidth, BUTTON_SIZE));
        composer.layout(new Rect(composerX, buttonY, composerWidth, BUTTON_SIZE));
        send.layout(new Rect(sendX, buttonY, BUTTON_SIZE, BUTTON_SIZE));
        settings.layout(new Rect(settingsX, buttonY, BUTTON_SIZE, BUTTON_SIZE));
        grip.layout(new Rect(gripX, Math.max(0, height - GRIP_SIZE - PADDING), GRIP_SIZE, GRIP_SIZE));
    }
}
