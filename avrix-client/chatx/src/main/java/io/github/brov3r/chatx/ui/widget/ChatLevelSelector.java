package io.github.brov3r.chatx.ui.widget;

import io.github.brov3r.chatx.ui.message.ChatEntry;

import com.lixui.geometry.Rect;
import com.lixui.graphics.Color;
import com.lixui.input.Modifiers;
import com.lixui.input.MouseButton;
import com.lixui.platform.Cursor;
import com.lixui.render.ImageStyle;
import com.lixui.render.RenderManager;
import com.lixui.render.Texture;
import com.lixui.text.Font;
import com.lixui.text.HorizontalAlignment;
import com.lixui.text.TextOverflow;
import com.lixui.text.TextStyle;
import com.lixui.text.VerticalAlignment;
import com.lixui.theme.WidgetStyle;
import com.lixui.theme.WidgetState;
import com.lixui.widget.FrameInfo;
import com.lixui.widget.IconSet;
import com.lixui.widget.Panel;
import com.lixui.widget.UiContext;
import com.lixui.widget.overlay.Popup;

import java.util.ArrayList;
import java.util.List;

/**
 * Compact chat-level selector with a wide, icon-only option menu.
 */
public final class ChatLevelSelector extends Panel {
    private static final float ICON_SIZE = 14;
    private static final float ARROW_SIZE = 12;
    private static final float PADDING = 4;
    private static final float POPUP_WIDTH = 176;

    private final IconSet icons = new IconSet(
            "earth.svg", "message.svg", "shield.svg", "house.svg", "user-group.svg", "user.svg", "message.svg");
    private final IconSet arrows = new IconSet("arrow-down-04.svg");
    private final List<LevelOption> optionButtons = new ArrayList<>();
    private final Popup popup = new Popup();
    private LevelMenu menu;
    private List<ChatEntry.Level> availableLevels = List.of(ChatEntry.Level.values());
    private ChatEntry.Level selectedLevel = ChatEntry.Level.ALL;
    private Runnable onMenuSelection;

    /**
     * Creates the selector populated with every supported chat level.
     */
    public ChatLevelSelector() {
        setFocusable(true);
        setFocusOutlineEnabled(false);
        rebuildOptions(availableLevels);
    }

    /**
     * Replaces the selectable levels and keeps the selection valid.
     *
     * @param levels levels allowed for the current player, or an empty list to keep only {@code Say}
     */
    public void setAvailableLevels(List<ChatEntry.Level> levels) {
        List<ChatEntry.Level> next = List.copyOf(levels);
        if (next.equals(availableLevels)) {
            return;
        }
        availableLevels = next;
        if (!availableLevels.isEmpty() && !availableLevels.contains(selectedLevel)) {
            selectedLevel = availableLevels.get(0);
        }
        rebuildOptions(availableLevels);
    }

    /**
     * Returns the selectable levels in display order.
     *
     * @return immutable level list
     */
    List<ChatEntry.Level> availableLevels() {
        return availableLevels;
    }

    /**
     * Returns the selected chat level.
     *
     * @return selected level
     */
    public ChatEntry.Level selectedLevel() {
        return selectedLevel;
    }

    /**
     * Closes the level popup.
     */
    public void closeMenu() {
        popup.close();
    }

    /**
     * Reports whether the level menu is currently open.
     *
     * @return true while the option menu is visible
     */
    public boolean isMenuOpen() {
        return popup.isOpen();
    }

    /**
     * Registers an action invoked after the player picks a level in the option menu.
     * <p>
     * The action runs after the level is applied and the menu is closed. Keyboard cycling with
     * {@link #nextLevel()} does not invoke it.
     *
     * @param action callback to run, or null to clear the previous one
     */
    public void setOnMenuSelection(Runnable action) {
        onMenuSelection = action;
    }

    /**
     * Selects a chat level without playing a sound.
     *
     * @param level level to select
     */
    public void setLevel(ChatEntry.Level level) {
        if (selectedLevel == level || !availableLevels.contains(level)) {
            return;
        }
        selectedLevel = level;
        popup.close();
        updateSelection();
    }

    /**
     * Selects the next available chat level.
     *
     * @return the newly selected level
     */
    public ChatEntry.Level nextLevel() {
        ChatEntry.Level next = nextLevel(availableLevels, selectedLevel);
        choose(next);
        return next;
    }

    /**
     * Returns the level that follows the supplied one in the given list.
     *
     * @param levels  available levels in display order
     * @param current current level
     * @return next level, wrapping to the first one
     */
    static ChatEntry.Level nextLevel(List<ChatEntry.Level> levels, ChatEntry.Level current) {
        if (levels.isEmpty()) {
            return current;
        }
        int index = levels.indexOf(current);
        return levels.get(index < 0 ? 0 : (index + 1) % levels.size());
    }

    /**
     * Requests the pointer cursor.
     *
     * @return pointer cursor
     */
    @Override
    public Cursor cursor() {
        return Cursor.POINTER;
    }

    /**
     * Uses the regular control surface of the current theme.
     *
     * @return field style
     */
    @Override
    protected WidgetStyle defaultStyle() {
        return context() == null ? null : context().theme().controlStyle();
    }

    /**
     * Draws the selected level, its icon and the dropdown arrow.
     *
     * @param renderer drawing manager for the current frame
     * @param frame    timing information for the current frame
     */
    @Override
    protected void onDraw(RenderManager renderer, FrameInfo frame) {
        super.onDraw(renderer, frame);
        UiContext context = context();
        Font font = font();
        if (context == null || font == null) {
            return;
        }
        float width = localBounds().width();
        float height = localBounds().height();
        float arrowX = width - PADDING - ARROW_SIZE;
        float regionWidth = Math.max(0, arrowX - 4 - PADDING);
        String label = selectedLevel.label();
        float textNatural = font.measure(label).width();
        float textWidth = Math.min(textNatural, Math.max(0, regionWidth - ICON_SIZE - 4));
        float groupWidth = ICON_SIZE + 4 + textWidth;
        float startX = PADDING + Math.max(0, (regionWidth - groupWidth) / 2);
        float iconY = (height - ICON_SIZE) / 2;
        Texture levelIcon = icons.get(selectedLevel.ordinal());
        if (levelIcon != null) {
            renderer.icon(levelIcon, new Rect(startX, iconY, ICON_SIZE, ICON_SIZE),
                    ImageStyle.ICON, context.theme().text());
        }
        if (textWidth > 0) {
            renderer.text(font, label, startX + ICON_SIZE + 4, height / 2,
                    context.theme().text(), new TextStyle(textWidth, 0, 1, TextOverflow.ELLIPSIS,
                            HorizontalAlignment.LEFT, VerticalAlignment.CENTER));
        }
        Texture arrow = arrows.get(0);
        if (arrow != null) {
            renderer.icon(arrow, new Rect(arrowX, (height - ARROW_SIZE) / 2, ARROW_SIZE, ARROW_SIZE),
                    ImageStyle.ICON, context.theme().textMuted());
        }
    }

    /**
     * Opens or closes the level menu.
     *
     * @param x         horizontal pointer position relative to the widget
     * @param y         vertical pointer position relative to the widget
     * @param button    clicked button
     * @param modifiers active modifiers
     * @return true when the click was consumed
     */
    @Override
    protected boolean onClick(float x, float y, MouseButton button, Modifiers modifiers) {
        if (button != MouseButton.LEFT) {
            return false;
        }
        if (popup.isOpen()) {
            popup.close();
        } else {
            openMenu();
        }
        GameSounds.toggleComboBox();
        return true;
    }

    /**
     * Loads field and option icons when the selector enters the widget tree.
     */
    @Override
    protected void onAttached() {
        super.onAttached();
        reloadIcons();
    }

    /**
     * Reloads icons and closes the popup after a scale change.
     */
    @Override
    protected void onContextChanged() {
        super.onContextChanged();
        popup.close();
        reloadIcons();
    }

    /**
     * Closes the popup and releases icons when the selector leaves the widget tree.
     */
    @Override
    protected void onDetached() {
        popup.close();
        super.onDetached();
        icons.release(context());
        arrows.release(context());
    }

    private void openMenu() {
        UiContext context = context();
        if (context == null) {
            return;
        }
        Rect anchor = new Rect(absolutePosition().x(), absolutePosition().y(),
                bounds().width(), bounds().height());
        popup.open(context, anchor, POPUP_WIDTH, menu.preferredHeight());
    }

    private void choose(ChatEntry.Level level) {
        selectedLevel = level;
        updateSelection();
        popup.close();
        GameSounds.selectListItem();
    }

    private void selectFromMenu(ChatEntry.Level level) {
        choose(level);
        if (onMenuSelection != null) {
            onMenuSelection.run();
        }
    }

    private void rebuildOptions(List<ChatEntry.Level> levels) {
        popup.close();
        popup.setContent(null);
        optionButtons.clear();
        for (ChatEntry.Level level : levels) {
            LevelOption option = new LevelOption(level);
            option.setOnSelect(() -> selectFromMenu(level));
            optionButtons.add(option);
        }
        menu = new LevelMenu(new ArrayList<>(optionButtons));
        popup.setContent(menu);
        popup.setPadding(4);
        popup.setGap(2);
        updateSelection();
        reloadIcons();
    }

    private void updateSelection() {
        for (LevelOption option : optionButtons) {
            option.setSelected(option.level() == selectedLevel);
        }
    }

    private void reloadIcons() {
        UiContext context = context();
        if (context == null) {
            return;
        }
        int size = Math.max(1, Math.round(ICON_SIZE * context.density()));
        if (!icons.matches(context, size)) {
            icons.reload(context, size);
        }
        int arrowSize = Math.max(1, Math.round(ARROW_SIZE * context.density()));
        if (!arrows.matches(context, arrowSize)) {
            arrows.reload(context, arrowSize);
        }
        for (LevelOption option : optionButtons) {
            option.setIcon(icons.get(option.level().ordinal()));
        }
    }

    /**
     * Option row that highlights the selected level with a subtle tint and centered label.
     */
    private static final class LevelOption extends Panel {
        private final ChatEntry.Level level;
        private Texture icon;
        private Runnable onSelect;
        private boolean selected;

        private LevelOption(ChatEntry.Level level) {
            this.level = level;
            setFocusOutlineEnabled(false);
        }

        private ChatEntry.Level level() {
            return level;
        }

        private void setIcon(Texture icon) {
            this.icon = icon;
        }

        private void setOnSelect(Runnable onSelect) {
            this.onSelect = onSelect;
        }

        private void setSelected(boolean selected) {
            this.selected = selected;
        }

        /**
         * Requests the pointer cursor.
         *
         * @return pointer cursor
         */
        @Override
        public Cursor cursor() {
            return Cursor.POINTER;
        }

        /**
         * Uses a muted primary tint for the selected option.
         *
         * @return resolved option style
         */
        @Override
        protected WidgetStyle defaultStyle() {
            if (context() == null) {
                return null;
            }
            WidgetStyle base = context().theme().controlStyle();
            if (!selected) {
                return base;
            }
            Color highlight = Color.mix(base.background(WidgetState.NORMAL),
                    context().theme().primary(), 0.28f);
            return new WidgetStyle(highlight, highlight, highlight, base.disabledBackground(),
                    context().theme().primary(), base.disabledText(), base.border(),
                    base.focusBorder(), base.cornerRadius(), base.padding(), base.borderWidth());
        }

        /**
         * Draws the level icon and centered label over the option surface.
         *
         * @param renderer drawing manager for the current frame
         * @param frame    timing information for the current frame
         */
        @Override
        protected void onDraw(RenderManager renderer, FrameInfo frame) {
            super.onDraw(renderer, frame);
            UiContext context = context();
            Font font = font();
            if (context == null || font == null) {
                return;
            }
            float width = localBounds().width();
            float height = localBounds().height();
            String label = level.label();
            float textNatural = font.measure(label).width();
            float textWidth = Math.min(textNatural, Math.max(0, width - ICON_SIZE - 10));
            float groupWidth = ICON_SIZE + 4 + textWidth;
            float startX = Math.max(4, (width - groupWidth) / 2);
            if (icon != null) {
                renderer.icon(icon, new Rect(startX, (height - ICON_SIZE) / 2, ICON_SIZE, ICON_SIZE),
                        ImageStyle.ICON, context.theme().text());
            }
            Color textColor = selected ? context.theme().primary() : context.theme().text();
            renderer.text(font, label, startX + ICON_SIZE + 4, height / 2, textColor,
                    new TextStyle(textWidth, 0, 1, TextOverflow.ELLIPSIS,
                            HorizontalAlignment.LEFT, VerticalAlignment.CENTER));
        }

        /**
         * Selects the level when the option is clicked.
         *
         * @param x         horizontal pointer position relative to the widget
         * @param y         vertical pointer position relative to the widget
         * @param button    clicked button
         * @param modifiers active modifiers
         * @return true when the click was consumed
         */
        @Override
        protected boolean onClick(float x, float y, MouseButton button, Modifiers modifiers) {
            if (button != MouseButton.LEFT || onSelect == null) {
                return false;
            }
            onSelect.run();
            return true;
        }
    }
}
