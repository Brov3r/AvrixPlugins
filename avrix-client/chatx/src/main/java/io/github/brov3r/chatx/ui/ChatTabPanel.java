package io.github.brov3r.chatx.ui;

import io.github.brov3r.chatx.settings.ChatDisplaySettings;
import io.github.brov3r.chatx.ui.widget.GameSounds;
import io.github.brov3r.chatx.ui.widget.UiSupport;

import com.lixui.widget.IconSet;
import com.lixui.geometry.Rect;
import com.lixui.widget.UiContext;
import com.lixui.widget.Widget;
import com.lixui.widget.container.TabPanel;
import com.lixui.theme.WidgetStyle;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

/**
 * Room tab strip with bundled icons and vanilla tab activation sounds.
 */
final class ChatTabPanel extends TabPanel {
    private final ChatDisplaySettings settings;
    private final IconSet icons;
    private final Map<Tab, Integer> iconTabs = new LinkedHashMap<>();
    private final Widget strip = children().getFirst();

    /** Gives a lone room the entire panel, without reserving space for navigation. */
    @Override
    protected void onLayout() {
        boolean multiple = tabs().size() > 1;
        strip.setVisible(multiple);
        if (multiple) {
            super.onLayout();
        } else if (selected() != null) {
            selected().content().layout(localBounds());
        }
    }

    /**
     * Clips the single room to the full panel, including the unused tab strip area.
     * @param child direct child being drawn or hit-tested
     * @return the child's visible region
     */
    @Override
    protected Rect childClip(Widget child) {
        return strip.isVisible() ? super.childClip(child) : localBounds();
    }

    /**
     * Creates a tab strip that owns one icon per tab.
     *
     * @param settings  shared display settings
     * @param iconNames bundled icon names in tab order
     */
    ChatTabPanel(ChatDisplaySettings settings, List<String> iconNames) {
        this.settings = settings;
        icons = new IconSet(iconNames.toArray(String[]::new));
        setSoundPlayer(GameSounds::activateTab);
    }

    /**
     * Applies the configured window opacity to the tab surface.
     *
     * @return translucent tab surface
     */
    @Override
    protected WidgetStyle surfaceStyle() {
        return UiSupport.translucent(super.surfaceStyle(), settings.opacity());
    }

    /**
     * Appends a tab and assigns the next bundled icon.
     *
     * @param title   tab title
     * @param content tab content
     * @return created tab
     */
    Tab addIconTab(String title, Widget content, int roomId) {
        Tab tab = addTab(title, content);
        iconTabs.put(tab, roomId == 1 ? 1 : 0);
        reloadIcons();
        return tab;
    }

    /**
     * Plays the vanilla tab sound when the selection changes.
     *
     * @param tab tab to select
     * @return true when the selection changed
     */
    @Override
    public boolean select(Tab tab) {
        boolean changed = super.select(tab);
        if (changed) {
            playSound();
        }
        return changed;
    }

    /**
     * Removes a tab and keeps the icon assignment in sync.
     *
     * @param tab tab to remove
     * @return true when the tab was present
     */
    @Override
    public boolean removeTab(Tab tab) {
        boolean removed = super.removeTab(tab);
        if (removed) {
            iconTabs.remove(tab);
        }
        return removed;
    }

    /**
     * Loads tab icons when the strip enters the widget tree.
     */
    @Override
    protected void onAttached() {
        super.onAttached();
        reloadIcons();
    }

    /**
     * Reloads tab icons after a scale change.
     */
    @Override
    protected void onContextChanged() {
        super.onContextChanged();
        reloadIcons();
    }

    /**
     * Releases tab icons when the strip leaves the widget tree.
     */
    @Override
    protected void onDetached() {
        super.onDetached();
        icons.release(context());
    }

    private void reloadIcons() {
        UiContext context = context();
        if (context == null) {
            return;
        }
        int size = Math.max(1, Math.round(iconSize() * context.density()));
        if (!icons.matches(context, size)) {
            icons.reload(context, size);
        }
        iconTabs.forEach((tab, index) -> tab.setIcon(icons.get(index)));
    }
}
