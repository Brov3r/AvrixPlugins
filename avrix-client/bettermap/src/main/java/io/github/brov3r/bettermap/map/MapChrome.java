package io.github.brov3r.bettermap.map;

import com.lixui.geometry.Point;
import com.lixui.geometry.Rect;
import com.lixui.graphics.Color;
import com.lixui.graphics.Paint;
import com.lixui.render.RenderManager;
import com.lixui.text.Font;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Immediate-mode HUD chrome for the BetterMap preview map.
 *
 * <p>The chrome draws the launch button in closed mode, the full editor HUD and the minimap
 * controls, and stores hit targets for the current frame so pointer events can be dispatched
 * to the topmost active control. Only card, tab, page and popup state persists between frames.</p>
 */
final class MapChrome {
    private static final Color PANEL = Color.hex("#0F1923").withAlpha(0.94f);
    private static final Color PANEL_DEEP = Color.hex("#0B131B").withAlpha(0.96f);
    private static final Color BUTTON = Color.hex("#162432");
    private static final Color BUTTON_BORDER = Color.hex("#2A3F50");
    private static final Color BORDER = Color.hex("#243646");
    private static final Color TEXT = Color.hex("#F1F6FA");
    private static final Color MUTED = Color.hex("#8FA6B8");
    private static final Color DIM = Color.hex("#5C7385");
    private static final Color TEAL = Color.hex("#2DD4BF");
    private static final Color TEAL_FILL = Color.hex("#0F766E");
    private static final Color AMBER = Color.hex("#F2B45C");
    private static final Color MESSAGE = Color.hex("#A5E8DE");
    private static final Color INPUT_BG = Color.hex("#081118");
    private static final Color FRAME = Color.hex("#3D5A6C");
    private static final Color KNOWN_SWATCH = Color.hex("#9AA8B4").withAlpha(0.45f);

    private static final int STYLE_NORMAL = 0;
    private static final int STYLE_ACCENT = 1;
    private static final int POPUP_MAIN = 0;
    private static final int POPUP_GROUP = 1;
    private static final int POPUP_ADMIN = 2;
    private static final int TAB_LEGEND = 0;
    private static final int TAB_LAYERS = 1;
    private static final int TAB_PINS = 2;
    private static final int TAB_DRAW = 3;
    private static final int TAB_HISTORY = 4;
    private static final int TAB_ROUTE = 5;
    private static final int TABS_PER_ROW = 3;
    private static final int PINS_VISIBLE = 5;
    private static final int ROUTE_STOPS_VISIBLE = 3;
    private static final float TAB_GAP = 4f;
    private static final float PIN_FILTER_ROW = 20f;
    private static final float PIN_FILTER_GAP = 3f;
    private static final float ROUTE_STOP_ROW = 22f;

    private static final float MARGIN = 8f;
    private static final float TOP_BAR_HEIGHT = 36f;
    private static final float STATUS_HEIGHT = 26f;
    private static final float CARD_WIDTH = 216f;
    private static final float CARD_HEADER = 28f;
    private static final float TAB_HEIGHT = 22f;
    private static final float LEGEND_ROW = 19f;
    private static final float LAYER_ROW = 22f;
    private static final float PIN_ROW = 24f;
    private static final float PAGER_ROW = 24f;
    private static final float RIGHT_STACK_WIDTH = 100f;

    private static final double ZOOM_IN = 1.25;
    private static final double ZOOM_OUT = 0.8;
    private static final double ROTATE_STEP = Math.toRadians(15.0);

    private final List<Hot> hots = new ArrayList<>();
    private boolean collapsed;
    private int activeTab = TAB_LEGEND;
    private int pinsPage;
    private int routeStopsPage;
    private MapSession.Category pinFilter;
    private boolean clearHistoryArmed;
    private boolean popupOpen;
    private int popupPage = POPUP_MAIN;
    private boolean popupBringArmed;
    private String popupBringTarget;
    private boolean miniSetupOpen;
    private float popupX;
    private float popupY;
    private MapScene.Point popupPoint;
    private Rect popupRect;

    /**
     * Creates an empty chrome controller with default card and popup state.
     */
    MapChrome() {
    }

    /**
     * Clears the clickable regions recorded for the previous frame.
     */
    void invalidateHits() {
        hots.clear();
    }

    /**
     * Draws the active chrome layer for one frame and rebuilds the clickable regions.
     *
     * @param renderer renderer used to emit shapes and text for the current frame
     * @param font     font used for labels, or {@code null} to skip text drawing
     * @param view     map preview providing the current mode, session, and bounds
     */
    void draw(RenderManager renderer, Font font, MapPreview view) {
        if (renderer == null || view == null) {
            return;
        }
        invalidateHits();
        MapPreview.Mode mode = view.mode();
        if (mode == null) {
            return;
        }
        if (mode != MapPreview.Mode.FULL) {
            clearHistoryArmed = false;
        }
        if (view.input() != null) {
            closePopup();
        }
        if (mode == MapPreview.Mode.CLOSED) {
            closePopup();
            drawClosed(renderer, font, view);
            return;
        }
        MapSession session = view.session();
        if (session == null) {
            return;
        }
        if (mode == MapPreview.Mode.MINI) {
            drawMini(renderer, font, view, session);
        } else {
            drawFull(renderer, font, view, session);
        }
        if (popupOpen && popupPoint != null) {
            drawPopup(renderer, font, view, session);
        }
        if (view.input() != null) {
            drawInput(renderer, font, view);
        }
    }

    /**
     * Reports whether the given local point lies on an active control or panel of the last frame.
     *
     * @param x horizontal coordinate in the widget local space
     * @param y vertical coordinate in the widget local space
     * @return true when an active control or panel would consume the point
     */
    boolean hit(float x, float y) {
        for (Hot hot : hots) {
            if (hot.bounds().contains(x, y)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Dispatches a click to the topmost active control drawn in the last frame.
     *
     * <p>When the context popup is open, a click outside its bounds dismisses the popup and is
     * consumed without reaching underlying controls.</p>
     *
     * @param x horizontal coordinate in the widget local space
     * @param y vertical coordinate in the widget local space
     * @return true when the click was consumed by a control or by dismissing the popup
     */
    boolean click(float x, float y) {
        if (popupOpen && (popupRect == null || !popupRect.contains(x, y))) {
            closePopup();
            return true;
        }
        for (int i = hots.size() - 1; i >= 0; i--) {
            Hot hot = hots.get(i);
            if (hot.bounds().contains(x, y)) {
                hot.action().run();
                return true;
            }
        }
        return false;
    }

    /**
     * Opens the context popup for a world point at the given local screen position.
     *
     * <p>The popup does not change selection itself; it is meant to be called after the pointer
     * press has already bound the point to the current selection.</p>
     *
     * @param x     preferred horizontal anchor in widget local space
     * @param y     preferred vertical anchor in widget local space
     * @param point world point bound to the popup actions
     */
    void context(float x, float y, MapScene.Point point) {
        if (point == null) {
            return;
        }
        popupX = x;
        popupY = y;
        popupPoint = point;
        popupOpen = true;
        popupPage = POPUP_MAIN;
        popupBringArmed = false;
        popupBringTarget = null;
        popupRect = null;
    }

    /**
     * Closes the context popup if it is open.
     *
     * @return true when a popup was open before this call
     */
    boolean dismiss() {
        boolean wasOpen = popupOpen;
        closePopup();
        return wasOpen;
    }

    /**
     * Reports whether the context popup is currently open.
     *
     * @return true when the context popup is open
     */
    boolean popupOpen() {
        return this.popupOpen;
    }

    private void drawClosed(RenderManager renderer, Font font, MapPreview view) {
        if (!view.preview()) {
            return;
        }
        Rect viewport = view.localBounds();
        String label = "BetterMap  /  Preview";
        float width = Math.max(120f, textWidth(font, label) + 24f);
        float height = 28f;
        float x = viewport.right() - MARGIN - width;
        float y = viewport.y() + MARGIN;
        if (x < viewport.x() + MARGIN) {
            x = Math.max(viewport.x() + MARGIN, viewport.right() - MARGIN - width);
        }
        Rect launch = new Rect(x, y, width, height);
        button(renderer, font, launch, label, STYLE_ACCENT, true,
                () -> view.show(MapPreview.Mode.FULL));
    }

    private void drawFull(RenderManager renderer, Font font, MapPreview view, MapSession session) {
        Rect viewport = view.localBounds();
        if (viewport.width() <= 0f || viewport.height() <= 0f) {
            return;
        }
        Rect top = drawTopBar(renderer, font, view, session, viewport);
        float cardX = viewport.x() + MARGIN;
        float cardBottom = drawCard(renderer, font, view, session, cardX, top.bottom() + MARGIN, CARD_WIDTH);
        if (view.preview() && activeTab == TAB_LEGEND) {
            drawReadButtons(renderer, font, session, cardX, cardBottom + 6f, CARD_WIDTH);
        }
        drawRightStack(renderer, font, view, session, viewport, top.bottom() + MARGIN);
        drawSelection(renderer, font, view, session, viewport);
        drawStatus(renderer, font, view, session, viewport);
    }

    private Rect drawTopBar(RenderManager renderer, Font font, MapPreview view, MapSession session,
                            Rect viewport) {
        float width = Math.max(0f, viewport.width() - 2f * MARGIN);
        Rect bar = new Rect(viewport.x() + MARGIN, viewport.y() + MARGIN, width, TOP_BAR_HEIGHT);
        if (bar.width() <= 0f) {
            return bar;
        }
        addHot(bar, () -> { });
        panel(renderer, bar, 7f, PANEL, BORDER);

        float lineH = lineHeight(font);
        float textY = bar.y() + (bar.height() - lineH) / 2f;
        float titleX = bar.x() + 12f;
        drawText(renderer, font, "BetterMap", titleX, textY, TEXT);
        float titleEnd = titleX + textWidth(font, "BetterMap");

        String badgeText = view.preview() ? "PREVIEW" : "WORLD";
        float badgeW = textWidth(font, badgeText) + 14f;
        float badgeH = 20f;
        Rect badge = new Rect(titleEnd + 8f, bar.y() + (bar.height() - badgeH) / 2f, badgeW, badgeH);
        float badgeEnd = titleEnd + 8f;
        if (badge.right() <= bar.right() - 8f) {
            renderer.roundedRect(badge, 4f, TEAL_FILL);
            renderer.strokeRoundedRect(badge, 4f, 1f, Paint.solid(TEAL));
            drawText(renderer, font, badgeText, badge.x() + 7f, badge.y() + (badgeH - lineH) / 2f, TEXT);
            badgeEnd = badge.right();
        }

        float buttonY = bar.y() + 6f;
        float buttonH = bar.height() - 12f;
        float rightX = bar.right() - 8f;
        rightX = placeTopButton(renderer, font, rightX, buttonY, buttonH, "Close", STYLE_NORMAL,
                () -> view.show(MapPreview.Mode.CLOSED));
        rightX = placeTopButton(renderer, font, rightX, buttonY, buttonH, "Minimap", STYLE_NORMAL,
                () -> view.show(MapPreview.Mode.MINI));
        String themeLabel = "Theme: " + themeName(session.theme());
        rightX = placeTopButton(renderer, font, rightX, buttonY, buttonH, themeLabel, STYLE_NORMAL,
                session::cycleTheme);

        String searchLabel = "Search: name or X,Y";
        float searchW = Math.max(52f, textWidth(font, searchLabel) + 20f);
        if (rightX - searchW < badgeEnd + 8f) {
            searchLabel = "Search";
            searchW = Math.max(52f, textWidth(font, searchLabel) + 20f);
        }
        float searchX = rightX - searchW;
        if (searchX >= badgeEnd + 4f) {
            button(renderer, font, new Rect(searchX, buttonY, searchW, buttonH), searchLabel,
                    STYLE_ACCENT, true, view::beginSearch);
        }
        return bar;
    }

    private float placeTopButton(RenderManager renderer, Font font, float rightX, float y, float height,
                                 String label, int style, Runnable action) {
        float width = Math.max(44f, textWidth(font, label) + 18f);
        Rect rect = new Rect(rightX - width, y, width, height);
        button(renderer, font, rect, label, style, true, action);
        return rect.x() - 6f;
    }

    private float drawCard(RenderManager renderer, Font font, MapPreview view, MapSession session,
                           float x, float y, float width) {
        if (collapsed || activeTab != TAB_HISTORY) {
            clearHistoryArmed = false;
        }
        float contentH = collapsed ? 0f : tabContentHeight(font);
        int tabRows = (6 + TABS_PER_ROW - 1) / TABS_PER_ROW;
        float floorY = y + CARD_HEADER + 5f;
        float tabsY = floorY + 22f + 4f;
        float contentY = tabsY + tabRows * TAB_HEIGHT + (tabRows - 1) * TAB_GAP + 6f;
        float totalH = collapsed ? CARD_HEADER : contentY - y + contentH + 10f;
        Rect card = new Rect(x, y, width, totalH);
        addHot(card, () -> { });
        panel(renderer, card, 7f, PANEL, BORDER);

        float lineH = lineHeight(font);
        Rect header = new Rect(x, y, width, CARD_HEADER);
        drawText(renderer, font, "Map tools", x + 10f, y + (CARD_HEADER - lineH) / 2f, TEXT);
        String toggleLabel = collapsed ? "Show" : "Hide";
        float toggleW = textWidth(font, toggleLabel);
        drawText(renderer, font, toggleLabel, header.right() - 10f - toggleW,
                y + (CARD_HEADER - lineH) / 2f, TEAL);
        addHot(header, () -> {
            collapsed = !collapsed;
            clearHistoryArmed = false;
        });
        if (collapsed) {
            return card.bottom();
        }

        renderer.fillRect(new Rect(x + 1f, header.bottom(), width - 2f, 1f), Paint.solid(BORDER));
        drawFloorRow(renderer, font, session, x + 8f, floorY, width - 16f, 22f);

        float tabsX = x + 8f;
        float tabsW = width - 16f;
        float gap = 4f;
        float tabW = (tabsW - 2f * gap) / 3f;
        String[] tabLabels = {"Legend", "Layers", "Pins", "Draw", "History", "Route"};
        int[] tabIds = {TAB_LEGEND, TAB_LAYERS, TAB_PINS, TAB_DRAW, TAB_HISTORY, TAB_ROUTE};
        for (int i = 0; i < tabLabels.length; i++) {
            int tabId = tabIds[i];
            int col = i % TABS_PER_ROW;
            int row = i / TABS_PER_ROW;
            float tabY = tabsY + row * (TAB_HEIGHT + TAB_GAP);
            Rect tab = new Rect(tabsX + col * (tabW + gap), tabY, tabW, TAB_HEIGHT);
            int style = activeTab == tabId ? STYLE_ACCENT : STYLE_NORMAL;
            button(renderer, font, tab, tabLabels[i], style, true, () -> {
                activeTab = tabId;
                clearHistoryArmed = false;
            });
        }

        float contentX = x + 10f;
        float contentW = width - 20f;
        switch (activeTab) {
            case TAB_LEGEND:
                drawLegend(renderer, font, session, contentX, contentY);
                break;
            case TAB_LAYERS:
                drawLayers(renderer, font, session, contentX, contentY, contentW);
                break;
            case TAB_PINS:
                drawPins(renderer, font, view, session, contentX, contentY, contentW);
                break;
            case TAB_DRAW:
                drawDrawTab(renderer, font, session, contentX, contentY, contentW);
                break;
            case TAB_HISTORY:
                drawHistoryTab(renderer, font, session, contentX, contentY, contentW);
                break;
            case TAB_ROUTE:
                drawRouteTab(renderer, font, view, session, contentX, contentY, contentW);
                break;
            default:
                break;
        }
        return card.bottom();
    }

    private void drawFloorRow(RenderManager renderer, Font font, MapSession session, float x, float y,
                              float width, float height) {
        float shiftW = 26f;
        float autoW = 54f;
        float gap = 4f;
        float labelX = x + shiftW + gap;
        float plusX = labelX + Math.max(0f, width - 2f * shiftW - autoW - 3f * gap);
        float autoX = x + width - autoW;
        button(renderer, font, new Rect(x, y, shiftW, height), "-", STYLE_NORMAL, true,
                () -> session.shiftFloor(-1));
        button(renderer, font, new Rect(plusX, y, shiftW, height), "+", STYLE_NORMAL, true,
                () -> session.shiftFloor(1));
        button(renderer, font, new Rect(autoX, y, autoW, height), "Auto",
                session.automaticFloor() ? STYLE_ACCENT : STYLE_NORMAL, true, session::followFloor);
        String label = "Floor " + session.floor();
        float labelW = plusX - gap - labelX;
        float lineH = lineHeight(font);
        drawText(renderer, font, fit(font, label, labelW), labelX,
                y + (height - lineH) / 2f, TEXT);
    }

    private void drawReadButtons(RenderManager renderer, Font font, MapSession session, float x, float y,
                                 float width) {
        boolean townRead = session.mapRead(false);
        boolean stashRead = session.mapRead(true);
        String townLabel = townRead ? "Town map: known" : "Read town map";
        String stashLabel = stashRead ? "Stash map: known" : "Read stash map";
        float buttonH = 24f;
        float gap = 4f;
        button(renderer, font, new Rect(x, y, width, buttonH), townLabel,
                townRead ? STYLE_NORMAL : STYLE_ACCENT, true, () -> session.readMap(false));
        button(renderer, font, new Rect(x, y + buttonH + gap, width, buttonH), stashLabel,
                stashRead ? STYLE_NORMAL : STYLE_ACCENT, true, () -> session.readMap(true));
    }

    private float tabContentHeight(Font font) {
        float lineH = lineHeight(font);
        switch (activeTab) {
            case TAB_LEGEND:
                return (MapScene.Kind.values().length + 1) * LEGEND_ROW;
            case TAB_LAYERS:
                return MapSession.Layer.values().length * LAYER_ROW;
            case TAB_PINS:
                return pinFilterHeight() + PINS_VISIBLE * PIN_ROW + PAGER_ROW;
            case TAB_DRAW:
                return 24f + 6f + lineH + 6f + 24f + 6f + lineH + 2f + lineH;
            case TAB_HISTORY:
                return lineH + 3f + lineH + 3f + lineH + 8f + 24f + 4f + 24f + 6f + lineH;
            case TAB_ROUTE:
                return lineH + 3f + lineH + 6f + lineH + 4f
                        + ROUTE_STOPS_VISIBLE * ROUTE_STOP_ROW + 4f + 24f + 4f + 24f;
            default:
                return 0f;
        }
    }

    private static float pinFilterHeight() {
        int rows = (MapSession.Category.values().length + 2) / 2;
        return rows * PIN_FILTER_ROW + (rows - 1) * PIN_FILTER_GAP + 6f;
    }

    private void drawLegend(RenderManager renderer, Font font, MapSession session, float x, float y) {
        MapPalette palette = MapPalette.of(session.theme());
        MapScene.Kind[] kinds = MapScene.Kind.values();
        float lineH = lineHeight(font);
        for (int i = 0; i < kinds.length; i++) {
            MapScene.Kind kind = kinds[i];
            float rowY = y + i * LEGEND_ROW;
            Rect swatch = new Rect(x, rowY + (LEGEND_ROW - 11f) / 2f, 11f, 11f);
            Color fill = palette.color(kind);
            if (fill != null) {
                renderer.fillRect(swatch, Paint.solid(fill));
            }
            renderer.strokeRect(swatch, 1f, Paint.solid(BORDER));
            drawText(renderer, font, kindName(kind), x + 18f,
                    rowY + (LEGEND_ROW - lineH) / 2f, TEXT);
        }
        float knownY = y + kinds.length * LEGEND_ROW;
        Rect knownSwatch = new Rect(x, knownY + (LEGEND_ROW - 11f) / 2f, 11f, 11f);
        renderer.fillRect(knownSwatch, Paint.solid(KNOWN_SWATCH));
        renderer.strokeRect(knownSwatch, 1f, Paint.solid(BORDER));
        drawText(renderer, font, "Known, not visited", x + 18f,
                knownY + (LEGEND_ROW - lineH) / 2f, MUTED);
    }

    private void drawLayers(RenderManager renderer, Font font, MapSession session, float x, float y,
                            float width) {
        MapSession.Layer[] layers = MapSession.Layer.values();
        float lineH = lineHeight(font);
        for (int i = 0; i < layers.length; i++) {
            MapSession.Layer layer = layers[i];
            float rowY = y + i * LAYER_ROW;
            Rect row = new Rect(x, rowY, width, LAYER_ROW - 2f);
            addHot(row, () -> session.toggle(layer));
            boolean visible = session.visible(layer);
            Rect track = new Rect(x, rowY + (LAYER_ROW - 2f - 12f) / 2f, 26f, 12f);
            if (visible) {
                renderer.roundedRect(track, 6f, TEAL);
            } else {
                renderer.roundedRect(track, 6f, BUTTON);
                renderer.strokeRoundedRect(track, 6f, 1f, Paint.solid(BUTTON_BORDER));
            }
            float knobX = visible ? track.right() - 6f : track.x() + 6f;
            Point knob = new Point(knobX, track.y() + 6f);
            renderer.fillCircle(knob, 4f, Paint.solid(visible ? Color.hex("#06231F") : MUTED));
            drawText(renderer, font, layerName(layer), x + 34f,
                    rowY + (LAYER_ROW - 2f - lineH) / 2f, visible ? TEXT : MUTED);
        }
    }

    private void drawPins(RenderManager renderer, Font font, MapPreview view, MapSession session,
                          float x, float y, float width) {
        MapSession.Category[] categories = MapSession.Category.values();
        int filterCount = categories.length + 1;
        int filterCols = 2;
        int filterRows = (filterCount + filterCols - 1) / filterCols;
        float filterGap = 3f;
        float colW = (width - filterGap) / 2f;
        for (int i = 0; i < filterCount; i++) {
            MapSession.Category category = i == 0 ? null : categories[i - 1];
            int col = i % filterCols;
            int row = i / filterCols;
            Rect rect = new Rect(x + col * (colW + filterGap),
                    y + row * (PIN_FILTER_ROW + PIN_FILTER_GAP), colW, PIN_FILTER_ROW);
            String label = category == null ? "All" : categoryName(category);
            boolean selected = category == pinFilter;
            button(renderer, font, rect, label, selected ? STYLE_ACCENT : STYLE_NORMAL, true, () -> {
                pinFilter = category;
                pinsPage = 0;
            });
        }
        float filterH = filterRows * PIN_FILTER_ROW + (filterRows - 1) * PIN_FILTER_GAP + 6f;
        float listY = y + filterH;

        List<MapSession.Pin> allPins = session.pins();
        if (allPins == null) {
            allPins = List.of();
        }
        List<MapSession.Pin> pins = new ArrayList<>();
        for (MapSession.Pin pin : allPins) {
            if (pin == null) {
                continue;
            }
            if (pinFilter == null || pin.category() == pinFilter) {
                pins.add(pin);
            }
        }
        float lineH = lineHeight(font);
        if (pins.isEmpty()) {
            String empty = allPins.isEmpty() ? "No pins yet" : "No pins in category";
            drawText(renderer, font, empty, x, listY + (PIN_ROW - lineH) / 2f, MUTED);
            drawText(renderer, font, fit(font, "Right-click the map to add one", width), x,
                    listY + PIN_ROW + (PIN_ROW - lineH) / 2f, DIM);
            return;
        }
        int pages = Math.max(1, (pins.size() + PINS_VISIBLE - 1) / PINS_VISIBLE);
        if (pinsPage < 0) {
            pinsPage = 0;
        }
        if (pinsPage >= pages) {
            pinsPage = pages - 1;
        }
        MapScene.Point target = view.target();
        float categoryW = 24f;
        float removeW = 22f;
        for (int slot = 0; slot < PINS_VISIBLE; slot++) {
            int index = pinsPage * PINS_VISIBLE + slot;
            if (index >= pins.size()) {
                break;
            }
            MapSession.Pin pin = pins.get(index);
            MapScene.Point point = pin.point();
            float rowY = listY + slot * PIN_ROW;
            Rect row = new Rect(x, rowY, width, PIN_ROW - 2f);
            addHot(row, () -> {
                if (point != null) {
                    session.camera(false).center(point.x(), point.y());
                    view.select(point);
                }
            });
            Rect categoryRect = new Rect(x, rowY + (PIN_ROW - 2f - 18f) / 2f, categoryW, 18f);
            categoryButton(renderer, font, categoryRect, pin, session);
            boolean selected = point != null && point.equals(target);
            String name = pin.name() == null ? "" : pin.name();
            float nameX = x + categoryW + 4f;
            float nameW = width - categoryW - 4f - removeW - 4f;
            String fitted = fit(font, name, nameW);
            drawText(renderer, font, fitted, nameX, rowY + (PIN_ROW - 2f - lineH) / 2f,
                    selected ? TEAL : TEXT);
            Rect remove = new Rect(x + width - removeW, rowY + 1f, removeW, PIN_ROW - 4f);
            button(renderer, font, remove, "X", STYLE_NORMAL, true, () -> session.removePin(pin));
        }

        float pagerY = listY + PINS_VISIBLE * PIN_ROW;
        float pagerH = PAGER_ROW - 4f;
        boolean canPrev = pinsPage > 0;
        boolean canNext = pinsPage < pages - 1;
        button(renderer, font, new Rect(x, pagerY, 26f, pagerH), "<", STYLE_NORMAL, canPrev,
                () -> pinsPage = Math.max(0, pinsPage - 1));
        button(renderer, font, new Rect(x + width - 26f, pagerY, 26f, pagerH), ">", STYLE_NORMAL,
                canNext, () -> pinsPage = Math.min(pages - 1, pinsPage + 1));
        String pageText = (pinsPage + 1) + " / " + pages;
        float pageW = textWidth(font, pageText);
        drawText(renderer, font, pageText, x + (width - pageW) / 2f,
                pagerY + (pagerH - lineH) / 2f, MUTED);
    }

    private void categoryButton(RenderManager renderer, Font font, Rect rect, MapSession.Pin pin,
                                MapSession session) {
        MapSession.Category category = pin.category();
        Color color = category == null ? null : MapExtras.color(category);
        if (color == null) {
            color = AMBER;
        }
        renderer.roundedRect(rect, 4f, color);
        renderer.strokeRoundedRect(rect, 4f, 1f, Paint.solid(color));
        String code = categoryCode(category);
        float lineH = lineHeight(font);
        drawText(renderer, font, code,
                rect.x() + (rect.width() - textWidth(font, code)) / 2f,
                rect.y() + (rect.height() - lineH) / 2f, Color.hex("#081118"));
        if (manualCategory(category)) {
            addHot(rect, () -> session.cycleCategory(pin));
        }
    }

    private void drawDrawTab(RenderManager renderer, Font font, MapSession session, float x, float y,
                             float width) {
        MapJournal journal = session.journal();
        MapJournal.Tool tool = journal.tool();
        float lineH = lineHeight(font);
        float rowH = 24f;
        float gap = 3f;
        float third = (width - 2f * gap) / 3f;
        MapJournal.Tool[] tools = {MapJournal.Tool.PAN, MapJournal.Tool.DRAW, MapJournal.Tool.RULER};
        String[] labels = {"Pan", "Draw", "Ruler"};
        for (int i = 0; i < tools.length; i++) {
            MapJournal.Tool candidate = tools[i];
            Rect rect = new Rect(x + i * (third + gap), y, third, rowH);
            button(renderer, font, rect, labels[i], tool == candidate ? STYLE_ACCENT : STYLE_NORMAL,
                    true, () -> journal.tool(candidate));
        }
        float cursorY = y + rowH + 6f;
        drawText(renderer, font, "Ruler: " + formatDistance(journal.measured()), x, cursorY, MUTED);
        cursorY += lineH + 6f;
        float half = (width - 4f) / 2f;
        button(renderer, font, new Rect(x, cursorY, half, rowH), "Undo", STYLE_NORMAL, true,
                journal::undo);
        button(renderer, font, new Rect(x + half + 4f, cursorY, half, rowH), "Clear ruler",
                STYLE_NORMAL, true, journal::clearRuler);
        cursorY += rowH + 6f;
        String hint1;
        String hint2;
        if (tool == MapJournal.Tool.DRAW) {
            hint1 = "Hold LMB on map to draw";
            hint2 = "Undo removes last stroke";
        } else if (tool == MapJournal.Tool.RULER) {
            hint1 = "Hold LMB on map to measure";
            hint2 = "Clear ruler resets length";
        } else {
            hint1 = "Drag on map to pan view";
            hint2 = "Draw: sketch, Ruler: measure";
        }
        drawText(renderer, font, fit(font, hint1, width), x, cursorY, MUTED);
        cursorY += lineH + 2f;
        drawText(renderer, font, fit(font, hint2, width), x, cursorY, DIM);
    }

    private void drawHistoryTab(RenderManager renderer, Font font, MapSession session, float x, float y,
                                float width) {
        MapJournal journal = session.journal();
        List<MapScene.Point> trail = journal.trail();
        int trailCount = trail == null ? 0 : trail.size();
        Map<MapScene.Point, Integer> heatmap = journal.heatmap();
        int heatCount = heatmap == null ? 0 : heatmap.size();
        float lineH = lineHeight(font);
        float rowH = 24f;
        float gap = 4f;
        float half = (width - gap) / 2f;
        float cursorY = y;
        drawText(renderer, font, "Distance: " + formatDistance(journal.distance()), x, cursorY, TEXT);
        cursorY += lineH + 3f;
        drawText(renderer, font, "Trail: " + trailCount + " points", x, cursorY, TEXT);
        cursorY += lineH + 3f;
        drawText(renderer, font, "Heat cells: " + heatCount, x, cursorY, TEXT);
        cursorY += lineH + 8f;
        button(renderer, font, new Rect(x, cursorY, half, rowH), "Heat",
                journal.heat() ? STYLE_ACCENT : STYLE_NORMAL, true, journal::toggleHeat);
        button(renderer, font, new Rect(x + half + gap, cursorY, half, rowH), "Tracking",
                journal.tracking() ? STYLE_ACCENT : STYLE_NORMAL, true, journal::toggleTracking);
        cursorY += rowH + gap;
        button(renderer, font, new Rect(x, cursorY, half, rowH), "Trail",
                session.visible(MapSession.Layer.TRAIL) ? STYLE_ACCENT : STYLE_NORMAL, true,
                () -> session.toggle(MapSession.Layer.TRAIL));
        button(renderer, font, new Rect(x + half + gap, cursorY, half, rowH),
                clearHistoryArmed ? "Confirm?" : "Clear history",
                clearHistoryArmed ? STYLE_ACCENT : STYLE_NORMAL, true, () -> {
                    if (!clearHistoryArmed) {
                        clearHistoryArmed = true;
                        return;
                    }
                    clearHistoryArmed = false;
                    journal.clearTrail();
                });
        cursorY += rowH + 6f;
        String hint = clearHistoryArmed
                ? "Click again to confirm clear"
                : "Resets trail and distance";
        drawText(renderer, font, fit(font, hint, width), x, cursorY,
                clearHistoryArmed ? AMBER : MUTED);
    }

    private void drawRouteTab(RenderManager renderer, Font font, MapPreview view, MapSession session,
                              float x, float y, float width) {
        List<MapScene.Point> route = session.route();
        boolean hasRoute = route != null && !route.isEmpty();
        List<MapScene.Point> stops = session.stops();
        if (stops == null) {
            stops = List.of();
        }
        float lineH = lineHeight(font);
        float rowH = 24f;
        float gap = 4f;
        float half = (width - gap) / 2f;
        float cursorY = y;
        if (hasRoute) {
            drawText(renderer, font, "Total: " + formatDistance(session.routeDistance()), x,
                    cursorY, TEXT);
        } else {
            drawText(renderer, font, "No active route", x, cursorY, MUTED);
        }
        cursorY += lineH + 3f;
        if (hasRoute) {
            drawText(renderer, font, "Remaining: " + formatDistance(session.remaining()), x,
                    cursorY, TEXT);
        } else {
            drawText(renderer, font, fit(font, "Use Navigate to start", width), x, cursorY, DIM);
        }
        cursorY += lineH + 6f;
        String stopsLabel = "Stops: " + stops.size();
        int pages = Math.max(1, (stops.size() + ROUTE_STOPS_VISIBLE - 1) / ROUTE_STOPS_VISIBLE);
        if (routeStopsPage < 0) {
            routeStopsPage = 0;
        }
        if (routeStopsPage >= pages) {
            routeStopsPage = pages - 1;
        }
        drawText(renderer, font, stopsLabel, x, cursorY, TEXT);
        if (pages > 1) {
            float pagerH = 16f;
            float pagerY = cursorY - 1f;
            float arrowW = 18f;
            float nextX = x + width - arrowW;
            String pageText = (routeStopsPage + 1) + "/" + pages;
            float pageW = textWidth(font, pageText);
            float pageX = nextX - 4f - pageW;
            float prevX = pageX - 4f - arrowW;
            button(renderer, font, new Rect(prevX, pagerY, arrowW, pagerH), "<", STYLE_NORMAL,
                    routeStopsPage > 0,
                    () -> routeStopsPage = Math.max(0, routeStopsPage - 1));
            drawText(renderer, font, pageText, pageX, cursorY, MUTED);
            button(renderer, font, new Rect(nextX, pagerY, arrowW, pagerH), ">", STYLE_NORMAL,
                    routeStopsPage < pages - 1,
                    () -> routeStopsPage = Math.min(pages - 1, routeStopsPage + 1));
        }
        cursorY += lineH + 4f;

        float guideButtonW = 44f;
        for (int slot = 0; slot < ROUTE_STOPS_VISIBLE; slot++) {
            float rowY = cursorY + slot * ROUTE_STOP_ROW;
            int index = routeStopsPage * ROUTE_STOPS_VISIBLE + slot;
            if (index < stops.size()) {
                MapScene.Point stop = stops.get(index);
                if (stop != null) {
                    float textW = width - guideButtonW - 4f;
                    drawText(renderer, font, fit(font, formatPoint(stop), textW), x,
                            rowY + (ROUTE_STOP_ROW - 2f - lineH) / 2f, TEXT);
                    Rect guide = new Rect(x + width - guideButtonW, rowY, guideButtonW,
                            ROUTE_STOP_ROW - 2f);
                    button(renderer, font, guide, "Guide", STYLE_NORMAL, true, () -> view.guide(stop));
                }
            } else if (slot == 0 && stops.isEmpty()) {
                drawText(renderer, font, "No stops", x, rowY + (ROUTE_STOP_ROW - 2f - lineH) / 2f,
                        DIM);
            }
        }
        cursorY += ROUTE_STOPS_VISIBLE * ROUTE_STOP_ROW + 4f;
        MapScene.Point target = view.target();
        MapScene.Point guidePoint = target;
        if (guidePoint == null && !stops.isEmpty()) {
            guidePoint = stops.get(0);
        }
        MapScene.Point goal = guidePoint;
        button(renderer, font, new Rect(x, cursorY, half, rowH), "Guide target", STYLE_NORMAL,
                goal != null, () -> view.guide(goal));
        button(renderer, font, new Rect(x + half + gap, cursorY, half, rowH), "Clear guide",
                STYLE_NORMAL, true, () -> view.guide(null));
        cursorY += rowH + gap;
        button(renderer, font, new Rect(x, cursorY, width, rowH), "Clear route", STYLE_NORMAL,
                hasRoute || !stops.isEmpty(), () -> {
                    routeStopsPage = 0;
                    session.clearRoute();
                });
    }

    private void drawRightStack(RenderManager renderer, Font font, MapPreview view, MapSession session,
                                Rect viewport, float topY) {
        float x = viewport.right() - MARGIN - RIGHT_STACK_WIDTH;
        if (x < viewport.x() + MARGIN) {
            x = viewport.x() + MARGIN;
        }
        float y = topY;
        Rect compass = new Rect(x, y, RIGHT_STACK_WIDTH, 46f);
        addHot(compass, () -> { });
        panel(renderer, compass, 7f, PANEL, BORDER);
        MapCamera camera = session.camera(false);
        double angle = camera.angle();
        Point dial = new Point(compass.x() + 24f, compass.y() + compass.height() / 2f);
        renderer.strokeCircle(dial, 15f, 1f, Paint.solid(BUTTON_BORDER));
        float dirX = (float) Math.sin(angle);
        float dirY = (float) -Math.cos(angle);
        Point tail = new Point(dial.x() - dirX * 8f, dial.y() - dirY * 8f);
        Point tip = new Point(dial.x() + dirX * 11f, dial.y() + dirY * 11f);
        renderer.strokeLine(tail, tip, 2f, Paint.solid(TEAL));
        renderer.fillCircle(tip, 2.5f, Paint.solid(TEAL));
        float lineH = lineHeight(font);
        drawText(renderer, font, "N", compass.x() + 50f,
                compass.y() + (compass.height() - lineH) / 2f, TEXT);

        float gap = 4f;
        float half = (RIGHT_STACK_WIDTH - gap) / 2f;
        float rowH = 26f;
        float rowY = compass.bottom() + 6f;
        button(renderer, font, new Rect(x, rowY, half, rowH), "+", STYLE_NORMAL, true,
                () -> session.camera(false).zoomAt(0.0, 0.0, ZOOM_IN));
        button(renderer, font, new Rect(x + half + gap, rowY, half, rowH), "-", STYLE_NORMAL, true,
                () -> session.camera(false).zoomAt(0.0, 0.0, ZOOM_OUT));
        rowY += rowH + gap;
        button(renderer, font, new Rect(x, rowY, half, rowH), "Rot L", STYLE_NORMAL, true,
                () -> session.camera(false).rotateAt(0.0, 0.0, -ROTATE_STEP));
        button(renderer, font, new Rect(x + half + gap, rowY, half, rowH), "Rot R", STYLE_NORMAL, true,
                () -> session.camera(false).rotateAt(0.0, 0.0, ROTATE_STEP));
        rowY += rowH + gap;
        button(renderer, font, new Rect(x, rowY, RIGHT_STACK_WIDTH, rowH), "Center", STYLE_NORMAL, true,
                () -> session.recenter(false));
        rowY += rowH + gap;
        Rect setupButton = new Rect(x, rowY, RIGHT_STACK_WIDTH, rowH);
        button(renderer, font, setupButton, "Mini setup",
                miniSetupOpen ? STYLE_ACCENT : STYLE_NORMAL, true,
                () -> miniSetupOpen = !miniSetupOpen);
        if (miniSetupOpen) {
            drawMiniSetup(renderer, font, view, viewport, setupButton);
        }
    }

    private void drawMiniSetup(RenderManager renderer, Font font, MapPreview view, Rect viewport,
                               Rect anchor) {
        MiniLayout layout = view.layoutMini();
        MiniLayout.State state = layout.state();
        boolean round = state != null && state.round();
        boolean follow = state != null && state.follow();
        boolean rotate = state != null && state.rotate();
        boolean autoZoom = state != null && state.autoZoom();

        float width = 196f;
        float maxWidth = viewport.width() - 2f * MARGIN;
        if (maxWidth > 0f && width > maxWidth) {
            width = maxWidth;
        }
        float padding = 10f;
        float gap = 4f;
        float rowH = 24f;
        float contentW = width - 2f * padding;
        float half = (contentW - gap) / 2f;
        float lineH = lineHeight(font);
        float hintsH = lineH * 2f + 2f;
        float height = padding + lineH + 6f + rowH * 3f + gap * 2f + 8f + hintsH + padding;

        float statusTop = viewport.bottom() - MARGIN - STATUS_HEIGHT;
        float maxBottom = statusTop - 4f;
        float y = anchor.bottom() + 6f;
        if (y + height > maxBottom) {
            y = maxBottom - height;
        }
        if (y < viewport.y() + MARGIN) {
            y = viewport.y() + MARGIN;
        }
        float x = viewport.right() - MARGIN - width;
        if (x < viewport.x() + MARGIN) {
            x = viewport.x() + MARGIN;
        }
        Rect panelRect = new Rect(x, y, width, height);
        addHot(panelRect, () -> { });
        panel(renderer, panelRect, 6f, PANEL_DEEP, BORDER);

        float textX = x + padding;
        float textY = y + padding;
        drawText(renderer, font, "Mini setup", textX, textY, TEAL);
        textY += lineH + 6f;

        float left = textX;
        float right = textX + half + gap;
        button(renderer, font, new Rect(left, textY, half, rowH), "Follow",
                follow ? STYLE_ACCENT : STYLE_NORMAL, true, () -> {
                    layout.toggleFollow();
                    view.applyMini();
                });
        button(renderer, font, new Rect(right, textY, half, rowH), "Heading up",
                rotate ? STYLE_ACCENT : STYLE_NORMAL, true, () -> {
                    layout.toggleRotate();
                    view.applyMini();
                });
        textY += rowH + gap;
        button(renderer, font, new Rect(left, textY, half, rowH), "Auto zoom",
                autoZoom ? STYLE_ACCENT : STYLE_NORMAL, true, () -> {
                    layout.toggleAutoZoom();
                    view.applyMini();
                });
        button(renderer, font, new Rect(right, textY, half, rowH), round ? "Round" : "Square",
                round ? STYLE_ACCENT : STYLE_NORMAL, true, () -> {
                    layout.toggleRound();
                    view.applyMini();
                });
        textY += rowH + gap;
        button(renderer, font, new Rect(left, textY, contentW, rowH), "Reset", STYLE_NORMAL, true, () -> {
            layout.reset();
            view.applyMini();
        });
        textY += rowH + 8f;
        drawText(renderer, font, "Arrows: move minimap", textX, textY, MUTED);
        textY += lineH + 2f;
        drawText(renderer, font, "Stripes: resize minimap", textX, textY, MUTED);
    }

    private void drawSelection(RenderManager renderer, Font font, MapPreview view, MapSession session,
                               Rect viewport) {
        MapScene.Point target = view.target();
        if (target == null) {
            return;
        }
        MapCamera camera = session.camera(false);
        float centerX = viewport.x() + viewport.width() / 2f;
        float centerY = viewport.y() + viewport.height() / 2f;
        float sx = centerX + (float) camera.screenX(target.x(), target.y());
        float sy = centerY + (float) camera.screenY(target.x(), target.y());
        if (sx >= viewport.x() - 12f && sx <= viewport.right() + 12f
                && sy >= viewport.y() - 12f && sy <= viewport.bottom() + 12f) {
            Point ring = new Point(sx, sy);
            renderer.strokeCircle(ring, 10f, 2f, Paint.solid(TEAL));
            renderer.fillCircle(ring, 2.5f, Paint.solid(TEAL));
        }

        float lineH = lineHeight(font);
        String coords = "Target  " + formatPoint(target);
        String navLabel = "Navigate";
        String pinLabel = "Add pin";
        float navW = Math.max(64f, textWidth(font, navLabel) + 20f);
        float pinW = Math.max(60f, textWidth(font, pinLabel) + 20f);
        float barW = 10f + textWidth(font, coords) + 8f + navW + 6f + pinW + 10f;
        float barH = 32f;
        float statusTop = viewport.bottom() - MARGIN - STATUS_HEIGHT;
        float barY = statusTop - MARGIN - barH;
        float barX = clamp(centerX - barW / 2f, viewport.x() + MARGIN, viewport.right() - MARGIN - barW);
        Rect bar = new Rect(barX, barY, barW, barH);
        addHot(bar, () -> { });
        panel(renderer, bar, 7f, PANEL, BORDER);
        drawText(renderer, font, coords, bar.x() + 10f, bar.y() + (barH - lineH) / 2f, TEXT);
        float buttonX = bar.x() + 10f + textWidth(font, coords) + 8f;
        float buttonY = bar.y() + (barH - 24f) / 2f;
        boolean canNavigate = view.preview() || session.known(target);
        button(renderer, font, new Rect(buttonX, buttonY, navW, 24f), navLabel, STYLE_ACCENT, canNavigate,
                view::navigate);
        button(renderer, font, new Rect(buttonX + navW + 6f, buttonY, pinW, 24f), pinLabel,
                STYLE_NORMAL, true, () -> view.beginPin(target));
    }

    private void drawStatus(RenderManager renderer, Font font, MapPreview view, MapSession session,
                            Rect viewport) {
        float width = Math.max(0f, viewport.width() - 2f * MARGIN);
        Rect status = new Rect(viewport.x() + MARGIN, viewport.bottom() - MARGIN - STATUS_HEIGHT,
                width, STATUS_HEIGHT);
        if (status.width() <= 0f) {
            return;
        }
        addHot(status, () -> { });
        panel(renderer, status, 6f, PANEL, BORDER);
        float lineH = lineHeight(font);
        float textY = status.y() + (status.height() - lineH) / 2f;
        MapCamera camera = session.camera(false);
        MapScene.Point cursor = view.worldCursor();
        String coords;
        if (cursor != null) {
            coords = String.format(Locale.ROOT, "X %.0f   Y %.0f", cursor.x(), cursor.y());
        } else {
            coords = String.format(Locale.ROOT, "Center %.0f, %.0f", camera.x(), camera.y());
        }
        String leftText = coords + "   |   " + String.format(Locale.ROOT, "Zoom %.2fx", camera.scale());
        float leftX = status.x() + 10f;
        drawText(renderer, font, leftText, leftX, textY, TEXT);
        float leftEnd = leftX + textWidth(font, leftText);
        float rightEdge = status.right() - 10f;

        List<MapScene.Point> route = session.route();
        if (route != null && !route.isEmpty()) {
            String clearLabel = "Clear";
            float clearW = Math.max(46f, textWidth(font, clearLabel) + 16f);
            Rect clear = new Rect(rightEdge - clearW, status.y() + 3f, clearW, status.height() - 6f);
            button(renderer, font, clear, clearLabel, STYLE_NORMAL, true, session::clearRoute);
            rightEdge = clear.x() - 8f;
            String routeText = String.format(Locale.ROOT, "Route %.1f", session.routeDistance());
            float routeW = textWidth(font, routeText);
            drawText(renderer, font, routeText, rightEdge - routeW, textY, TEAL);
            rightEdge -= routeW + 12f;
        }
        String hintsFull = "Drag: pan   RMB drag: rotate   Wheel: zoom   Q/E: rotate";
        String hintsCompact = "Drag: pan   RMB drag/Q/E: rotate   Wheel: zoom";
        String message = view.message();
        boolean hasMessage = message != null && !message.isEmpty();
        float messageX = leftEnd + 14f;
        if (hasMessage && rightEdge - messageX > 24f) {
            String fitted = fit(font, message, rightEdge - messageX);
            drawText(renderer, font, fitted, messageX, textY, MESSAGE);
            float hintMinX = messageX + textWidth(font, fitted) + 12f;
            drawHints(renderer, font, rightEdge, hintMinX, textY, hintsFull, hintsCompact);
        } else {
            drawHints(renderer, font, rightEdge, leftEnd + 10f, textY, hintsFull, hintsCompact);
        }
    }

    private void drawHints(RenderManager renderer, Font font, float rightEdge, float minX, float y,
                           String full, String compact) {
        float available = rightEdge - minX;
        if (available <= 24f) {
            return;
        }
        String chosen = null;
        if (textWidth(font, full) <= available) {
            chosen = full;
        } else if (textWidth(font, compact) <= available) {
            chosen = compact;
        }
        if (chosen != null) {
            drawText(renderer, font, chosen, rightEdge - textWidth(font, chosen), y, MUTED);
        }
    }

    private void drawMini(RenderManager renderer, Font font, MapPreview view, MapSession session) {
        Rect viewport = view.localBounds();
        if (viewport.width() <= 0f || viewport.height() <= 0f) {
            return;
        }
        Rect map = view.mapBounds();
        if (map == null || map.width() <= 0f || map.height() <= 0f) {
            return;
        }
        MapScene.Point target = view.target();
        if (target != null) {
            MapCamera camera = session.camera(true);
            float centerX = map.x() + map.width() / 2f;
            float centerY = map.y() + map.height() / 2f;
            float sx = centerX + (float) camera.screenX(target.x(), target.y());
            float sy = centerY + (float) camera.screenY(target.x(), target.y());
            boolean inside;
            if (view.round()) {
                float radius = Math.min(map.width(), map.height()) / 2f;
                // Ring radius 8 plus half of the 2 px stroke must stay inside the circular mask.
                float limit = radius - 9f;
                float dx = sx - centerX;
                float dy = sy - centerY;
                inside = limit > 0f && dx * dx + dy * dy <= limit * limit;
            } else {
                inside = sx >= map.x() + 11f && sx <= map.right() - 11f
                        && sy >= map.y() + 11f && sy <= map.bottom() - 11f;
            }
            if (inside) {
                Point ring = new Point(sx, sy);
                renderer.strokeCircle(ring, 8f, 2f, Paint.solid(TEAL));
                renderer.fillCircle(ring, 2f, Paint.solid(TEAL));
            }
        }

        if (view.round()) {
            Point center = new Point(map.x() + map.width() / 2f, map.y() + map.height() / 2f);
            float radius = Math.min(map.width(), map.height()) / 2f;
            if (radius > 1f) {
                renderer.strokeCircle(center, radius - 0.75f, 1.5f, Paint.solid(FRAME));
            }
        } else {
            renderer.strokeRoundedRect(map, 4f, 1.5f, Paint.solid(FRAME));
        }

        drawMiniHandles(renderer, view);
        drawMiniControls(renderer, font, view, map);
    }

    private void drawMiniHandles(RenderManager renderer, MapPreview view) {
        Rect move = view.miniMoveHandle();
        if (move != null && move.width() > 0f && move.height() > 0f) {
            drawMoveHandle(renderer, move);
        }
        Rect resize = view.miniResizeHandle();
        if (resize != null && resize.width() > 0f && resize.height() > 0f) {
            drawResizeHandle(renderer, resize);
        }
    }

    private void drawMoveHandle(RenderManager renderer, Rect rect) {
        Rect box = handleBox(rect);
        panel(renderer, box, 4f, PANEL_DEEP, BUTTON_BORDER);
        float cx = box.x() + box.width() / 2f;
        float cy = box.y() + box.height() / 2f;
        float len = Math.min(box.width(), box.height()) * 0.27f;
        float head = Math.max(2f, len * 0.45f);
        Paint paint = Paint.solid(TEAL);
        renderer.strokeLine(new Point(cx - len, cy), new Point(cx + len, cy), 1.5f, paint);
        renderer.strokeLine(new Point(cx, cy - len), new Point(cx, cy + len), 1.5f, paint);
        renderer.strokeLine(new Point(cx + len, cy), new Point(cx + len - head, cy - head), 1.5f, paint);
        renderer.strokeLine(new Point(cx + len, cy), new Point(cx + len - head, cy + head), 1.5f, paint);
        renderer.strokeLine(new Point(cx - len, cy), new Point(cx - len + head, cy - head), 1.5f, paint);
        renderer.strokeLine(new Point(cx - len, cy), new Point(cx - len + head, cy + head), 1.5f, paint);
        renderer.strokeLine(new Point(cx, cy - len), new Point(cx - head, cy - len + head), 1.5f, paint);
        renderer.strokeLine(new Point(cx, cy - len), new Point(cx + head, cy - len + head), 1.5f, paint);
        renderer.strokeLine(new Point(cx, cy + len), new Point(cx - head, cy + len - head), 1.5f, paint);
        renderer.strokeLine(new Point(cx, cy + len), new Point(cx + head, cy + len - head), 1.5f, paint);
    }

    private void drawResizeHandle(RenderManager renderer, Rect rect) {
        Rect box = handleBox(rect);
        panel(renderer, box, 4f, PANEL_DEEP, BUTTON_BORDER);
        float inset = Math.min(box.width(), box.height()) * 0.28f;
        float left = box.x() + inset;
        float right = box.right() - inset;
        float top = box.y() + inset;
        float bottom = box.bottom() - inset;
        float step = (right - left) * 0.32f;
        Paint paint = Paint.solid(TEAL);
        for (int i = 0; i < 3; i++) {
            float offset = i * step;
            renderer.strokeLine(new Point(left + offset, bottom), new Point(right, top + offset),
                    1.5f, paint);
        }
    }

    private static Rect handleBox(Rect rect) {
        float inset = 2f;
        float width = Math.max(0f, rect.width() - 2f * inset);
        float height = Math.max(0f, rect.height() - 2f * inset);
        return new Rect(rect.x() + inset, rect.y() + inset, width, height);
    }

    private void drawMiniControls(RenderManager renderer, Font font, MapPreview view, Rect map) {
        MiniLayout layout = view.layoutMini();
        MiniLayout.State state = layout.state();
        boolean round = state != null && state.round();
        boolean follow = state != null && state.follow();
        boolean rotate = state != null && state.rotate();
        boolean autoZoom = state != null && state.autoZoom();

        String[] row1Labels = {"Full", round ? "Round" : "Square", "+", "-", "Close"};
        Runnable[] row1Actions = {
                () -> view.show(MapPreview.Mode.FULL),
                () -> {
                    layout.toggleRound();
                    view.applyMini();
                },
                () -> view.zoomMini(ZOOM_IN),
                () -> view.zoomMini(ZOOM_OUT),
                () -> view.show(MapPreview.Mode.CLOSED)
        };
        int[] row1Styles = {
                STYLE_ACCENT,
                round ? STYLE_ACCENT : STYLE_NORMAL,
                STYLE_NORMAL,
                STYLE_NORMAL,
                STYLE_NORMAL
        };
        String[] row2Labels = {"Follow", "Heading", "Auto"};
        Runnable[] row2Actions = {
                () -> {
                    layout.toggleFollow();
                    view.applyMini();
                },
                () -> {
                    layout.toggleRotate();
                    view.applyMini();
                },
                () -> {
                    layout.toggleAutoZoom();
                    view.applyMini();
                }
        };
        int[] row2Styles = {
                follow ? STYLE_ACCENT : STYLE_NORMAL,
                rotate ? STYLE_ACCENT : STYLE_NORMAL,
                autoZoom ? STYLE_ACCENT : STYLE_NORMAL
        };

        float gap = 3f;
        float buttonH = 24f;
        float rowGap = 4f;
        float x = map.x();
        float y = map.bottom() + 6f;
        drawMiniRow(renderer, font, x, y, map.width(), row1Labels, row1Actions, row1Styles, gap, buttonH);
        drawMiniRow(renderer, font, x, y + buttonH + rowGap, map.width(), row2Labels, row2Actions,
                row2Styles, gap, buttonH);
    }

    private void drawMiniRow(RenderManager renderer, Font font, float x, float y, float width,
                             String[] labels, Runnable[] actions, int[] styles, float gap, float height) {
        if (labels == null || labels.length == 0 || width <= 0f) {
            return;
        }
        float available = Math.max(0f, width - gap * (labels.length - 1));
        float[] widths = new float[labels.length];
        float total = 0f;
        for (int i = 0; i < labels.length; i++) {
            String symbol = labels[i];
            float minWidth = "+".equals(symbol) || "-".equals(symbol) ? 22f : 24f;
            float natural = Math.max(minWidth, textWidth(font, symbol) + 8f);
            widths[i] = natural;
            total += natural;
        }
        if (total > available && total > 0f) {
            float scale = available / total;
            float adjusted = 0f;
            for (int i = 0; i < widths.length; i++) {
                widths[i] = Math.max(16f, widths[i] * scale);
                adjusted += widths[i];
            }
            if (adjusted > available && adjusted > 0f) {
                float shrink = available / adjusted;
                for (int i = 0; i < widths.length; i++) {
                    widths[i] *= shrink;
                }
            }
        }
        float cursor = x;
        for (int i = 0; i < labels.length; i++) {
            float w = Math.max(0f, widths[i]);
            Rect rect = new Rect(cursor, y, w, height);
            if (w > 0f) {
                button(renderer, font, rect, labels[i], styles[i], true, actions[i]);
            }
            cursor += w + gap;
        }
    }

    private void drawPopup(RenderManager renderer, Font font, MapPreview view, MapSession session) {
        MapScene.Point point = popupPoint;
        if (point == null) {
            return;
        }
        Rect viewport = view.localBounds();
        if (viewport.width() <= 0f || viewport.height() <= 0f) {
            return;
        }
        float lineH = lineHeight(font);
        String title = "Location";
        String coords = formatPoint(point);
        List<MapScene.Point> route = session.route();
        boolean hasRoute = route != null && !route.isEmpty();
        boolean known = session.known(point);
        boolean full = view.mode() == MapPreview.Mode.FULL;
        MapContext context = full ? session.detailsContext() : null;
        MapScene.Person nearest = context == null ? null
                : context.nearest(point, session.camera(false).scale());
        MapScene.Person playerTarget = null;
        if (nearest != null) {
            MapScene.Point targetPoint = nearest.point();
            if (!nearest.local() && targetPoint != null && session.known(targetPoint)
                    && session.visible(MapSession.Layer.PLAYERS)) {
                playerTarget = nearest;
            }
        }
        MapSession.Pin nearestPin = nearestPersonalPin(session, point);
        final MapSession.Pin sharePin = nearestPin;

        boolean permTeleport = allowed(context, MapContext.Action.TELEPORT);
        boolean permToPlayer = allowed(context, MapContext.Action.TO_PLAYER);
        boolean permBring = allowed(context, MapContext.Action.BRING);
        boolean permZones = allowed(context, MapContext.Action.ZONES);
        boolean permPingFaction = allowed(context, MapContext.Action.PING_FACTION);
        boolean permPingHouse = allowed(context, MapContext.Action.PING_HOUSE);
        boolean permShareFaction = allowed(context, MapContext.Action.SHARE_FACTION);
        boolean permShareHouse = allowed(context, MapContext.Action.SHARE_HOUSE);
        boolean hasGroupPerm = permPingFaction || permPingHouse || permShareFaction || permShareHouse;
        boolean hasAdminPerm = permTeleport || permToPlayer || permBring || permZones;
        if (popupPage == POPUP_GROUP && !hasGroupPerm) {
            popupPage = POPUP_MAIN;
        }
        if (popupPage == POPUP_ADMIN && !hasAdminPerm) {
            popupPage = POPUP_MAIN;
        }

        List<PopupItem> items = new ArrayList<>();
        List<String> hints = new ArrayList<>();
        if (popupPage == POPUP_MAIN) {
            items.add(new PopupItem("Center here", STYLE_NORMAL, true, () -> {
                closePopup();
                boolean mini = view.mode() == MapPreview.Mode.MINI;
                if (mini) {
                    MiniLayout layout = view.layoutMini();
                    MiniLayout.State state = layout.state();
                    if (state == null || state.follow()) {
                        layout.toggleFollow();
                        view.applyMini();
                    }
                }
                session.camera(mini).center(point.x(), point.y());
            }));
            items.add(new PopupItem("Add pin", STYLE_NORMAL, true, () -> {
                closePopup();
                if (view.mode() == MapPreview.Mode.MINI) {
                    if (!view.preview()) {
                        session.addPin("", point);
                        view.select(point);
                        return;
                    }
                    view.show(MapPreview.Mode.FULL);
                }
                view.beginPin(point);
            }));
            boolean canNavigate = view.preview() || known;
            items.add(new PopupItem("Navigate", STYLE_ACCENT, canNavigate, () -> {
                closePopup();
                view.select(point);
                view.navigate();
            }));
            if (hasRoute) {
                items.add(new PopupItem("Add stop", STYLE_NORMAL, true, () -> {
                    closePopup();
                    view.appendStop(point);
                }));
            }
            if (hasGroupPerm) {
                items.add(new PopupItem("Group >", STYLE_NORMAL, true, () -> {
                    popupPage = POPUP_GROUP;
                    popupBringArmed = false;
                    popupBringTarget = null;
                }));
            }
            if (hasAdminPerm) {
                items.add(new PopupItem("Admin >", STYLE_NORMAL, true, () -> {
                    popupPage = POPUP_ADMIN;
                    popupBringArmed = false;
                    popupBringTarget = null;
                }));
            }
        } else if (popupPage == POPUP_GROUP) {
            if (known && permPingFaction) {
                items.add(new PopupItem("Ping Faction chat", STYLE_NORMAL, true, () -> {
                    closePopup();
                    view.action(new MapContext.Request(MapContext.Action.PING_FACTION, point, ""));
                }));
            }
            if (known && permPingHouse) {
                items.add(new PopupItem("Ping House chat", STYLE_NORMAL, true, () -> {
                    closePopup();
                    view.action(new MapContext.Request(MapContext.Action.PING_HOUSE, point, ""));
                }));
            }
            if (!known && (permPingFaction || permPingHouse)) {
                hints.add("Pings need a known point");
            }
            if (sharePin != null) {
                final String pinName = sharePin.name() == null ? "" : sharePin.name();
                final MapScene.Point pinPoint = sharePin.point();
                if (permShareFaction) {
                    items.add(new PopupItem("Share pin: Faction", STYLE_NORMAL, true, () -> {
                        closePopup();
                        view.action(new MapContext.Request(MapContext.Action.SHARE_FACTION, pinPoint,
                                pinName));
                    }));
                }
                if (permShareHouse) {
                    items.add(new PopupItem("Share pin: House", STYLE_NORMAL, true, () -> {
                        closePopup();
                        view.action(new MapContext.Request(MapContext.Action.SHARE_HOUSE, pinPoint,
                                pinName));
                    }));
                }
            } else if (permShareFaction || permShareHouse) {
                hints.add("Share needs a personal pin within 16 px");
            }
            items.add(new PopupItem("Back", STYLE_NORMAL, true, () -> {
                popupPage = POPUP_MAIN;
                popupBringArmed = false;
                popupBringTarget = null;
            }));
        } else {
            if (permTeleport) {
                items.add(new PopupItem("Teleport here", STYLE_NORMAL, true, () -> {
                    closePopup();
                    view.action(new MapContext.Request(MapContext.Action.TELEPORT, point, ""));
                }));
            }
            if (permZones) {
                items.add(new PopupItem("Zone editor", STYLE_NORMAL, true, () -> {
                    closePopup();
                    view.action(new MapContext.Request(MapContext.Action.ZONES, point, ""));
                }));
            }
            if (permToPlayer || permBring) {
                final MapScene.Person target = playerTarget;
                if (target != null) {
                    final MapScene.Point targetPoint = target.point();
                    final String targetName = personName(target);
                    if (permToPlayer) {
                        items.add(new PopupItem("To player: " + targetName, STYLE_NORMAL, true, () -> {
                            closePopup();
                            view.action(new MapContext.Request(MapContext.Action.TO_PLAYER, targetPoint,
                                    targetName));
                        }));
                    }
                    if (permBring) {
                        boolean bringArmedForTarget = popupBringArmed
                                && targetName.equals(popupBringTarget);
                        final String bringLabel = bringArmedForTarget
                                ? "Confirm bring: " + targetName
                                : "Bring: " + targetName;
                        items.add(new PopupItem(bringLabel, STYLE_NORMAL, true, () -> {
                            if (!(popupBringArmed && targetName.equals(popupBringTarget))) {
                                popupBringArmed = true;
                                popupBringTarget = targetName;
                                return;
                            }
                            popupBringArmed = false;
                            popupBringTarget = null;
                            closePopup();
                            view.action(new MapContext.Request(MapContext.Action.BRING, targetPoint,
                                    targetName));
                        }));
                        hints.add("Bring asks for confirmation");
                    }
                } else {
                    hints.add("No visible player nearby");
                }
            }
            items.add(new PopupItem("Back", STYLE_NORMAL, true, () -> {
                popupPage = POPUP_MAIN;
                popupBringArmed = false;
                popupBringTarget = null;
            }));
        }

        float contentW = Math.max(textWidth(font, coords), textWidth(font, title));
        for (PopupItem item : items) {
            contentW = Math.max(contentW, textWidth(font, item.label()) + 26f);
        }
        for (String hint : hints) {
            contentW = Math.max(contentW, textWidth(font, hint) + 4f);
        }
        contentW = Math.max(148f, Math.min(280f, contentW));
        float padding = 10f;
        float buttonH = 24f;
        float gap = 4f;
        float width = contentW + 2f * padding;
        float bodyH = padding + lineH + 2f + lineH + 8f;
        float buttonsH = items.isEmpty() ? 0f
                : items.size() * buttonH + (items.size() - 1) * gap;
        float hintsH = hints.isEmpty() ? 0f
                : 6f + hints.size() * lineH + (hints.size() - 1) * 2f;
        float height = bodyH + buttonsH + hintsH + padding;
        float x = clamp(popupX, viewport.x() + 4f, viewport.right() - 4f - width);
        float y = clamp(popupY, viewport.y() + 4f, viewport.bottom() - 4f - height);
        Rect rect = new Rect(x, y, width, height);
        popupRect = rect;
        addHot(rect, () -> { });
        panel(renderer, rect, 6f, PANEL_DEEP, TEAL.withAlpha(0.65f));

        float textX = x + padding;
        float textY = y + padding;
        drawText(renderer, font, title, textX, textY, TEAL);
        textY += lineH + 2f;
        drawText(renderer, font, coords, textX, textY, TEXT);
        textY += lineH + 8f;

        float buttonX = x + padding;
        float buttonW = width - 2f * padding;
        for (int i = 0; i < items.size(); i++) {
            PopupItem item = items.get(i);
            button(renderer, font, new Rect(buttonX, textY, buttonW, buttonH), item.label(),
                    item.style(), item.enabled(), item.action());
            textY += buttonH + (i < items.size() - 1 ? gap : 0f);
        }
        if (!hints.isEmpty()) {
            textY += 6f;
            for (int i = 0; i < hints.size(); i++) {
                drawText(renderer, font, fit(font, hints.get(i), buttonW), buttonX, textY, MUTED);
                textY += lineH + (i < hints.size() - 1 ? 2f : 0f);
            }
        }
    }

    private void drawInput(RenderManager renderer, Font font, MapPreview view) {
        Rect viewport = view.localBounds();
        if (viewport.width() <= 0f || viewport.height() <= 0f) {
            return;
        }
        renderer.fillRect(viewport, Paint.solid(Color.hex("#04090D").withAlpha(0.55f)));
        addHot(viewport, () -> { });

        String value = view.input();
        if (value == null) {
            value = "";
        }
        boolean naming = view.naming();
        String title = naming ? "Name pin" : "Search map";
        String prompt = naming ? "Enter a name for the new pin" : "Search by place name or X,Y";
        String hint = "Enter - confirm    Esc - cancel";
        float lineH = lineHeight(font);
        float padding = 14f;
        float width = Math.min(440f, Math.max(220f, viewport.width() - 32f));
        float fieldH = Math.max(28f, lineH + 12f);
        float height = padding + lineH + 6f + lineH + 8f + fieldH + 8f + lineH + padding;
        float x = viewport.x() + (viewport.width() - width) / 2f;
        float y = viewport.y() + Math.max(16f, viewport.height() * 0.24f);
        Rect rect = new Rect(x, y, width, height);
        addHot(rect, () -> { });
        panel(renderer, rect, 8f, PANEL_DEEP, TEAL_FILL);

        float textX = x + padding;
        float textY = y + padding;
        drawText(renderer, font, title, textX, textY, TEAL);
        textY += lineH + 6f;
        drawText(renderer, font, prompt, textX, textY, MUTED);
        textY += lineH + 8f;
        Rect field = new Rect(textX, textY, width - 2f * padding, fieldH);
        panel(renderer, field, 5f, INPUT_BG, TEAL_FILL);
        String shown = value + "|";
        float maxTextW = field.width() - 16f;
        if (textWidth(font, shown) > maxTextW) {
            int start = 0;
            while (start < shown.length() - 1
                    && textWidth(font, shown.substring(start)) > maxTextW) {
                start++;
            }
            shown = shown.substring(start);
        }
        drawText(renderer, font, shown, field.x() + 8f, field.y() + (field.height() - lineH) / 2f, TEXT);
        textY += fieldH + 8f;
        drawText(renderer, font, hint, textX, textY, MUTED);
    }

    private void button(RenderManager renderer, Font font, Rect rect, String label, int style,
                        boolean enabled, Runnable action) {
        Color fill;
        Color border;
        Color labelColor;
        if (!enabled) {
            fill = Color.hex("#111B24");
            border = Color.hex("#1D2A36");
            labelColor = DIM;
        } else if (style == STYLE_ACCENT) {
            fill = TEAL_FILL;
            border = TEAL;
            labelColor = TEXT;
        } else {
            fill = BUTTON;
            border = BUTTON_BORDER;
            labelColor = TEXT;
        }
        panel(renderer, rect, 5f, fill, border);
        float lineH = lineHeight(font);
        float textX = rect.x() + (rect.width() - textWidth(font, label)) / 2f;
        float textY = rect.y() + (rect.height() - lineH) / 2f;
        drawText(renderer, font, label, textX, textY, labelColor);
        if (enabled && action != null) {
            addHot(rect, action);
        }
    }

    private void addHot(Rect bounds, Runnable action) {
        hots.add(new Hot(bounds, action));
    }

    private void closePopup() {
        popupOpen = false;
        popupPoint = null;
        popupRect = null;
        popupPage = POPUP_MAIN;
        popupBringArmed = false;
        popupBringTarget = null;
    }

    private static void panel(RenderManager renderer, Rect rect, float radius, Color fill, Color border) {
        renderer.roundedRect(rect, radius, fill);
        renderer.strokeRoundedRect(rect, radius, 1f, Paint.solid(border));
    }

    private static void drawText(RenderManager renderer, Font font, String text, float x, float y,
                                 Color color) {
        if (font == null || text == null || text.isEmpty()) {
            return;
        }
        renderer.text(font, text, x, y, color);
    }

    private static float textWidth(Font font, String text) {
        if (text == null || text.isEmpty()) {
            return 0f;
        }
        if (font == null) {
            return text.length() * 6.5f;
        }
        return font.measure(text).width();
    }

    private static float lineHeight(Font font) {
        return font == null ? 14f : font.lineHeight();
    }

    private static String fit(Font font, String text, float maxWidth) {
        if (text == null) {
            return "";
        }
        if (maxWidth <= 0f || textWidth(font, text) <= maxWidth) {
            return text;
        }
        String suffix = "...";
        if (textWidth(font, suffix) >= maxWidth) {
            return "";
        }
        for (int end = text.length() - 1; end > 0; end--) {
            String candidate = text.substring(0, end) + suffix;
            if (textWidth(font, candidate) <= maxWidth) {
                return candidate;
            }
        }
        return suffix;
    }

    private static float clamp(float value, float min, float max) {
        if (max < min) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static String formatPoint(MapScene.Point point) {
        if (point == null) {
            return "-";
        }
        return String.format(Locale.ROOT, "X %.0f, Y %.0f", point.x(), point.y());
    }

    private static boolean allowed(MapContext context, MapContext.Action action) {
        return context != null && context.allowed(action);
    }

    private static String personName(MapScene.Person person) {
        if (person == null || person.name() == null) {
            return "";
        }
        return person.name();
    }

    private static MapSession.Pin nearestPersonalPin(MapSession session, MapScene.Point point) {
        if (session == null || point == null) {
            return null;
        }
        List<MapSession.Pin> pins = session.pins();
        if (pins == null || pins.isEmpty()) {
            return null;
        }
        MapCamera camera = session.camera(false);
        double px = camera.screenX(point.x(), point.y());
        double py = camera.screenY(point.x(), point.y());
        MapSession.Pin best = null;
        double bestDistance = 16.0 * 16.0;
        for (MapSession.Pin pin : pins) {
            if (pin == null || pin.point() == null) {
                continue;
            }
            if (automaticCategory(pin.category())) {
                continue;
            }
            if (!session.known(pin.point())) {
                continue;
            }
            double dx = camera.screenX(pin.point().x(), pin.point().y()) - px;
            double dy = camera.screenY(pin.point().x(), pin.point().y()) - py;
            double distance = dx * dx + dy * dy;
            if (distance <= bestDistance) {
                best = pin;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static boolean automaticCategory(MapSession.Category category) {
        return category == MapSession.Category.DEATH || category == MapSession.Category.PARKING;
    }

    private static boolean manualCategory(MapSession.Category category) {
        return category != null && !automaticCategory(category);
    }

    private static String categoryName(MapSession.Category category) {
        if (category == null) {
            return "All";
        }
        switch (category) {
            case GENERAL:
                return "General";
            case HOME:
                return "Home";
            case SUPPLIES:
                return "Supplies";
            case DANGER:
                return "Danger";
            case DEATH:
                return "Death";
            case PARKING:
                return "Parking";
            default:
                return category.name();
        }
    }

    private static String categoryCode(MapSession.Category category) {
        if (category == null) {
            return "?";
        }
        switch (category) {
            case GENERAL:
                return "GE";
            case HOME:
                return "HO";
            case SUPPLIES:
                return "SU";
            case DANGER:
                return "DA";
            case DEATH:
                return "DE";
            case PARKING:
                return "PA";
            default:
                return "?";
        }
    }

    private static String formatDistance(double meters) {
        double value = Double.isFinite(meters) && meters > 0.0 ? meters : 0.0;
        if (value >= 1000.0) {
            return String.format(Locale.ROOT, "%.2f km", value / 1000.0);
        }
        return String.format(Locale.ROOT, "%.1f m", value);
    }

    private static String themeName(MapSession.Theme theme) {
        if (theme == null) {
            return "Unknown";
        }
        switch (theme) {
            case CLASSIC:
                return "Classic";
            case MODERN:
                return "Modern";
            case DARK:
                return "Dark";
            case MILITARY:
                return "Military";
            default:
                return theme.name();
        }
    }

    private static String kindName(MapScene.Kind kind) {
        if (kind == null) {
            return "Unknown";
        }
        switch (kind) {
            case WATER:
                return "Water";
            case FOREST:
                return "Forest";
            case PARK:
                return "Park";
            case HOUSE:
                return "House";
            case SHOP:
                return "Shop";
            case CIVIC:
                return "Civic";
            case INDUSTRY:
                return "Industry";
            case ROAD:
                return "Road";
            case HIGHWAY:
                return "Highway";
            case FOG:
                return "Fog";
            default:
                return kind.name();
        }
    }

    private static String layerName(MapSession.Layer layer) {
        if (layer == null) {
            return "Unknown";
        }
        switch (layer) {
            case BUILDINGS:
                return "Buildings";
            case ROADS:
                return "Roads";
            case STREETS:
                return "Street names";
            case PLACES:
                return "Places";
            case PLAYERS:
                return "Players";
            case PINS:
                return "Pins";
            case ROUTE:
                return "Route";
            case DRAWINGS:
                return "Drawings";
            case TRAIL:
                return "Trail";
            case HUD:
                return "HUD";
            case ROOMS:
                return "Rooms";
            case VEHICLES:
                return "Vehicles";
            case ZONES:
                return "Zones";
            case SYMBOLS:
                return "Symbols";
            case PINGS:
                return "Pings";
            default:
                return layer.name();
        }
    }

    private record Hot(Rect bounds, Runnable action) {
    }

    private record PopupItem(String label, int style, boolean enabled, Runnable action) {
    }
}
