package io.github.brov3r.chatx.ui;

import com.lixui.geometry.Size;
import com.lixui.graphics.Color;
import com.lixui.widget.LayoutConstraints;
import com.lixui.widget.Widget;
import com.lixui.widget.container.ScrollPanel;
import com.lixui.widget.control.Button;
import com.lixui.widget.control.CheckBox;
import com.lixui.widget.control.ColorPicker;
import com.lixui.widget.control.Label;
import com.lixui.widget.control.NumberStepper;
import com.lixui.widget.control.SegmentedButton;
import com.lixui.widget.control.Separator;
import com.lixui.widget.control.Slider;
import com.lixui.widget.layout.HBox;
import com.lixui.widget.layout.VBox;
import io.github.brov3r.chatx.i18n.ChatLocale;
import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import io.github.brov3r.chatx.settings.ChatFontSize;
import io.github.brov3r.chatx.ui.message.ChatEntry;
import io.github.brov3r.chatx.ui.widget.ChatColorPicker;
import io.github.brov3r.chatx.ui.widget.IconButton;
import io.github.brov3r.chatx.ui.widget.UiSupport;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;

/**
 * Scrollable settings sidebar opened next to the chat window.
 */
public final class ChatSettingsPanel extends ScrollPanel {
    private static final float PADDING = 6;
    private static final float GAP = 8;
    private static final float SCROLLBAR_GAP = 8;

    private final VBox body = new VBox();
    private final List<SettingRow> rows = new ArrayList<>();
    private final ChatDisplaySettings settings;
    private final Runnable settingsListener = this::refreshRows;
    private Runnable clearChatAction = () -> {
    };

    /**
     * Creates the settings sidebar bound to the shared display settings.
     *
     * @param settings settings model updated by the controls
     */
    public ChatSettingsPanel(ChatDisplaySettings settings) {
        this.settings = settings;
        setHorizontalScrollBarVisible(false);
        setScrollBarMargin(2);
        body.setPadding(PADDING);
        body.setGap(GAP);
        body.add(section(ChatLocale.tr("settings.appearance")));

        CheckBox showTime = toggle(ChatLocale.tr("settings.showTime"), settings.showTime(), settings::setShowTime);
        body.add(setting(ChatLocale.tr("settings.showTime"), showTime,
                () -> settings.showTime() == ChatDisplaySettings.DEFAULT_SHOW_TIME,
                () -> settings.setShowTime(ChatDisplaySettings.DEFAULT_SHOW_TIME),
                () -> showTime.setChecked(settings.showTime())));

        CheckBox showIcons = toggle(ChatLocale.tr("settings.showIcons"), settings.showIcons(),
                settings::setShowIcons);
        body.add(setting(ChatLocale.tr("settings.showIcons"), showIcons,
                () -> settings.showIcons() == ChatDisplaySettings.DEFAULT_SHOW_ICONS,
                () -> settings.setShowIcons(ChatDisplaySettings.DEFAULT_SHOW_ICONS),
                () -> showIcons.setChecked(settings.showIcons())));

        CheckBox showLevel = toggle(ChatLocale.tr("settings.showLevel"), settings.showLevel(),
                settings::setShowLevel);
        body.add(setting(ChatLocale.tr("settings.showLevel"), showLevel,
                () -> settings.showLevel() == ChatDisplaySettings.DEFAULT_SHOW_LEVEL,
                () -> settings.setShowLevel(ChatDisplaySettings.DEFAULT_SHOW_LEVEL),
                () -> showLevel.setChecked(settings.showLevel())));

        CheckBox showServerAuthor = toggle(ChatLocale.tr("settings.showServerAuthor"),
                settings.showServerAuthor(), settings::setShowServerAuthor);
        body.add(setting(ChatLocale.tr("settings.showServerAuthor"), showServerAuthor,
                () -> settings.showServerAuthor() == ChatDisplaySettings.DEFAULT_SHOW_SERVER_AUTHOR,
                () -> settings.setShowServerAuthor(ChatDisplaySettings.DEFAULT_SHOW_SERVER_AUTHOR),
                () -> showServerAuthor.setChecked(settings.showServerAuthor())));

        CheckBox showRadio = toggle(ChatLocale.tr("settings.showRadio"), settings.showRadio(),
                settings::setShowRadio);
        body.add(setting(ChatLocale.tr("settings.showRadio"), showRadio,
                () -> settings.showRadio() == ChatDisplaySettings.DEFAULT_SHOW_RADIO,
                () -> settings.setShowRadio(ChatDisplaySettings.DEFAULT_SHOW_RADIO),
                () -> showRadio.setChecked(settings.showRadio())));

        CheckBox showTitleBar = toggle(ChatLocale.tr("settings.showTitleBar"), settings.showTitleBar(),
                settings::setShowTitleBar);
        body.add(setting(ChatLocale.tr("settings.showTitleBar"), showTitleBar,
                () -> settings.showTitleBar() == ChatDisplaySettings.DEFAULT_SHOW_TITLE_BAR,
                () -> settings.setShowTitleBar(ChatDisplaySettings.DEFAULT_SHOW_TITLE_BAR),
                () -> showTitleBar.setChecked(settings.showTitleBar())));

        CheckBox groupMessages = toggle(ChatLocale.tr("settings.groupMessages"), settings.groupMessages(),
                settings::setGroupMessages);
        body.add(setting(ChatLocale.tr("settings.groupMessages"), groupMessages,
                () -> settings.groupMessages() == ChatDisplaySettings.DEFAULT_GROUP_MESSAGES,
                () -> settings.setGroupMessages(ChatDisplaySettings.DEFAULT_GROUP_MESSAGES),
                () -> groupMessages.setChecked(settings.groupMessages())));

        CheckBox mentionSound = toggle(ChatLocale.tr("settings.mentionSound"), settings.mentionSound(),
                settings::setMentionSound);
        body.add(setting(ChatLocale.tr("settings.mentionSound"), mentionSound,
                () -> settings.mentionSound() == ChatDisplaySettings.DEFAULT_MENTION_SOUND,
                () -> settings.setMentionSound(ChatDisplaySettings.DEFAULT_MENTION_SOUND),
                () -> mentionSound.setChecked(settings.mentionSound())));

        Slider messageSpacing = new Slider();
        messageSpacing.setRange(0, ChatDisplaySettings.MAX_MESSAGE_SPACING);
        messageSpacing.setStep(1);
        messageSpacing.setValue(settings.messageSpacing());
        messageSpacing.setShowRangeLabels(true);
        messageSpacing.setOnChange(value -> settings.setMessageSpacing(Math.round(value)));
        body.add(setting(ChatLocale.tr("settings.messageSpacing"), messageSpacing,
                () -> settings.messageSpacing() == ChatDisplaySettings.DEFAULT_MESSAGE_SPACING,
                () -> settings.setMessageSpacing(ChatDisplaySettings.DEFAULT_MESSAGE_SPACING),
                () -> messageSpacing.setValue(settings.messageSpacing())));

        SegmentedButton fontSize = fontSize(settings);
        body.add(setting(ChatLocale.tr("settings.fontSize"), fontSize,
                () -> settings.fontSize() == ChatDisplaySettings.DEFAULT_FONT_SIZE,
                () -> settings.setFontSize(ChatDisplaySettings.DEFAULT_FONT_SIZE),
                () -> fontSize.setSelectedIndex(settings.fontSize().ordinal())));

        NumberStepper opacity = stepper(ChatDisplaySettings.MIN_OPACITY_PERCENT, 100, 5,
                Math.round(settings.opacity() * 100), value -> settings.setOpacity((float) value / 100f));
        body.add(setting(ChatLocale.tr("settings.opacity"), opacity,
                () -> Math.abs(settings.opacity() - ChatDisplaySettings.DEFAULT_OPACITY) < 0.0005f,
                () -> settings.setOpacity(ChatDisplaySettings.DEFAULT_OPACITY),
                () -> syncValue(opacity, Math.round(settings.opacity() * 100))));

        NumberStepper shadow = stepper(0, 100, 5, Math.round(settings.shadowOpacity() * 100),
                value -> settings.setShadowOpacity((float) value / 100f));
        body.add(setting(ChatLocale.tr("settings.shadow"), shadow,
                () -> Math.abs(settings.shadowOpacity() - ChatDisplaySettings.DEFAULT_SHADOW_OPACITY) < 0.0005f,
                () -> settings.setShadowOpacity(ChatDisplaySettings.DEFAULT_SHADOW_OPACITY),
                () -> syncValue(shadow, Math.round(settings.shadowOpacity() * 100))));

        body.add(new Separator());
        body.add(section(ChatLocale.tr("settings.colors")));

        ColorPicker player = colorPicker(settings.roleColor(ChatEntry.Role.PLAYER),
                settings::setPlayerColor);
        body.add(setting(ChatLocale.tr("settings.color.player"), player,
                () -> sameColor(settings.roleColor(ChatEntry.Role.PLAYER),
                        ChatDisplaySettings.DEFAULT_COLOR_PLAYER),
                () -> settings.setPlayerColor(Color.hex(ChatDisplaySettings.DEFAULT_COLOR_PLAYER)),
                () -> player.setColor(settings.roleColor(ChatEntry.Role.PLAYER))));

        ColorPicker admin = colorPicker(settings.roleColor(ChatEntry.Role.ADMIN),
                settings::setAdminColor);
        body.add(setting(ChatLocale.tr("settings.color.admin"), admin,
                () -> sameColor(settings.roleColor(ChatEntry.Role.ADMIN),
                        ChatDisplaySettings.DEFAULT_COLOR_ADMIN),
                () -> settings.setAdminColor(Color.hex(ChatDisplaySettings.DEFAULT_COLOR_ADMIN)),
                () -> admin.setColor(settings.roleColor(ChatEntry.Role.ADMIN))));

        ColorPicker server = colorPicker(settings.roleColor(ChatEntry.Role.SERVER),
                settings::setServerColor);
        body.add(setting(ChatLocale.tr("settings.color.server"), server,
                () -> sameColor(settings.roleColor(ChatEntry.Role.SERVER),
                        ChatDisplaySettings.DEFAULT_COLOR_SERVER),
                () -> settings.setServerColor(Color.hex(ChatDisplaySettings.DEFAULT_COLOR_SERVER)),
                () -> server.setColor(settings.roleColor(ChatEntry.Role.SERVER))));

        ColorPicker time = colorPicker(settings.timeColor(), settings::setTimeColor);
        body.add(setting(ChatLocale.tr("settings.color.time"), time,
                () -> sameColor(settings.timeColor(), ChatDisplaySettings.DEFAULT_COLOR_TIME),
                () -> settings.setTimeColor(Color.hex(ChatDisplaySettings.DEFAULT_COLOR_TIME)),
                () -> time.setColor(settings.timeColor())));

        ColorPicker text = colorPicker(settings.textColor(), settings::setTextColor);
        body.add(setting(ChatLocale.tr("settings.color.text"), text,
                () -> sameColor(settings.textColor(), ChatDisplaySettings.DEFAULT_COLOR_TEXT),
                () -> settings.setTextColor(Color.hex(ChatDisplaySettings.DEFAULT_COLOR_TEXT)),
                () -> text.setColor(settings.textColor())));

        body.add(section(ChatLocale.tr("settings.levels")));
        for (ChatEntry.Level level : ChatEntry.Level.values()) {
            ColorPicker levelColor = colorPicker(settings.levelColor(level),
                    color -> settings.setLevelColor(level, color));
            body.add(setting(level.label(), levelColor,
                    () -> sameColor(settings.levelColor(level), defaultColor(level)),
                    () -> settings.setLevelColor(level, Color.hex(defaultColor(level))),
                    () -> levelColor.setColor(settings.levelColor(level))));
        }

        body.add(new Separator());
        body.add(section(ChatLocale.tr("settings.history")));

        HistoryLimitStepper messageLimit = new HistoryLimitStepper(settings);
        messageLimit.setOnValueChange(value -> settings.setHistoryLimit((int) value));
        body.add(setting(ChatLocale.tr("settings.messageLimit"), messageLimit,
                () -> settings.historyLimit() == ChatDisplaySettings.DEFAULT_HISTORY_LIMIT,
                () -> {
                    settings.setHistoryLimit(ChatDisplaySettings.DEFAULT_HISTORY_LIMIT);
                    messageLimit.setValue(ChatDisplaySettings.DEFAULT_HISTORY_LIMIT);
                },
                () -> syncValue(messageLimit, settings.historyLimit())));

        NumberStepper fade = stepper(1, 30, 1, settings.fadeSeconds(),
                value -> settings.setFadeSeconds((float) value));
        body.add(setting(ChatLocale.tr("settings.fade"), fade,
                () -> Math.abs(settings.fadeSeconds() - ChatDisplaySettings.DEFAULT_FADE_SECONDS) < 0.0005f,
                () -> settings.setFadeSeconds(ChatDisplaySettings.DEFAULT_FADE_SECONDS),
                () -> syncValue(fade, settings.fadeSeconds())));

        NumberStepper historyOpacity = stepper(ChatDisplaySettings.MIN_HISTORY_OPACITY_PERCENT, 100, 5,
                Math.round(settings.historyOpacity() * 100), value -> settings.setHistoryOpacity((float) value / 100f));
        body.add(setting(ChatLocale.tr("settings.historyOpacity"), historyOpacity,
                () -> Math.abs(settings.historyOpacity() - ChatDisplaySettings.DEFAULT_HISTORY_OPACITY) < 0.0005f,
                () -> settings.setHistoryOpacity(ChatDisplaySettings.DEFAULT_HISTORY_OPACITY),
                () -> syncValue(historyOpacity, Math.round(settings.historyOpacity() * 100))));

        Button clearChat = new Button(ChatLocale.tr("settings.clearChat"));
        clearChat.setOnAction(() -> clearChatAction.run());
        body.add(clearChat);

        setContent(body);
        UiSupport.configure(this);
        settings.addListener(settingsListener);
        refreshRows();
    }

    /**
     * Assigns the action that clears the chat history.
     *
     * @param clearChatAction clear action, or null to disable clearing
     */
    public void setClearChatAction(Runnable clearChatAction) {
        this.clearChatAction = clearChatAction == null ? () -> {
        } : clearChatAction;
    }

    /**
     * Stops listening to display changes so a rebuilt panel can be discarded.
     */
    public void dispose() {
        settings.removeListener(settingsListener);
    }

    /**
     * Resets the scroll position when the settings popup opens.
     */
    @Override
    protected void onAttached() {
        super.onAttached();
        setScroll(0, 0);
    }

    /**
     * Consumes any wheel input bubbling over the settings sidebar so it cannot reach the game camera zoom.
     *
     * @param x      horizontal pointer position relative to the widget
     * @param y      vertical pointer position relative to the widget
     * @param deltaX horizontal scroll amount in wheel steps
     * @param deltaY vertical scroll amount in wheel steps
     * @return true when the sidebar scrolled or any wheel step was present, including at the scroll boundary
     */
    @Override
    protected boolean onPointerScroll(float x, float y, float deltaX, float deltaY) {
        return super.onPointerScroll(x, y, deltaX, deltaY) || deltaX != 0 || deltaY != 0;
    }

    /**
     * Sizes the settings body to the sidebar width and its natural height.
     */
    @Override
    protected void onLayout() {
        float width = Math.max(0, bounds().width() - SCROLLBAR_GAP);
        float height = Math.max(0, bounds().height());
        Size natural = body.measure(new LayoutConstraints(0, width, 0, Float.MAX_VALUE));
        float bodyHeight = Math.max(height, natural.height());
        if (body.size().width() != width || body.size().height() != bodyHeight) {
            body.setSize(width, bodyHeight);
        }
        super.onLayout();
    }

    private void refreshRows() {
        for (SettingRow row : rows) {
            row.refresh();
        }
    }

    private VBox setting(String labelText, Widget control, BooleanSupplier isDefault,
                         Runnable reset, Runnable sync) {
        Label label = new Label(labelText);
        label.setWrap(false);
        label.setGrow(1);

        IconButton resetButton = new IconButton("refresh.svg", 12, false, true);
        resetButton.setTooltipText(ChatLocale.tr("settings.reset"));

        HBox header = new HBox();
        header.setGap(4);
        header.setCrossAlignment(HBox.CrossAlignment.CENTER);
        header.add(label);
        header.add(resetButton);

        VBox field = new VBox();
        field.setGap(3);
        field.add(header);
        field.add(control);

        SettingRow row = new SettingRow(isDefault, reset, sync, resetButton);
        resetButton.setOnAction(row::reset);
        rows.add(row);
        return field;
    }

    private static Label section(String text) {
        Label label = new Label(text);
        label.setWrap(false);
        return label;
    }

    private static CheckBox toggle(String text, boolean checked, Consumer<Boolean> onChange) {
        CheckBox checkBox = new CheckBox(text);
        checkBox.setIndicator(CheckBox.Indicator.SWITCH);
        checkBox.setChecked(checked);
        checkBox.setOnChange(onChange);
        return checkBox;
    }

    private static ColorPicker colorPicker(Color color, Consumer<Color> onChange) {
        ChatColorPicker picker = new ChatColorPicker(color);
        picker.setOnChange(onChange);
        return picker;
    }

    private static SegmentedButton fontSize(ChatDisplaySettings settings) {
        SegmentedButton button = new SegmentedButton();
        button.setSelectionMode(SegmentedButton.SelectionMode.SINGLE);
        button.setSegmentPadding(8);
        for (ChatFontSize size : ChatFontSize.values()) {
            button.addSegment(size.label());
        }
        button.setSelectedIndex(settings.fontSize().ordinal());
        button.setOnSelectionChange(index -> settings.setFontSize(ChatFontSize.values()[index]));
        return button;
    }

    private static NumberStepper stepper(double minimum, double maximum, double step, double value,
                                         DoubleConsumer onChange) {
        NumberStepper stepper = new NumberStepper();
        stepper.setRange(minimum, maximum);
        stepper.setStep(step);
        stepper.setValue(value);
        stepper.setOnValueChange(onChange);
        return stepper;
    }

    private static void syncValue(NumberStepper stepper, double value) {
        if (stepper.value() != value) {
            stepper.setValue(value);
        }
    }

    private static boolean sameColor(Color color, String hex) {
        return color.toRgba() == Color.hex(hex).toRgba();
    }

    private static String defaultColor(ChatEntry.Level level) {
        return switch (level) {
            case ALL -> ChatDisplaySettings.DEFAULT_COLOR_LEVEL_ALL;
            case SAY -> ChatDisplaySettings.DEFAULT_COLOR_LEVEL_SAY;
            case ADMIN -> ChatDisplaySettings.DEFAULT_COLOR_LEVEL_ADMIN;
            case SAFEHOUSE -> ChatDisplaySettings.DEFAULT_COLOR_LEVEL_SAFEHOUSE;
            case FACTION -> ChatDisplaySettings.DEFAULT_COLOR_LEVEL_FACTION;
            case WHISPER -> ChatDisplaySettings.DEFAULT_COLOR_LEVEL_WHISPER;
            case YELL -> ChatDisplaySettings.DEFAULT_COLOR_LEVEL_YELL;
        };
    }

    /**
     * History limit stepper that applies typed text only when the field is submitted.
     */
    static final class HistoryLimitStepper extends NumberStepper {
        /**
         * Creates a stepper over the history limit range with the current limit as its value.
         *
         * @param settings settings providing the initial history limit
         */
        HistoryLimitStepper(ChatDisplaySettings settings) {
            setRange(20, ChatDisplaySettings.MAX_HISTORY_LIMIT);
            setStep(10);
            setValue(settings.historyLimit());
        }

        /**
         * Leaves the typed text untouched until the field is submitted.
         */
        @Override
        protected void onTextChanged() {
            // NumberStepper commits every keystroke, so typing "1" would clamp the draft to 20
            // and trim the retained history before the user confirms the value with Enter.
        }

        /**
         * Commits the typed value when the field is submitted.
         */
        @Override
        protected void onSubmitted() {
            // Exposed to same-package tests so they can simulate Enter on the panel's stepper.
            super.onSubmitted();
        }
    }

    private static final class SettingRow {
        private final BooleanSupplier isDefault;
        private final Runnable resetAction;
        private final Runnable sync;
        private final IconButton resetButton;

        private SettingRow(BooleanSupplier isDefault, Runnable resetAction, Runnable sync,
                           IconButton resetButton) {
            this.isDefault = isDefault;
            this.resetAction = resetAction;
            this.sync = sync;
            this.resetButton = resetButton;
        }

        private void reset() {
            resetAction.run();
            refresh();
        }

        private void refresh() {
            sync.run();
            resetButton.setVisible(!isDefault.getAsBoolean());
        }
    }
}
